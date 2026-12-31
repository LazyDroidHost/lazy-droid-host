package io.github.lazydroidhost.app.deploy

import io.github.lazydroidhost.app.program.DataStep
import io.github.lazydroidhost.app.program.ProgramPackage
import io.github.lazydroidhost.app.program.ProgramSignature
import io.github.lazydroidhost.app.program.Trials
import io.github.lazydroidhost.app.site.SiteStore
import io.github.lazydroidhost.app.site.SiteVersion
import io.github.lazydroidhost.app.site.Trial
import io.github.lazydroidhost.app.web.HeaderRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.net.UnknownHostException

/** What the app remembers between checks. For a branch, all tags in here are the start of a commit's number. */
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
    /** The fingerprint of the key that the web app of this repository is signed with. Stays while unsigned versions are installed. */
    val signer: String? = null,
    /** A release of a web app that isn't installed because nobody has signed it. */
    val unsignedTag: String? = null,
    /** The folder of a version that is on the phone, but can't go live before the user has filled something in. */
    val waiting: String? = null,
    val waitingIdentity: String? = null,
    /** What GitHub calls the repository now, if somebody has renamed it. */
    val movedTo: String? = null,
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
    /** The live version is being tried out, or the one before it has just come back. */
    val trial: Trial? = null,
) {
    /** The version that [DeployRecord.waiting] is about. */
    val waiting get() = versions.firstOrNull { it.folder == record.waiting }

    /** The new name of [repo], if it was renamed on GitHub. */
    fun movedTo(repo: Repo): Repo? = record.takeIf { it.repo == "$repo" }?.movedTo?.let(Repo::parse)
}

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
    /** What a web app still has to know from the user before it can start. */
    private val lacks: (SiteVersion) -> List<String> = { emptyList() },
    /** Why a web app can't be updated right now, or null if it can. */
    private val hold: () -> String? = { null },
    /** Whether the user allows web apps that nobody has signed. */
    private val allowsUnsigned: () -> Boolean = { false },
    /** What the data of a repository's web app is kept under. Two with the same are the same web app, for example after a new name. */
    private val dataOf: (String) -> String = { it },
) : Trials {
    private val lock = Mutex()
    private var movedTo: String? = null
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
            val stored = readRecord()
            val before = when {
                stored.repo == repo.toString() -> stored
                // The same web app under another name. What is installed still is, and only its key can sign the next version.
                stored.repo != null && sameApp(stored.repo, repo.toString()) -> stored.copy(repo = repo.toString(), available = null, problem = null, movedTo = null)
                // Another repository's history says nothing about this one.
                else -> DeployRecord(repo = repo.toString())
            }
            movedTo = before.movedTo
            show(Activity.Checking)
            val after = try {
                checked(repo, before, install, retry, trust)
            } catch (e: UnsignedException) {
                before.copy(problem = e.message, unsignedTag = e.tag)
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
            } finally {
                cacheDir.deleteRecursively()
            }
            save(after.copy(checkedAt = now(), movedTo = movedTo))
        }
    }

    private fun sameApp(one: String, other: String) = one == other || dataOf(one) == dataOf(other)

    /** Makes an installed version live, for example to roll back. */
    fun switchTo(version: SiteVersion): Job = scope.launch(Dispatchers.IO) {
        lock.withLock {
            if (deleted) return@withLock
            val record = readRecord()
            if (version.folder == store.current()?.folder) return@withLock
            try {
                if (version.isProgram) lacks(version).takeIf { it.isNotEmpty() }?.let { throw IllegalStateException("it needs ${it.joinToString()}. Fill it in under Settings.") }
                val trial = store.trial()
                // In the middle of a trial, there is a copy of the data from before it. An older version gets along better with that.
                val back = trial?.takeIf { version.isProgram && store.current()?.let { live -> sameApp(version.repo, live.repo) } == true }?.copy(from = version.folder, back = true)
                store.activate(version, back)
                publish(record)
                tell("${version.tag} is live now.")
            } catch (e: Exception) {
                save(record.copy(problem = "Couldn't switch to ${version.tag}: ${e.message}"))
            }
        }
    }

    /** Goes live with a version that waited for the user to fill something in, if nothing is missing anymore. */
    fun filledIn(): Job = scope.launch(Dispatchers.IO) {
        lock.withLock {
            if (deleted) return@withLock
            val record = readRecord()
            val version = store.versions().firstOrNull { it.folder == record.waiting } ?: return@withLock
            if (lacks(version).isNotEmpty()) return@withLock
            goLive(version, record.waitingIdentity.orEmpty(), record.installedTag)
            save(record.copy(waiting = null, waitingIdentity = null, problem = null))
            tell("${version.tag} has all it needs, and goes live.")
        }
    }

    // How a new version of a web app does

    override fun step(version: String): DataStep? = store.trial()?.let { trial ->
        when {
            !trial.back && trial.to == version -> DataStep.Keep(trial.copy)
            trial.back && trial.from == version -> DataStep.Restore(trial.copy)
            else -> null
        }
    }

    override suspend fun passed(copy: String) = settle(copy, back = false) {
        store.endTrial()
        tell("${store.current()?.tag} works, and stays.")
        readRecord()
    }

    override suspend fun restored(copy: String) = settle(copy, back = true) {
        store.endTrial()
        readRecord()
    }

    override suspend fun failed(copy: String, reason: String): Boolean {
        var done = false
        settle(copy, back = false) { trial ->
            val record = readRecord()
            val versions = store.versions()
            val new = versions.first { it.folder == trial.to }
            val old = versions.firstOrNull { it.folder == trial.from } ?: return@settle record
            store.activate(old, trial.copy(back = true))
            // Otherwise the next check would find it on the phone and go live with it.
            store.delete(new)
            done = true
            val text = "${new.tag} didn't work, so ${old.tag} is back, with its data. $reason"
            record.copy(
                available = null, problem = text, installedTag = trial.installedBefore, signer = old.signer ?: record.signer,
                refusedTag = new.sourceTag, refusedSha256 = trial.identity, refusedReason = text,
            )
        }
        return done
    }

    /** Only if that trial still goes on: somebody may have chosen another version in the meantime. */
    private suspend fun settle(copy: String, back: Boolean, work: (Trial) -> DeployRecord) = withContext(NonCancellable + Dispatchers.IO) {
        lock.withLock {
            val trial = store.trial()
            if (!deleted && trial?.copy == copy && trial.back == back) save(work(trial))
        }
    }

    /** With a trial, if this version takes over the data of the one before it. */
    private fun goLive(version: SiteVersion, identity: String, installedBefore: String?) {
        val live = store.current()
        val takesOver = version.isProgram && live?.isProgram == true && sameApp(live.repo, version.repo) && live.folder != version.folder
        if (!takesOver) return store.activate(version)
        store.activate(version, Trial("copy-${now()}", live!!.folder, version.folder, identity, installedBefore))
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
        // One thing after the other: only one copy of the data is kept.
        if (store.trial() != null && store.current()?.let { sameApp(it.repo, repo.toString()) } == true) return before
        val latest = source.latest(repo)
        movedTo = latest.movedTo
        val tag = latest.tag
            ?: return before.copy(available = null, problem = "$repo has no full release yet.")
        if (tag == before.installedTag) {
            val waiting = store.versions().firstOrNull { it.folder == before.waiting }
            return before.copy(available = null, problem = waiting?.let(::waits))
        }
        if (!install) {
            if (tag != before.available) tell("$tag is ready to install.")
            return before.copy(available = tag, problem = before.refusedReason.takeIf { tag == before.refusedTag })
        }

        // Already here, for example because the newest release was withdrawn on GitHub.
        val here = store.versions().filter { sameApp(it.repo, repo.toString()) }
        here.firstOrNull { it.sourceTag == tag }?.let {
            // A newer version of a web app has to prove itself, so it takes the whole way again.
            if (it.isProgram && it.installedAt > (store.current()?.installedAt ?: Long.MAX_VALUE)) return@let store.delete(it)
            store.activate(it)
            tell("${it.tag} is live now. It was still on the phone.")
            return DeployRecord(repo = before.repo, installedTag = tag, signer = it.signer ?: before.signer)
        }

        if (store.current()?.run { isProgram && sameApp(this.repo, repo.toString()) } == true) hold()?.let { throw NotNowException("$tag has to wait. $it") }
        // A commit never changes, so what was wrong with it still is. No reason to fetch it all again.
        if (repo.git != null && tag == before.unsignedTag && !allowsUnsigned()) throw UnsignedException(tag)
        if (repo.git != null && tag == before.refusedTag && !retry) return before.copy(problem = before.refusedReason)
        show(if (repo.git == null) Activity.Checking else Activity.Downloading(tag, null))
        val asset = try {
            source.siteAsset(repo, tag, cacheDir)
        } catch (e: RefusedException) {
            return refused(before, tag, tag, "", e)
        }
        val name = asset.fetched?.version ?: tag
        val signature = if (!asset.isProgram) null else if (asset.fetched != null) asset.fetched.signature else source.signature(repo, tag)
        val unsigned = asset.isProgram && signature == null
        if (unsigned && !allowsUnsigned()) throw UnsignedException(tag)
        // A new signature can be right for the same file.
        val identity = asset.sha256 + signature?.let { ":" + it.hashCode() }.orEmpty()
        if (!retry && tag == before.refusedTag && identity == before.refusedSha256) {
            return before.copy(problem = before.refusedReason)
        }
        return try {
            val signer = signature?.let { ProgramSignature.signer(it, repo, name, asset.sha256) }
            // The record can be lost, but the versions say it too.
            val known = before.signer ?: here.firstNotNullOfOrNull { it.signer }
            if (!trust && here.isNotEmpty()) {
                refuseStranger(asset.isProgram, signer, wasProgram = known != null || here.any { it.isProgram }, known, moved = here.none { it.repo == repo.toString() })
            }
            val version = install(repo, tag, name, asset, signer)
            val done = DeployRecord(repo = before.repo, installedTag = tag, signer = signer ?: known.takeIf { unsigned && !trust })
            // Nobody should lose what works because the next version has a question.
            if (version.isProgram && store.current() != null && lacks(version).isNotEmpty()) {
                tell("$name was installed. ${waits(version)}")
                done.copy(waiting = version.folder, waitingIdentity = identity, problem = waits(version))
            } else {
                goLive(version, identity, before.installedTag)
                tell("$name was installed, and is live now.")
                done
            }.also {
                version.warning?.let { warning -> tell("$name: $warning") }
                store.prune()
            }
        } catch (e: RefusedException) {
            refused(before, tag, name, identity, e)
        }
    }

    private fun refused(before: DeployRecord, tag: String, name: String, identity: String, why: RefusedException): DeployRecord {
        val reason = "$name was refused. ${why.message}"
        return before.copy(available = null, problem = reason, refusedTag = tag, refusedSha256 = identity, refusedReason = reason)
    }

    /** Whoever takes over the repository can publish anything there, but doesn't have the key. */
    private fun refuseStranger(isProgram: Boolean, signer: String?, wasProgram: Boolean, known: String?, moved: Boolean) {
        throw RefusedException(
            when {
                isProgram && !wasProgram -> "Until now this was a website without a program, and this release has one."
                !isProgram && wasProgram -> if (known != null) "Until now the releases were signed, and this one isn't." else "Until now this was a web app with a program, and this release has none."
                // Without a signature, it only gets here if the user allows that. The first key after that is the one to remember.
                signer == known || signer == null || known == null -> return
                else -> "It's signed with another key than the releases before."
            } + " If that's what you want, enter the repository again under Settings." +
                // With a new repository, that's more than a yes to a new key.
                if (moved && isProgram) " It then gets the data and the secret settings of the web app before it." else "",
        )
    }

    private fun waits(version: SiteVersion) = "${version.tag} can't go live yet. Under Settings, fill in: ${lacks(version).joinToString()}."

    private fun install(repo: Repo, tag: String, name: String, asset: SiteAsset, signer: String?): SiteVersion {
        cacheDir.mkdirs()
        val zip = asset.fetched?.file ?: File(cacheDir, "${asset.name}.part")
        try {
            if (asset.fetched == null) show(Activity.Downloading(tag, null))
            val sha256 = if (asset.fetched != null) asset.sha256 else source.download(repo, tag, asset.name, zip) { bytes, total ->
                val percent = (total ?: asset.size)?.takeIf { it > 0 }?.let { (bytes * 100 / it).toInt().coerceAtMost(100) }
                show(Activity.Downloading(tag, percent))
            }
            if (sha256 != asset.sha256) throw RefusedException("The download doesn't match its checksum.")
            show(Activity.Unpacking(name))
            val folder = store.startInstall()
            if (asset.isProgram) {
                sitePackage.unpack(zip, folder, ProgramPackage.MANIFEST)
                programPackage.program(folder)
            } else {
                sitePackage.unpack(zip, folder)
            }
            // A web app sets its headers itself.
            val warning = if (asset.isProgram) null else HeaderRules.read(folder).warning()
            return store.finishInstall(repo.toString(), name, sha256, now(), signer, unsigned = asset.isProgram && signer == null, commit = tag.takeIf { asset.fetched != null }, warning = warning)
        } finally {
            zip.delete()
            store.abandonInstall()
        }
    }

    private fun show(activity: Activity) = _status.update { it.copy(activity = activity) }

    private fun publish(record: DeployRecord) {
        _status.value = DeployStatus(Activity.Idle, record, store.versions(), store.current(), store.trial())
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
