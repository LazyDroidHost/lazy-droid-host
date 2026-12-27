package io.github.lazydroidhost.app

import android.app.Application
import io.github.lazydroidhost.app.deploy.Deployer
import io.github.lazydroidhost.app.deploy.GitHubReleases
import io.github.lazydroidhost.app.site.SiteStore
import io.github.lazydroidhost.app.service.HostService
import io.github.lazydroidhost.app.service.HostState
import io.github.lazydroidhost.app.tunnel.CloudflaredTunnel
import io.github.lazydroidhost.app.tunnel.TunnelTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

/** Holds the app-wide singletons. */
class HostApp : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var settings: SettingsStore
        private set
    lateinit var sites: SiteStore
        private set

    lateinit var deployer: Deployer
        private set

    lateinit var tunnel: CloudflaredTunnel
        private set

    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore(this)
        sites = SiteStore(filesDir)
        deployer = Deployer(
            store = sites,
            source = GitHubReleases(userAgent = "LazyDroidHost/${BuildConfig.VERSION_NAME}"),
            cacheDir = cacheDir,
            scope = scope,
        )
        tunnel = CloudflaredTunnel(this)
        scope.launch {
            // A restart of the server on the same port leaves the tunnel alone, which matters for a
            // temporary address: it would change.
            combine(HostService.state.filter { it != HostState.Starting }, settings.values, ::tunnelTarget)
                .distinctUntilChanged()
                .collect(tunnel::connect)
        }
    }
}

/** The tunnel follows the web server: without one, there is nothing to connect. */
private fun tunnelTarget(state: HostState, settings: HostSettings): TunnelTarget? = when {
    state !is HostState.Running -> null
    settings.public == PublicMode.TEMPORARY -> TunnelTarget(state.port, token = null)
    settings.public == PublicMode.OWN_DOMAIN && settings.tunnelToken != null -> TunnelTarget(state.port, settings.tunnelToken)
    else -> null
}
