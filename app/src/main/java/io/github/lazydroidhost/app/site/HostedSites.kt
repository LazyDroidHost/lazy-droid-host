package io.github.lazydroidhost.app.site

import android.content.Context
import android.os.Build
import android.util.Log
import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.ProblemLog
import io.github.lazydroidhost.app.ProblemSource
import io.github.lazydroidhost.app.SettingsStore
import io.github.lazydroidhost.app.SiteSettings
import io.github.lazydroidhost.app.UpdateMode
import io.github.lazydroidhost.app.deploy.DeployStatus
import io.github.lazydroidhost.app.deploy.Deployer
import io.github.lazydroidhost.app.deploy.ReleaseSource
import io.github.lazydroidhost.app.deploy.Repo
import io.github.lazydroidhost.app.program.ProgramHost
import io.github.lazydroidhost.app.program.ProgramManifest
import io.github.lazydroidhost.app.program.ProgramPackage
import io.github.lazydroidhost.app.program.ProgramSetting
import io.github.lazydroidhost.app.program.ProgramState
import io.github.lazydroidhost.app.program.ProgramValues
import io.github.lazydroidhost.app.program.ProgramWish
import io.github.lazydroidhost.app.program.RunnerStarter
import io.github.lazydroidhost.app.program.Runners
import io.github.lazydroidhost.app.program.Values
import io.github.lazydroidhost.app.program.wish
import io.github.lazydroidhost.app.reportTunnel
import io.github.lazydroidhost.app.service.HostService
import io.github.lazydroidhost.app.service.HostState
import io.github.lazydroidhost.app.service.ServerState
import io.github.lazydroidhost.app.service.problem
import io.github.lazydroidhost.app.stats.TunnelReading
import io.github.lazydroidhost.app.tls.Certificates
import io.github.lazydroidhost.app.tunnel.CloudflaredTunnel
import io.github.lazydroidhost.app.tunnel.TunnelTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** The working parts of one website. What the user chose for it is in [SiteSettings]. */
class HostedSite internal constructor(
    val id: String,
    val store: SiteStore,
    val deployer: Deployer,
    /** For its temporary address. The tunnel for the user's own domain is shared by all websites. */
    val tunnel: CloudflaredTunnel,
    /** Runs its program, if it's a web app. */
    val program: ProgramHost,
    private val starter: RunnerStarter,
    private val programPackage: ProgramPackage,
    private val values: ProgramValues,
    /** What the data of a repository's web app is kept under, see [SiteSettings.dataOf]. */
    private val dataOf: (String) -> String,
    internal val scope: CoroutineScope,
) {
    // The files of a version never change.
    private val manifests = ConcurrentHashMap<String, ProgramManifest>()

    /** What a web app says about itself. Null for a website without a program. */
    internal fun manifest(version: SiteVersion): ProgramManifest? = if (!version.isProgram) null else manifests[version.folder]
        ?: runCatching { programPackage.manifest(store.folderOf(version)) }.getOrNull()?.also { manifests[version.folder] = it }

    /** The labels of what a version still needs from the user. The phone makes up the rest here. */
    internal fun lacks(version: SiteVersion): List<String> {
        val settings = manifest(version)?.settings.orEmpty()
        if (settings.isEmpty()) return emptyList()
        // If the Keystore doesn't work, it stays missing, and the web app says so.
        runCatching { values.generate(id, dataOf(version.repo), settings) }.onFailure { Log.w("HostedSites", "Couldn't make up a value for $id", it) }
        return values.missing(id, dataOf(version.repo), settings).map { it.label }
    }

    /** The version whose settings the user fills in: the one that waits for them, or else the live one. */
    fun asking(status: DeployStatus): SiteVersion? = (status.waiting ?: status.live)?.takeIf { manifest(it)?.settings?.isNotEmpty() == true }


    /** What its program uses, or null if none runs. [port] is that of the website. */
    fun programUse(port: Int): TunnelReading? = if (program.state.value is ProgramState.Running) starter.reading(port) else null

    /** The size of its data and of its files in the Runner, or null if no program runs. */
    fun programDisk(): Pair<Long, Long>? = if (program.state.value is ProgramState.Running) starter.disk() else null
}

/** The questions of a web app, and the answers so far. */
class Asked(
    val version: SiteVersion,
    /** The version is only going live once it knows enough. */
    val waiting: Boolean,
    val settings: List<ProgramSetting>,
    /** Has the secrets in it. */
    val values: Map<String, String>,
    /** The names of those that aren't just a default. */
    val filled: Set<String>,
)

/** All websites on this phone. Their order is in the settings: here, a new one would look like a change to the websites. */
class HostedSites(
    private val context: Context,
    private val settings: SettingsStore,
    private val problems: ProblemLog,
    private val source: ReleaseSource,
    private val runners: Runners,
    val values: ProgramValues,
    private val scope: CoroutineScope,
    /** Hears what happened to a website, by its ID. */
    private val tell: (String, String) -> Unit,
    /** Hears every line that a web app prints. */
    private val said: (String, String) -> Unit,
    /** Hears how the tunnel of a website is doing, as long as the website is there. */
    private val follow: suspend (CloudflaredTunnel, String) -> Unit,
    /** For what else is kept for a website, when it's removed. */
    private val onRemoved: (String) -> Unit,
) {
    private val _all = MutableStateFlow(settings.values.value.sites.map { create(it.id) })
    val all: StateFlow<List<HostedSite>> = _all.asStateFlow()

    operator fun get(id: String): HostedSite? = _all.value.firstOrNull { it.id == id }

    /** Adds an empty website on a free port, and returns its ID. */
    @Synchronized
    fun add(): String {
        val id = newId(8)
        // First the working parts, so nobody finds settings without them.
        _all.value += create(id)
        settings.update { it.copy(sites = it.sites + SiteSettings(id, it.freePort())) }
        return id
    }

    /**
     * Makes [repo] the source of a website. That's also a yes to its current release, even with "Ask first". But not to unsigned ones:
     * who allowed them did that for another repository, unless [allowUnsigned] says so again.
     *
     * With [keepData], it's the same web app as before in another place, or under another name. Then it goes on with its data, and only
     * the key that signed it so far fits. Without, another web app starts empty.
     */
    fun install(id: String, repo: Repo, allowUnsigned: Boolean? = null, keepData: Boolean? = null) {
        val status = get(id)?.deployer?.status?.value
        val old = settings.values.value.site(id)?.repo
        // What GitHub itself calls the new name is no other repository.
        val renamed = keepData == true && status?.record?.run { movedTo.equals("$repo", ignoreCase = true) && this.repo == "$old" } == true
        val before = status?.live?.repo ?: old?.toString()
        val moves = keepData == true && old != null && old != repo
        settings.update { all ->
            all.withSite(id) {
                val new = it.withRepo(repo, keepData, before, newId(12), hasVersion(id, it.repo))
                // A new name doesn't need a new version to be the same web app. But the old one has to be here, not only tried.
                (if (renamed && hasVersion(id, it.repo)) new.withoutTrace(installed = true) else new).copy(allowUnsigned = allowUnsigned ?: (it.allowUnsigned && (it.repo == repo || renamed)))
            }
        }
        if (moves) tell(id, "The web app from $repo goes on with the data of $before.".takeIf { status?.live?.isProgram == true } ?: "$repo takes the place of $old.")
        get(id)?.deployer?.check(repo, install = true, retry = true, trust = !moves)
    }

    /** The repositories that were here before the live web app, and still have data of their own. */
    fun earlier(id: String): List<String> {
        val live = get(id)?.deployer?.status?.value?.live?.takeIf { it.isProgram } ?: return emptyList()
        return settings.values.value.site(id)?.earlier(live.repo).orEmpty()
    }

    /** Whether [repo] would be another web app for this website, so that somebody has to say what becomes of the data of the one before. */
    fun asksForData(id: String, repo: Repo): Boolean {
        val live = get(id)?.deployer?.status?.value?.live?.takeIf { it.isProgram } ?: return false
        val site = settings.values.value.site(id) ?: return false
        return site.dataOf(live.repo) != site.dataOf("$repo")
    }

    /** The login of a git server is new, or it's trusted now: looks at everything that comes from there. */
    fun checkFrom(server: String) {
        for (site in settings.values.value.sitesFrom(server)) {
            val deployer = get(site.id)?.deployer ?: continue
            // The first version was already asked for, when somebody entered the repository or restored a backup.
            val first = deployer.status.value.versions.none { it.repo == "${site.repo}" }
            if (first || site.updates != UpdateMode.OFF) deployer.check(site.repo!!, install = first || site.updates == UpdateMode.AUTOMATIC)
        }
    }

    /** Whether web apps of this website may come without a signature. If one is waiting for that, it's installed as usual. */
    fun allowUnsigned(id: String, on: Boolean) {
        settings.update { all -> all.withSite(id) { it.copy(allowUnsigned = on) } }
        val site = settings.values.value.site(id) ?: return
        val status = get(id)?.deployer?.status?.value ?: return
        if (!on || site.repo == null || status.record.repo != "${site.repo}" || status.record.unsignedTag == null) return
        // The first version was already asked for, when somebody entered the repository.
        val first = status.versions.none { it.repo == "${site.repo}" }
        // If it goes on with the data of another one, its key still has to be the same.
        val trust = status.versions.none { site.dataOf(it.repo) == site.dataOf("${site.repo}") }
        get(id)?.deployer?.check(site.repo, install = first || site.updates == UpdateMode.AUTOMATIC, trust = trust)
    }

    /**
     * Chooses the Runner for a web app: one that it shares with others, or one of its own. Only once, because the web app's
     * data is in there.
     */
    fun chooseRunner(id: String, number: Int) =
        settings.update { all -> all.withSite(id) { if (it.runner == 0) it.copy(runner = number) else it } }

    /** What the web app of a website wants to know from the user, or null if there is nothing. */
    fun asked(id: String): Asked? {
        val site = get(id) ?: return null
        val status = site.deployer.status.value
        val version = site.asking(status) ?: return null
        val settings = site.manifest(version)!!.settings
        val data = dataOf(id, version.repo)
        return Asked(version, waiting = version != status.live, settings, values.values(id, data, settings).byName, values.filled(id, data))
    }

    /** Saves what the user filled in for a web app, and starts it with that. Throws [IllegalArgumentException] if something doesn't fit. */
    fun fillIn(id: String, changes: Map<String, String>) {
        val site = get(id) ?: return
        val version = site.asking(site.deployer.status.value)
        val settings = version?.let(site::manifest)?.settings.orEmpty()
        for ((name, text) in changes) {
            val setting = settings.firstOrNull { it.name == name }
            require(setting != null) { "This web app has no setting \"$name\"." }
            setting.problem(text)?.let { throw IllegalArgumentException(it) }
        }
        if (changes.isEmpty()) return
        values.change(id, dataOf(id, version!!.repo), settings, changes)
        tell(id, "Settings of the web app changed: ${changes.keys.joinToString()}.")
        site.deployer.filledIn()
    }

    /** Removes a website with all its versions from this phone. */
    @Synchronized
    fun remove(id: String) {
        val site = get(id) ?: return
        val runner = settings.values.value.site(id)?.runner ?: 0
        settings.update { all -> all.copy(sites = all.sites.filter { it.id != id }) }
        _all.value -= site
        discard(site, runner)
    }

    /**
     * Replaces all websites and settings with those of a backup, and installs what isn't on this phone yet.
     * The tunnel token and the admin page stay as they are, because no backup has them.
     */
    @Synchronized
    fun restore(backup: HostSettings) {
        val before = _all.value
        val old = settings.values.value
        val after = backup.sites.map { site -> before.firstOrNull { it.id == site.id } ?: create(site.id) }
        // As in add and remove: nobody may find settings without the working parts.
        _all.value = after + (before - after.toSet())
        settings.update { all ->
            // The data of a web app that is already here stays where it is.
            val sites = backup.sites.map { site ->
                val now = all.site(site.id) ?: return@map site.copy(dataBefore = null)
                val here = if (now.repo == site.repo) now else now.withoutTrace(hasVersion(site.id, now.repo))
                // Never from the backup: it could hand the data to a repository that has nothing to do with it.
                site.copy(data = here.data, dataBefore = here.dataBefore, runner = here.runner.takeIf { it != 0 } ?: site.runner)
            }
            // The git servers that are already here have their logins.
            val servers = backup.gitServers.fold(all.gitServers) { here, new ->
                if (here.any { it.id == new.id }) here else here + new.copy(name = Certificates.freeName(new.name, here.map { it.name }))
            }
            backup.copy(sites = sites, tunnelToken = all.tunnelToken, admin = all.admin, gitServers = servers)
        }
        _all.value = after
        (before - after.toSet()).forEach { discard(it, old.site(it.id)?.runner ?: 0) }
        for (site in backup.sites) {
            val repo = site.repo ?: continue
            val hosted = get(site.id) ?: continue
            if (hosted.store.versions().none { it.repo == "$repo" }) hosted.deployer.check(repo, install = true)
        }
    }

    private fun discard(site: HostedSite, runner: Int) {
        site.scope.cancel()
        if (runner in runners.installed.value) scope.launch {
            // First its program has to end.
            site.scope.coroutineContext[Job]?.join()
            RunnerStarter.remove(context, site.id, runner)
        }
        site.tunnel.close()
        site.deployer.delete()
        values.forget(site.id)
        problems.forget(site.id)
        onRemoved(site.id)
    }

    private fun dataOf(id: String, repo: String) = settings.values.value.site(id)?.dataOf(repo) ?: repo.lowercase()

    private fun hasVersion(id: String, repo: Repo?) = get(id)?.deployer?.status?.value?.versions.orEmpty().any { it.repo == "$repo" }

    private fun newId(length: Int) = UUID.randomUUID().toString().replace("-", "").take(length)

    private fun create(id: String): HostedSite {
        val store = SiteStore(context.filesDir, id)
        val programPackage = ProgramPackage(Build.SUPPORTED_ABIS.toList())
        val starter = RunnerStarter(context, id, store, programPackage)
        lateinit var site: HostedSite
        val deployer = Deployer(
            store, source, File(context.cacheDir, "deploy-$id"), scope, programPackage = programPackage, tell = { tell(id, it) },
            lacks = { site.lacks(it) }, hold = { oldRunner(id) }, allowsUnsigned = { settings.values.value.site(id)?.allowUnsigned == true },
            dataOf = { dataOf(id, it) },
        )
        site = HostedSite(
            id = id,
            store = store,
            deployer = deployer,
            tunnel = CloudflaredTunnel(context),
            program = ProgramHost(starter, deployer, tell = { tell(id, it) }, said = { said(id, it) }),
            starter = starter,
            programPackage = programPackage,
            values = values,
            dataOf = { dataOf(id, it) },
            scope = CoroutineScope(SupervisorJob(scope.coroutineContext[Job]) + Dispatchers.Default),
        )
        connect(site)
        run(site)
        watch(site)
        return site
    }

    /** Without a copy of its data, a web app isn't updated. */
    private fun oldRunner(id: String): String? {
        val number = settings.values.value.site(id)?.runner ?: return null
        val version = runners.installed.value[number] ?: return null
        return if (version < RunnerStarter.COPIES_SINCE) "Runner $number needs an update first, which somebody has to tap on the phone." else null
    }

    private fun connect(site: HostedSite) = site.scope.launch {
        // A restart of the server on the same port leaves the tunnel alone, because its address would change.
        combine(HostService.state.filter { it != HostState.Starting }, settings.values) { state, settings ->
            temporaryTarget(site.id, state, settings)
        }.distinctUntilChanged().collect(site.tunnel::connect)
    }

    private fun run(site: HostedSite) {
        val wishes = combine(
            // While the service starts, everything stays as it is.
            HostService.state.filter { it != HostState.Starting }.map { it is HostState.Running },
            site.deployer.status.map { it.live }.distinctUntilChanged(),
            settings.values,
            runners.installed.map { it.keys },
            values.all,
        ) { serving, live, settings, installed, _ ->
            val manifest = live?.let(site::manifest)
            val lacks = live?.let(site::lacks).orEmpty()
            val given = if (manifest == null) Values.NONE else values.values(site.id, dataOf(site.id, live.repo), manifest.settings)
            wish(serving, live, settings, site.id, installed, lacks, given, manifest?.health)
        }
        site.scope.launch { site.program.follow(wishes) }
        site.scope.launch {
            // One that is there and that nobody uses: nothing to ask about.
            wishes.distinctUntilChanged().collect { wish ->
                if (wish !is ProgramWish.Runner || wish.number !in runners.installed.value) return@collect
                settings.update { all ->
                    // Two web apps can arrive at the same time.
                    val free = Runners.free(all, runners.installed.value.keys)
                    if (all.site(site.id)?.runner != 0 || free !in runners.installed.value) all else all.withSite(site.id) { it.copy(runner = free!!) }
                }
            }
        }
    }

    private fun watch(site: HostedSite) {
        site.scope.launch {
            HostService.state.map { (it as? HostState.Running)?.servers?.get(site.id) }.distinctUntilChanged().collect {
                // Null also means "not started yet", which doesn't solve anything.
                if (it != null) problems.report(ProblemSource.SERVER, it.problem, site = site.id)
            }
        }
        site.scope.launch {
            // Before the first check there is nothing to say, also not that all is well.
            site.deployer.status.filter { it.record.checkedAt != null }.map { it.record.problem }.distinctUntilChanged()
                .collect { problems.report(ProblemSource.UPDATES, it, site = site.id) }
        }
        site.scope.launch {
            // Without a program, it can't have a problem anymore.
            site.deployer.status.filter { it.live?.isProgram == false }.collect { problems.report(ProblemSource.PROGRAM, null, site = site.id) }
        }
        site.scope.launch {
            site.program.state.collectLatest { state ->
                if (state is ProgramState.Resting) problems.report(ProblemSource.PROGRAM, state.reason, site = site.id)
                // It isn't solved if it runs for a few seconds each time.
                if (state is ProgramState.Running) {
                    delay(SOLVED_MS)
                    problems.report(ProblemSource.PROGRAM, null, site = site.id)
                }
            }
        }
        site.scope.launch { problems.reportTunnel(site.tunnel, site.id) }
        site.scope.launch { follow(site.tunnel, site.id) }
        site.scope.launch {
            settings.values.map { it.site(site.id)?.temporary == true }.distinctUntilChanged()
                .collect { wanted -> if (!wanted) problems.report(ProblemSource.TUNNEL, null, site = site.id) }
        }
    }
}

private const val SOLVED_MS = 60_000L

/** A tunnel follows its web server: without one, there is nothing to connect. */
internal fun temporaryTarget(id: String, state: HostState, settings: HostSettings): TunnelTarget? {
    val server = (state as? HostState.Running)?.servers?.get(id) as? ServerState.Running ?: return null
    return if (settings.site(id)?.temporary == true) TunnelTarget.Temporary(server.port) else null
}
