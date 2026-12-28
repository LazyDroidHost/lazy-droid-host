package io.github.lazydroidhost.app.deploy

import io.github.lazydroidhost.app.program.ProgramPackage
import io.github.lazydroidhost.app.program.ProgramSignature
import io.github.lazydroidhost.app.site.SiteStore
import io.github.lazydroidhost.app.site.SiteVersion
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

/** What the app remembers between checks. */
@Serializable
data class DeployRecord(
    val repo: String? = null,
    val checkedAt: Long? = null,
    /**
     * The release that was installed last. Not always the live one: after a rollback it's still this
     * one, which is how the next check knows not to undo the rollback.
     */
    val installedTag: String? = null,
    /** A newer release that waits for a yes. */
    val available: String? = null,
    /** A release that was refused, so it isn't downloaded again on every check. */
    val refusedTag: String? = null,
    val refusedSha256: String? = null,
    val refusedReason: String? = null,
    /** Why the last check didn't end well. */
    val problem: String? = null,
    /** The fingerprint of the key that the web app of this repository is signed with. Null for a website without a program. */
    val signer: String? = null,
)

sealed interface Activity {
    data object Idle : Activity
    data object Checking : Activity
    /** [percent] is null while the size is unknown. */
    data class Downloading(val tag: String, val percent: Int?) : Activity
    data class Unpacking(val tag: String) : Activity
}

data class DeployStatus(
    val activity: Activity = Activity.Idle,
    val record: DeployRecord = DeployRecord(),
    val versions: List<SiteVersion> = emptyList(),
    val live: SiteVersion? = null,
)

/** Finds new releases, installs them, and switches between versions. One thing at a time. */
class Deployer(
    private val store: SiteStore,
    private val source: ReleaseSource,
    private val cacheDir: File,
    private val scope: CoroutineScope,
    private val sitePackage: SitePackage = SitePackage(),
    private val programPackage: ProgramPackage = ProgramPackage(emptyList()),
    private val now: () -> Long = System::currentTimeMillis,
    /** Hears what happened, in words. Problems are in the [status]. */
    private val tell: (String) -> Unit = {},
) {
    private val lock = Mutex()
    private var deleted = false
    private val json = Json { ignoreUnknownKeys = true }
    private val recordFile = File(store.home, "deploy.record")
    private val _status = MutableStateFlow(DeployStatus())
    val status: StateFlow<DeployStatus> = _status.asStateFlow()

    init {
        scope.launch(Dispatchers.IO) { lock.withLock { publish(readRecord()) } }
    }

    /**
     * Looks for a new release. With [install], installs it; without, only notes that it's available.
     * [retry] also tries a release again that was refused before. With [trust], somebody has just entered the repository, so
     * whatever is in it is what they want: a website or a web app with a program, signed with any key.
     *
     * Runs in the deployer's own scope, so closing the screen or stopping the server doesn't cut an
     * install in half.
     */
    fun check(repo: Repo, install: Boolean, retry: Boolean = false, trust: Boolean = false): Job = scope.launch(Dispatchers.IO) {
        lock.withLock {
            if (deleted) return@withLock
            // Another repository's history says nothing about this one.
            val before = readRecord().takeIf { it.repo == repo.toString() } ?: DeployRecord(repo = repo.toString())
            show(Activity.Checking)
            val after = try {
                checked(repo, before, install, retry, trust)
            } catch (e: NotNowException) {
                before.copy(problem = e.message)
            } catch (_: UnknownHostException) {
                before.copy(problem = "Can't reach GitHub. Is this phone online?")
            } catch (e: IOException) {
                before.copy(problem = "Couldn't finish the check: ${e.message ?: e.javaClass.simpleName}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Whatever a strange file or answer sets off, the website that is live must stay up.
                before.copy(problem = "Something went wrong: $e")
            }
            save(after.copy(checkedAt = now()))
        }
    }

    /** Makes an installed version live, for example to roll back. */
    fun switchTo(version: SiteVersion): Job = scope.launch(Dispatchers.IO) {
        lock.withLock {
            if (deleted) return@withLock
            val record = readRecord()
            try {
                store.activate(version)
                publish(record)
                tell("${version.tag} is live now.")
            } catch (e: Exception) {
                save(record.copy(problem = "Couldn't switch to ${version.tag}: ${e.message}"))
            }
        }
    }

    /** Deletes the website's files, after whatever is still running. Nothing works here anymore afterwards. */
    fun delete(): Job = scope.launch(Dispatchers.IO) {
        lock.withLock {
            deleted = true
            store.home.deleteRecursively()
            cacheDir.deleteRecursively()
            _status.value = DeployStatus()
        }
    }

    private fun checked(repo: Repo, before: DeployRecord, install: Boolean, retry: Boolean, trust: Boolean): DeployRecord {
        val tag = source.latestTag(repo)
            ?: return before.copy(available = null, problem = "$repo has no full release yet.")
        if (tag == before.installedTag) return before.copy(available = null, problem = null)
        if (!install) {
            if (tag != before.available) tell("$tag is ready to install.")
            return before.copy(available = tag, problem = before.refusedReason.takeIf { tag == before.refusedTag })
        }

        // Already here, for example because the newest release was withdrawn on GitHub.
        val here = store.versions().filter { it.repo == repo.toString() }
        here.firstOrNull { it.tag == tag }?.let {
            store.activate(it)
            tell("$tag is live now. It was still on the phone.")
            return DeployRecord(repo = before.repo, installedTag = tag, signer = it.signer)
        }

        val asset = source.siteAsset(repo, tag)
        val signature = if (asset.isProgram) source.signature(repo, tag) ?: throw NotNowException("$tag has no signature yet.") else null
        // A new signature can be right for the same file.
        val identity = asset.sha256 + signature?.let { ":" + it.hashCode() }.orEmpty()
        if (!retry && tag == before.refusedTag && identity == before.refusedSha256) {
            return before.copy(problem = before.refusedReason)
        }
        return try {
            val signer = signature?.let { ProgramSignature.signer(it, repo, tag, asset.sha256) }
            // The record can be lost, but the versions say it too.
            val known = before.signer ?: here.firstNotNullOfOrNull { it.signer }
            if (!trust && here.isNotEmpty()) refuseStranger(signer, known)
            install(repo, tag, asset, signer)
            tell("$tag was installed, and is live now.")
            DeployRecord(repo = before.repo, installedTag = tag, signer = signer)
        } catch (e: RefusedException) {
            val reason = "$tag was refused. ${e.message}"
            before.copy(
                available = null, problem = reason,
                refusedTag = tag, refusedSha256 = identity, refusedReason = reason,
            )
        }
    }

    /** Whoever takes over the repository can publish anything there, but doesn't have the key. */
    private fun refuseStranger(signer: String?, known: String?) {
        if (signer == known) return
        throw RefusedException(
            when {
                known == null -> "Until now this was a website without a program, and this release has one."
                signer == null -> "Until now the releases were signed, and this one isn't."
                else -> "It's signed with another key than the releases before."
            } + " If that's what you want, enter the repository again under Settings.",
        )
    }

    private fun install(repo: Repo, tag: String, asset: SiteAsset, signer: String?) {
        cacheDir.mkdirs()
        val zip = File(cacheDir, "${asset.name}.part")
        try {
            show(Activity.Downloading(tag, null))
            val sha256 = source.download(repo, tag, asset.name, zip) { bytes, total ->
                val percent = (total ?: asset.size)?.takeIf { it > 0 }?.let { (bytes * 100 / it).toInt().coerceAtMost(100) }
                show(Activity.Downloading(tag, percent))
            }
            if (sha256 != asset.sha256) throw RefusedException("The download doesn't match its checksum.")
            show(Activity.Unpacking(tag))
            val folder = store.startInstall()
            if (asset.isProgram) {
                sitePackage.unpack(zip, folder, ProgramPackage.MANIFEST)
                programPackage.program(folder)
            } else {
                sitePackage.unpack(zip, folder)
            }
            store.activate(store.finishInstall(repo.toString(), tag, sha256, now(), signer))
            store.prune()
        } finally {
            zip.delete()
            store.abandonInstall()
        }
    }

    private fun show(activity: Activity) = _status.update { it.copy(activity = activity) }

    private fun publish(record: DeployRecord) {
        _status.value = DeployStatus(Activity.Idle, record, store.versions(), store.current())
    }

    private fun readRecord(): DeployRecord =
        runCatching { json.decodeFromString<DeployRecord>(recordFile.readText()) }.getOrDefault(DeployRecord())

    private fun save(record: DeployRecord) {
        // If this fails, the next check only has to find out again. No reason to stop anything.
        runCatching {
            store.home.mkdirs()
            store.write(recordFile, json.encodeToString(record))
        }
        publish(record)
    }
}
