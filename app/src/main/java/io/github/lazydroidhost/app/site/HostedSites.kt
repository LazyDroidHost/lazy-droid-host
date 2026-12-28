package io.github.lazydroidhost.app.site

import android.content.Context
import android.os.Build
import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.ProblemLog
import io.github.lazydroidhost.app.ProblemSource
import io.github.lazydroidhost.app.SettingsStore
import io.github.lazydroidhost.app.SiteSettings
import io.github.lazydroidhost.app.deploy.Deployer
import io.github.lazydroidhost.app.deploy.ReleaseSource
import io.github.lazydroidhost.app.deploy.Repo
import io.github.lazydroidhost.app.program.ProgramHost
import io.github.lazydroidhost.app.program.ProgramPackage
import io.github.lazydroidhost.app.program.ProgramState
import io.github.lazydroidhost.app.program.ProgramWish
import io.github.lazydroidhost.app.program.RunnerStarter
import io.github.lazydroidhost.app.program.Runners
import io.github.lazydroidhost.app.program.wish
import io.github.lazydroidhost.app.reportTunnel
import io.github.lazydroidhost.app.service.HostService
import io.github.lazydroidhost.app.service.HostState
import io.github.lazydroidhost.app.service.ServerState
import io.github.lazydroidhost.app.stats.TunnelReading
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
    internal val scope: CoroutineScope,
) {
    /** What its program uses, or null if none runs. [port] is that of the website. */
    fun programUse(port: Int): TunnelReading? = if (program.state.value is ProgramState.Running) starter.reading(port) else null

    /** The size of its data and of its files in the Runner, or null if no program runs. */
    fun programDisk(): Pair<Long, Long>? = if (program.state.value is ProgramState.Running) starter.disk() else null
}

/** All websites on this phone. Their order is in the settings: here, a new one would look like a change to the websites. */
class HostedSites(
    private val context: Context,
    private val settings: SettingsStore,
    private val problems: ProblemLog,
    private val source: ReleaseSource,
    private val runners: Runners,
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
        val id = UUID.randomUUID().toString().take(8)
        // First the working parts, so nobody finds settings without them.
        _all.value += create(id)
        settings.update { it.copy(sites = it.sites + SiteSettings(id, it.freePort())) }
        return id
    }

    /** Makes [repo] the source of a website. That's also a yes to its current release, even with "Ask first". */
    fun install(id: String, repo: Repo) {
        settings.update { all -> all.withSite(id) { it.copy(repo = repo, typedRepo = "") } }
        get(id)?.deployer?.check(repo, install = true, retry = true, trust = true)
    }

    /**
     * Chooses the Runner for a web app: one that it shares with others, or one of its own. Only once, because the web app's
     * data is in there.
     */
    fun chooseRunner(id: String, number: Int) =
        settings.update { all -> all.withSite(id) { if (it.runner == 0) it.copy(runner = number) else it } }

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
            val sites = backup.sites.map { site -> all.site(site.id)?.takeIf { it.runner != 0 }?.let { site.copy(runner = it.runner) } ?: site }
            backup.copy(sites = sites, tunnelToken = all.tunnelToken, admin = all.admin)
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
        problems.forget(site.id)
        onRemoved(site.id)
    }

    private fun create(id: String): HostedSite {
        val store = SiteStore(context.filesDir, id)
        val programPackage = ProgramPackage(Build.SUPPORTED_ABIS.toList())
        val starter = RunnerStarter(context, id, store, programPackage)
        val site = HostedSite(
            id = id,
            store = store,
            deployer = Deployer(store, source, File(context.cacheDir, "deploy-$id"), scope, programPackage = programPackage, tell = { tell(id, it) }),
            tunnel = CloudflaredTunnel(context),
            program = ProgramHost(starter, tell = { tell(id, it) }, said = { said(id, it) }),
            starter = starter,
            scope = CoroutineScope(SupervisorJob(scope.coroutineContext[Job]) + Dispatchers.Default),
        )
        connect(site)
        run(site)
        watch(site)
        return site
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
        ) { serving, live, settings, installed -> wish(serving, live, settings, site.id, installed) }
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
                if (it != null) problems.report(ProblemSource.SERVER, (it as? ServerState.Failed)?.message, site = site.id)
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
