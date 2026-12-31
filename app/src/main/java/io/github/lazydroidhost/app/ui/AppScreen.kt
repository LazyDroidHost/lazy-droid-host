package io.github.lazydroidhost.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lazydroidhost.app.BuildConfig
import io.github.lazydroidhost.app.HostApp
import io.github.lazydroidhost.app.service.HostService
import io.github.lazydroidhost.app.service.HostState
import io.github.lazydroidhost.design.Header
import io.github.lazydroidhost.design.Menu
import io.github.lazydroidhost.design.Page
import io.github.lazydroidhost.design.Pose
import io.github.lazydroidhost.design.Symbol
import kotlinx.coroutines.launch

private enum class Tab(val title: String, val symbol: Symbol) {
    WEBSITES("Websites", Symbol.WEBSITE),
    STATISTICS("Statistics", Symbol.STATISTICS),
    CONNECT("Connect", Symbol.LINK),
    SETTINGS("Settings", Symbol.SETTINGS),
}

/** The whole app: four sections, and the screen of one website on top of the first. */
@Composable
fun AppScreen(app: HostApp) {
    val sites by app.sites.all.collectAsStateWithLifecycle()
    val settings by app.settings.values.collectAsStateWithLifecycle()
    val state by HostService.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableStateOf(Tab.WEBSITES) }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    var ordering by rememberSaveable { mutableStateOf(false) }
    var appLog by rememberSaveable { mutableStateOf(false) }
    var siteTab by rememberSaveable { mutableStateOf(SiteTab.OVERVIEW) }
    val homeScroll = rememberScrollState()
    val kept = rememberSaveableStateHolder()
    val asleep = state !is HostState.Running

    fun home() {
        openId = null
        ordering = false
        tab = Tab.WEBSITES
    }

    fun go(to: Tab) {
        // A second tap leads back to the start of a section, for example from one website to all of them.
        if (to == tab) {
            home()
            appLog = false
        }
        tab = to
    }

    fun open(id: String, page: SiteTab) {
        home()
        siteTab = page
        openId = id
    }

    BackHandler(enabled = tab != Tab.WEBSITES) { tab = Tab.WEBSITES }

    Menu(Tab.entries.map { it.symbol to it.title }, tab.ordinal, { go(Tab.entries[it]) }) {
        kept.SaveableStateProvider(tab) {
            when (tab) {
                Tab.WEBSITES -> {
                    val site = sites.firstOrNull { it.id == openId }
                    val siteSettings = openId?.let(settings::site)
                    if (site != null && siteSettings != null) {
                        BackHandler { openId = null }
                        key(site.id) { SiteScreen(app, site, siteSettings, settings, siteTab, { siteTab = it }) { openId = null } }
                    } else if (ordering && settings.sites.size > 1) {
                        BackHandler { ordering = false }
                        OrderScreen(settings.sites, asleep, { id, index -> app.settings.update { it.moved(id, index) } }) { ordering = false }
                    } else {
                        HomeScreen(app, sites, settings, homeScroll, order = { ordering = true }, connect = { go(Tab.CONNECT) }, open = ::open)
                    }
                }
                Tab.STATISTICS -> {
                    var headline by rememberSaveable { mutableStateOf(ADDING) }
                    Page({ Header("Statistics", headline, Pose.STATISTICS, asleep) }, columns = true) {
                        StatsView(app, settings, site = null, headline = { headline = it }) { open(it, SiteTab.STATISTICS) }
                    }
                }
                Tab.CONNECT -> ConnectScreen(app, sites, settings)
                Tab.SETTINGS -> if (appLog) {
                    val close = { appLog = false }
                    BackHandler(onBack = close)
                    val scroll = rememberScrollState()
                    Page({ Header("Log of the app", "What it did, and when", Pose.LOG, asleep, close) }, scroll) { LogView(app, settings, site = null, scroll) }
                } else Page({ Header("Settings", "Version ${BuildConfig.VERSION_NAME}", Pose.SETTINGS, asleep) }, columns = true) {
                    SettingsCard(app, settings)
                    GitServersCard(app, settings)
                    AboutCard(app, settings) {
                        home()
                        scope.launch { homeScroll.scrollTo(0) }
                    }
                    RunnerVersionsCard(app, settings)
                    LogCard(settings, app.settings::update) { appLog = true }
                    BackupCard(app, settings)
                }
            }
        }
    }
}
