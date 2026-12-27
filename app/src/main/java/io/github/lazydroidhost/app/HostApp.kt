package io.github.lazydroidhost.app

import android.app.Application
import io.github.lazydroidhost.app.deploy.Deployer
import io.github.lazydroidhost.app.deploy.GitHubReleases
import io.github.lazydroidhost.app.site.SiteStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Holds the app-wide singletons. */
class HostApp : Application() {
    lateinit var settings: SettingsStore
        private set
    lateinit var sites: SiteStore
        private set

    lateinit var deployer: Deployer
        private set

    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore(this)
        sites = SiteStore(filesDir)
        deployer = Deployer(
            store = sites,
            source = GitHubReleases(userAgent = "LazyDroidHost/${BuildConfig.VERSION_NAME}"),
            cacheDir = cacheDir,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        )
    }
}
