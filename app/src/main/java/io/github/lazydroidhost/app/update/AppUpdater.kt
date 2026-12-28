package io.github.lazydroidhost.app.update

import io.github.lazydroidhost.app.deploy.NotNowException
import io.github.lazydroidhost.app.deploy.RefusedException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.net.UnknownHostException
import java.security.MessageDigest

/** What the app remembers between checks for its own new versions. */
@Serializable
data class AppUpdateRecord(
    /** The last check that got to its end. */
    val checkedAt: Long? = null,
    /** A newer version that isn't installed yet. */
    val available: String? = null,
    /** The version that was last handed to Android. It isn't installed by itself a second time. */
    val tried: String? = null,
    val problem: String? = null,
)

sealed interface AppUpdateStep {
    data object Idle : AppUpdateStep
    data object Checking : AppUpdateStep
    /** [percent] is null while the size is unknown. */
    data class Downloading(val tag: String, val percent: Int?) : AppUpdateStep
    /** Android has the file. If all goes well, it ends this app and starts the new one. */
    data class Installing(val tag: String) : AppUpdateStep
}

data class AppUpdateStatus(val step: AppUpdateStep = AppUpdateStep.Idle, val record: AppUpdateRecord = AppUpdateRecord())

/** Finds new versions of this app, downloads and checks them, and hands them to Android. One thing at a time. */
class AppUpdater(
    current: String,
    private val releases: AppReleases,
    private val recordFile: File,
    private val cacheDir: File,
    private val scope: CoroutineScope,
    /** Hands a file to Android. The answer comes later, through [finished]. With `asked`, somebody is watching. */
    private val install: (apk: File, asked: Boolean) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
    /** Hears what happened, in words, and whether it's a problem. */
    private val tell: (String, Boolean) -> Unit = { _, _ -> },
) {
    private val lock = Mutex()
    private val current = AppVersion.parse(current)
    private val json = Json { ignoreUnknownKeys = true }
    private val _status = MutableStateFlow(AppUpdateStatus(record = readRecord()))
    val status: StateFlow<AppUpdateStatus> = _status.asStateFlow()

    private val record get() = _status.value.record

    init {
        // After an update, its file is 50 MB of nothing. This can run late, when a new one is already there.
        scope.launch(Dispatchers.IO) { lock.withLock { if (record.available == null) cacheDir.deleteRecursively() } }
    }

    /** Whether it's time for the regular check, or with [install], for an update that was found but not tried yet. */
    fun due(install: Boolean): Boolean {
        val record = record
        val age = now() - (record.checkedAt ?: return true)
        // Negative after the clock was set back.
        return age !in 0 until CHECK_EVERY_MS || (install && record.available != null && record.available != record.tried)
    }

    /** Looks for a newer version. With [install], installs it too, but only tries each version once. */
    fun check(install: Boolean): Job = run {
        _status.update { it.copy(step = AppUpdateStep.Checking) }
        val tag = newest()
        if (tag == null) {
            cacheDir.deleteRecursively()
            save(AppUpdateRecord(checkedAt = now()))
            return@run
        }
        // The files follow some time after the tag.
        if (tag != record.available) releases.apk(tag)
        if (tag != record.available) tell("$tag of the app is ready to install.", false)
        save(record.copy(available = tag, problem = null))
        if (install && tag != record.tried) handOver(tag, asked = false)
        save(record.copy(checkedAt = now()))
    }

    /** Installs the version that was found. For a tap on the button. */
    fun install(): Job = run { record.available?.let { handOver(it, asked = true) } }

    /** What Android made of the file. A null [problem] means that it's up to the user now, or that they said no. */
    fun finished(problem: String?): Job = scope.launch(Dispatchers.IO) {
        lock.withLock {
            save(record.copy(problem = problem))
            _status.update { it.copy(step = AppUpdateStep.Idle) }
        }
    }

    private fun newest(): String? {
        val mine = current ?: return null
        return releases.tags(mine).mapNotNull { tag -> AppVersion.parse(tag)?.let { it to tag } }
            // Test versions are only for those who already have one.
            .filter { (version, _) -> version > mine && (mine.isTest || !version.isTest) }
            .maxByOrNull { it.first }?.second
    }

    private fun handOver(tag: String, asked: Boolean) {
        _status.update { it.copy(step = AppUpdateStep.Downloading(tag, null)) }
        val apk = downloaded(tag)
        // Before the install, because that may end this app: no version gets the chance to do so in a loop.
        save(record.copy(tried = tag, problem = null))
        _status.update { it.copy(step = AppUpdateStep.Installing(tag)) }
        tell("Installing $tag of the app.", false)
        install(apk, asked)
    }

    private fun downloaded(tag: String): File {
        val asset = releases.apk(tag)
        val apk = File(cacheDir, "${asset.sha256}.apk")
        // Still here from the last time, for example because somebody said no.
        if (apk.isFile && sha256(apk) == asset.sha256) return apk
        cacheDir.deleteRecursively()
        cacheDir.mkdirs()
        val part = File(cacheDir, "part")
        val sha256 = releases.download(tag, part) { bytes, total ->
            val percent = (total ?: asset.size)?.takeIf { it > 0 }?.let { (bytes * 100 / it).toInt().coerceAtMost(100) }
            _status.update { it.copy(step = AppUpdateStep.Downloading(tag, percent)) }
        }
        if (sha256 != asset.sha256) throw RefusedException("The download doesn't match its checksum.")
        if (!part.renameTo(apk)) throw IOException("Couldn't store the download")
        return apk
    }

    /** Runs [work] in the updater's own scope, so closing the screen or stopping the server doesn't end it. */
    private fun run(work: () -> Unit): Job = scope.launch(Dispatchers.IO) {
        lock.withLock {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (_: UnknownHostException) {
                save(record.copy(problem = "Can't reach GitHub. Is this phone online?"))
            } catch (e: Exception) {
                val reason = e.message ?: e.javaClass.simpleName
                save(record.copy(problem = if (e is NotNowException || e is RefusedException) reason else "Couldn't finish: $reason"))
            }
            // An install goes on until Android answers.
            _status.update { if (it.step is AppUpdateStep.Installing && it.record.problem == null) it else it.copy(step = AppUpdateStep.Idle) }
        }
    }

    private fun readRecord(): AppUpdateRecord {
        val stored = runCatching { json.decodeFromString<AppUpdateRecord>(recordFile.readText()) }.getOrDefault(AppUpdateRecord())
        val waiting = stored.available?.let(AppVersion::parse) ?: return AppUpdateRecord(checkedAt = stored.checkedAt)
        // It may be this version by now.
        return if (current != null && waiting > current) stored else AppUpdateRecord(checkedAt = stored.checkedAt)
    }

    private fun save(record: AppUpdateRecord) {
        // Without a network, the same problem comes back with every check.
        if (record.problem != null && record.problem != this.record.problem) tell("Update of the app: ${record.problem}", true)
        // If this fails, the next check only has to find out again.
        runCatching {
            val temp = File(recordFile.path + ".tmp")
            temp.writeText(json.encodeToString(record))
            temp.renameTo(recordFile)
        }
        _status.update { it.copy(record = record) }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private companion object {
        const val CHECK_EVERY_MS = 6 * 60 * 60 * 1000L
    }
}
