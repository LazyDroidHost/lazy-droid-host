package io.github.lazydroidhost.app

import android.app.Application
import io.github.lazydroidhost.app.deploy.GitHubReleases
import io.github.lazydroidhost.app.service.HostService
import io.github.lazydroidhost.app.service.HostState
import io.github.lazydroidhost.app.site.HostedSites
import io.github.lazydroidhost.app.tunnel.CloudflaredTunnel
import io.github.lazydroidhost.app.tunnel.TunnelState
import io.github.lazydroidhost.app.tunnel.TunnelTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File

/** Holds the app-wide singletons. */
class HostApp : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var settings: SettingsStore
        private set
    lateinit var problems: ProblemLog
        private set
    lateinit var sites: HostedSites
        private set

    /** For the user's own domain. One tunnel for all websites; Cloudflare's routes tell them apart by port. */
    lateinit var domainTunnel: CloudflaredTunnel
        private set

    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore(this)
        problems = ProblemLog(File(filesDir, "problems.json"))
        sites = HostedSites(
            context = this,
            settings = settings,
            problems = problems,
            source = GitHubReleases(userAgent = "LazyDroidHost/${BuildConfig.VERSION_NAME}"),
            scope = scope,
        )
        domainTunnel = CloudflaredTunnel(this)
        scope.launch {
            combine(HostService.state.filter { it != HostState.Starting }, settings.values, ::domainTarget)
                .distinctUntilChanged()
                .collect(domainTunnel::connect)
        }
        scope.launch { problems.reportTunnel(domainTunnel, site = null) }
        scope.launch {
            settings.values.map { it.ownDomain && it.tunnelToken != null }.distinctUntilChanged()
                .collect { wanted -> if (!wanted) problems.report(ProblemSource.TUNNEL, null) }
        }
    }
}

/** Doesn't depend on the websites or their ports, so a change there never interrupts the others. */
internal fun domainTarget(state: HostState, settings: HostSettings): TunnelTarget? =
    if (state is HostState.Running && settings.ownDomain) settings.tunnelToken?.let(TunnelTarget::OwnDomain) else null

/** Right after the app starts, "off" doesn't mean that an old problem is solved. */
internal suspend fun ProblemLog.reportTunnel(tunnel: CloudflaredTunnel, site: String?) =
    tunnel.state.dropWhile { it == TunnelState.Off }.collect {
        when (it) {
            TunnelState.Connecting, TunnelState.NotBundled -> Unit // Neither well nor a new problem.
            TunnelState.Off, is TunnelState.Connected -> report(ProblemSource.TUNNEL, null, site = site)
            TunnelState.WaitingForNetwork -> report(ProblemSource.TUNNEL, "This phone had no network.", site = site)
            is TunnelState.Reconnecting ->
                report(ProblemSource.TUNNEL, it.reason ?: "Lost the connection to Cloudflare.", vague = it.reason == null, site = site)
        }
    }
