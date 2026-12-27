package io.github.lazydroidhost.app

import android.app.Application
import io.github.lazydroidhost.app.site.SiteStore

/** Holds the app-wide singletons. */
class HostApp : Application() {
    lateinit var settings: SettingsStore
        private set
    lateinit var sites: SiteStore
        private set

    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore(this)
        sites = SiteStore(filesDir)
    }
}
