package io.github.lazydroidhost.app.site

import android.content.Context
import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.ProblemLog
import io.github.lazydroidhost.app.ProblemSource
import io.github.lazydroidhost.app.SettingsStore
import io.github.lazydroidhost.app.SiteSettings
import io.github.lazydroidhost.app.deploy.Deployer
import io.github.lazydroidhost.app.deploy.ReleaseSource
import io.github.lazydroidhost.app.deploy.Repo
import io.github.lazydroidhost.app.reportTunnel
import io.github.lazydroidhost.app.service.HostService
import io.github.lazydroidhost.app.service.HostState
import io.github.lazydroidhost.app.service.ServerState
import io.github.lazydroidhost.app.tunnel.CloudflaredTunnel
import io.github.lazydroidhost.app.tunnel.TunnelTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
    internal val scope: CoroutineScope,
)

/** All websites on this phone. Their order is in the settings: here, a new one would look like a change to the websites. */
class HostedSites(
    private val context: Context,
    private val settings: SettingsStore,
    private val problems: ProblemLog,
    private val source: ReleaseSource,
    private val scope: CoroutineScope,
    /** Hears what happened to a website, by its ID. */
    private val tell: (String, String) -> Unit,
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
        get(id)?.deployer?.check(repo, install = true, retry = true)
    }

    /** Removes a website with all its versions from this phone. */
    @Synchronized
    fun remove(id: String) {
        val site = get(id) ?: return
        settings.update { all -> all.copy(sites = all.sites.filter { it.id != id }) }
        _all.value -= site
        discard(site)
    }

    /**
     * Replaces all websites and settings with those of a backup, and installs what isn't on this phone yet.
     * The tunnel token and the admin page stay as they are, because no backup has them.
     */
    @Synchronized
    fun restore(backup: HostSettings) {
        val before = _all.value
        val after = backup.sites.map { site -> before.firstOrNull { it.id == site.id } ?: create(site.id) }
        // As in add and remove: nobody may find settings without the working parts.
        _all.value = after + (before - after.toSet())
        settings.update { backup.copy(tunnelToken = it.tunnelToken, admin = it.admin) }
        _all.value = after
        (before - after.toSet()).forEach(::discard)
        for (site in backup.sites) {
            val repo = site.repo ?: continue
            val hosted = get(site.id) ?: continue
            if (hosted.store.versions().none { it.repo == "$repo" }) hosted.deployer.check(repo, install = true)
        }
    }

    private fun discard(site: HostedSite) {
        site.scope.cancel()
        site.tunnel.close()
        site.deployer.delete()
        problems.forget(site.id)
        onRemoved(site.id)
    }

    private fun create(id: String): HostedSite {
        val store = SiteStore(context.filesDir, id)
        val site = HostedSite(
            id = id,
            store = store,
            deployer = Deployer(store, source, File(context.cacheDir, "deploy-$id"), scope, tell = { tell(id, it) }),
            tunnel = CloudflaredTunnel(context),
            scope = CoroutineScope(SupervisorJob(scope.coroutineContext[Job]) + Dispatchers.Default),
        )
        connect(site)
        watch(site)
        return site
    }

    private fun connect(site: HostedSite) = site.scope.launch {
        // A restart of the server on the same port leaves the tunnel alone, because its address would change.
        combine(HostService.state.filter { it != HostState.Starting }, settings.values) { state, settings ->
            temporaryTarget(site.id, state, settings)
        }.distinctUntilChanged().collect(site.tunnel::connect)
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
        site.scope.launch { problems.reportTunnel(site.tunnel, site.id) }
        site.scope.launch { follow(site.tunnel, site.id) }
        site.scope.launch {
            settings.values.map { it.site(site.id)?.temporary == true }.distinctUntilChanged()
                .collect { wanted -> if (!wanted) problems.report(ProblemSource.TUNNEL, null, site = site.id) }
        }
    }
}

/** A tunnel follows its web server: without one, there is nothing to connect. */
internal fun temporaryTarget(id: String, state: HostState, settings: HostSettings): TunnelTarget? {
    val server = (state as? HostState.Running)?.servers?.get(id) as? ServerState.Running ?: return null
    return if (settings.site(id)?.temporary == true) TunnelTarget.Temporary(server.port) else null
}
