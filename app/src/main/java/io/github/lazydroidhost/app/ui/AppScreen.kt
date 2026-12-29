package io.github.lazydroidhost.app.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lazydroidhost.app.HostApp
import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.R
import io.github.lazydroidhost.app.service.HostService
import io.github.lazydroidhost.app.service.HostState
import kotlinx.coroutines.launch

private enum class Section(val title: String, @param:DrawableRes val icon: Int) {
    WEBSITES("Websites", R.drawable.ic_websites),
    STATISTICS("Statistics", R.drawable.ic_statistics),
    CONNECT("Connect", R.drawable.ic_connect),
    SETTINGS("Settings", R.drawable.ic_settings),
}

/** The whole app: four sections, and the screen of one website on top of the first. */
@Composable
fun AppScreen(app: HostApp) {
    val sites by app.sites.all.collectAsStateWithLifecycle()
    val settings by app.settings.values.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var section by rememberSaveable { mutableStateOf(Section.WEBSITES) }
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    var ordering by rememberSaveable { mutableStateOf(false) }
    var appLog by rememberSaveable { mutableStateOf(false) }
    var siteTab by rememberSaveable { mutableStateOf(SiteTab.OVERVIEW) }
    val homeScroll = rememberScrollState()
    val kept = rememberSaveableStateHolder()

    fun home() {
        openId = null
        ordering = false
        section = Section.WEBSITES
    }

    fun go(to: Section) {
        // A second tap leads back to the start of a section, for example from one website to all of them.
        if (to == section) {
            home()
            appLog = false
        }
        section = to
    }

    fun open(id: String, tab: SiteTab) {
        home()
        siteTab = tab
        openId = id
    }

    BackHandler(enabled = section != Section.WEBSITES) { section = Section.WEBSITES }

    val content = @Composable {
        kept.SaveableStateProvider(section) {
            when (section) {
                Section.WEBSITES -> {
                    val site = sites.firstOrNull { it.id == openId }
                    val siteSettings = openId?.let(settings::site)
                    if (site != null && siteSettings != null) {
                        BackHandler { openId = null }
                        key(site.id) { SiteScreen(app, site, siteSettings, settings, siteTab, { siteTab = it }) { openId = null } }
                    } else if (ordering && settings.sites.size > 1) {
                        BackHandler { ordering = false }
                        OrderScreen(settings.sites, { id, index -> app.settings.update { it.moved(id, index) } }) { ordering = false }
                    } else {
                        HomeScreen(app, sites, settings, homeScroll, order = { ordering = true }, open = ::open)
                    }
                }
                Section.STATISTICS -> Page("Statistics") {
                    StatsView(app, settings, site = null) { open(it, SiteTab.STATISTICS) }
                }
                Section.CONNECT -> ConnectScreen(app, settings)
                Section.SETTINGS -> if (appLog) {
                    BackHandler { appLog = false }
                    val scroll = rememberScrollState()
                    Page("Log of the app", { appLog = false }, scroll) { LogView(app, settings, site = null, scroll) }
                } else Page("Settings") {
                    SettingsCard(settings, app.settings::update)
                    LogCard(settings, app.settings::update) { appLog = true }
                    BackupCard(app, settings)
                    AboutCard(app, settings) {
                        home()
                        scope.launch { homeScroll.scrollTo(0) }
                    }
                }
            }
        }
    }

    // An unfolded phone or a tablet has more room at the side than at the bottom.
    val wide = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() } >= 600.dp
    Scaffold(
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            if (!wide) NavigationBar {
                for (one in Section.entries) NavigationBarItem(
                    selected = one == section,
                    onClick = { go(one) },
                    icon = { Icon(painterResource(one.icon), null) },
                    label = { FittingText(one.title, 12.sp) },
                )
            }
        },
    ) { padding ->
        Row(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            if (wide) NavigationRail {
                for (one in Section.entries) NavigationRailItem(
                    selected = one == section,
                    onClick = { go(one) },
                    icon = { Icon(painterResource(one.icon), null) },
                    label = { FittingText(one.title, 12.sp) },
                )
            }
            // The menu only takes the side. The page itself has to stay clear of the status bar and the taskbar.
            Box(if (wide) Modifier.weight(1f).consumeWindowInsets(NavigationRailDefaults.windowInsets.only(WindowInsetsSides.Horizontal)) else Modifier.weight(1f)) { content() }
        }
    }
}

/** How to get to this phone from outside. */
@Composable
private fun ConnectScreen(app: HostApp, settings: HostSettings) {
    val state by HostService.state.collectAsStateWithLifecycle()
    val domain by app.domainTunnel.state.collectAsStateWithLifecycle()
    Page("Connect") {
        DomainCard(app.domainTunnel, domain, state is HostState.Running, settings, app.settings::update)
        AdminCard(settings, state, domain, app.settings::update)
    }
}
