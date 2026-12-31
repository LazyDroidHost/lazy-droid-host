package io.github.lazydroidhost.app.ui

import android.Manifest
import android.app.KeyguardManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lazydroidhost.app.HostApp
import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.SiteSettings
import io.github.lazydroidhost.app.deploy.Repo
import io.github.lazydroidhost.app.program.ProgramState
import io.github.lazydroidhost.app.service.HostService
import io.github.lazydroidhost.app.service.HostState
import io.github.lazydroidhost.app.service.ServerState
import io.github.lazydroidhost.app.service.isUp
import io.github.lazydroidhost.app.service.problem
import io.github.lazydroidhost.app.site.HostedSite
import io.github.lazydroidhost.app.stats.StatsJson
import io.github.lazydroidhost.app.stats.StatsRange
import io.github.lazydroidhost.app.tunnel.TunnelState
import io.github.lazydroidhost.design.Header
import io.github.lazydroidhost.design.HeaderButton
import io.github.lazydroidhost.design.LookRow
import io.github.lazydroidhost.design.Muted
import io.github.lazydroidhost.design.NumberStyle
import io.github.lazydroidhost.design.Page
import io.github.lazydroidhost.design.Panel
import io.github.lazydroidhost.design.PhoneGauges
import io.github.lazydroidhost.design.Section
import io.github.lazydroidhost.design.SiteTile
import io.github.lazydroidhost.design.Spark
import io.github.lazydroidhost.design.StateMark
import io.github.lazydroidhost.design.SwitchRow
import io.github.lazydroidhost.design.Symbol
import io.github.lazydroidhost.design.SymbolButton
import io.github.lazydroidhost.design.WholeWidth
import io.github.lazydroidhost.design.Wrong
import io.github.lazydroidhost.design.count
import io.github.lazydroidhost.design.inRows
import io.github.lazydroidhost.design.many
import io.github.lazydroidhost.design.palette
import io.github.lazydroidhost.design.siteColor

/** The server and all websites. */
@Composable
internal fun HomeScreen(
    app: HostApp,
    sites: List<HostedSite>,
    settings: HostSettings,
    scroll: ScrollState,
    order: () -> Unit,
    connect: () -> Unit,
    open: (String, SiteTab) -> Unit,
) {
    val state by HostService.state.collectAsStateWithLifecycle()
    val domain by app.domainTunnel.state.collectAsStateWithLifecycle()
    val problems by app.problems.problems.collectAsStateWithLifecycle()
    val asleep = state !is HostState.Running
    val usage = rememberFresh { app.usage() }
    val installed = settings.sites.filter { it.repo != null }.map { it.id }
    val recent = rememberFresh(installed, settings.statistics, every = CURVES_MS) {
        if (settings.statistics) installed.associateWith { app.statistics.report(it, StatsRange.DAY) } else emptyMap()
    }

    // While the server runs, it does this by itself.
    LifecycleResumeEffect(state) {
        if (state == HostState.Stopped) app.checkForAppUpdate(alone = false)
        onPauseOrDispose { }
    }

    Page({ ServerHeader(state, settings.sites.size) }, scroll, columns = true) {
        WholeWidth {
            AppUpdateCard(app)
            RunnersCard(app)
            if (installed.isEmpty()) Section("New here?", Symbol.GUIDE) {
                Muted("The setup guide leads from an empty phone to your first website.")
                SetupGuideButton()
            }
            if (state.isUp) BatteryCard()
            if (state.isUp) PlainAdminCard(settings, connect)
            usage?.let { Section("This phone", Symbol.PHONE) { PhoneGauges(it.shown(settings), asleep) } }
        }
        settings.sites.forEachIndexed { place, siteSettings ->
            val site = sites.firstOrNull { it.id == siteSettings.id } ?: return@forEachIndexed
            key(site.id) {
                Box(Modifier.inRows()) {
                    SiteSummary(site, place, siteSettings, state, domain, recent?.get(site.id), install = { app.sites.install(site.id, it) }) {
                        // Without a repository, there is nothing to look at yet.
                        open(site.id, if (siteSettings.repo == null) SiteTab.SETTINGS else SiteTab.OVERVIEW)
                    }
                }
            }
        }
        WholeWidth {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SymbolButton("Add a website", Symbol.ADD, Modifier.weight(1f)) { open(app.sites.add(), SiteTab.SETTINGS) }
                if (settings.sites.size > 1) SymbolButton("Change order", Symbol.ORDER, Modifier.weight(1f), onClick = order)
            }
            ProblemsCard(problems) { id -> settings.site(id)?.name ?: "Website" }
        }
    }
}

/** Whether the websites are awake, and the button for that. */
@Composable
private fun ServerHeader(state: HostState, sites: Int) {
    val context = LocalContext.current
    val start = rememberAskedToNotify { HostService.start(context) }
    val all = many(sites.toLong(), "website")
    Header(
        when (state) {
            HostState.Stopped, is HostState.Asleep -> "Asleep"
            HostState.Starting -> "Waking up"
            is HostState.Running -> "Awake"
        },
        when {
            sites == 0 -> "No websites yet"
            state is HostState.Running -> {
                val running = state.servers.values.count { it is ServerState.Running }
                if (running == sites) "Serving $all" else "Serving $running of $all"
            }
            state is HostState.Asleep -> "Start to serve $all. The admin page is open."
            else -> "Start to serve $all"
        },
        asleep = state !is HostState.Running,
        buttons = {
            if (state is HostState.Running) HeaderButton("Stop", Symbol.STOP) { HostService.stop(context) }
            else HeaderButton("Start", Symbol.START, main = true, enabled = state != HostState.Starting, onClick = start)
        },
    )
}

/** Does [then], but first asks whether the app may show its notification. Whatever the answer is: without it, only the notification stays hidden. */
@Composable
internal fun rememberAskedToNotify(then: () -> Unit): () -> Unit {
    val now by rememberUpdatedState(then)
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { now() }
    return { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) ask.launch(Manifest.permission.POST_NOTIFICATIONS) else now() }
}

/** One website on the home screen: what it serves, where, and whether something needs a look. */
@Composable
private fun SiteSummary(
    site: HostedSite,
    place: Int,
    settings: SiteSettings,
    state: HostState,
    domain: TunnelState,
    recent: StatsJson?,
    install: (Repo) -> Unit,
    open: () -> Unit,
) {
    // Only typed so far. Not installed by itself: it may be half a name, and the address may be public.
    val typed = if (settings.repo == null) Repo.parse(settings.typedRepo) else null
    val deploy by site.deployer.status.collectAsStateWithLifecycle()
    val tunnel by site.tunnel.state.collectAsStateWithLifecycle()
    val program by site.program.state.collectAsStateWithLifecycle()
    val server = (state as? HostState.Running)?.servers?.get(site.id)
    val asleep = state !is HostState.Running
    val public = publicAddresses(settings.port, domain, tunnel)

    Panel(open) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SiteTile(settings.name, place, asleep)
            Column(Modifier.weight(1f)) {
                Text(settings.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    public.firstOrNull()?.takeIf { server is ServerState.Running }?.substringAfter("://")?.removeSuffix("/")
                        ?: ("Port ${if (settings.localNetwork && settings.https) settings.httpsPort else settings.port}" + if (settings.localNetwork) ", local network" else ""),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            when {
                server is ServerState.Failed -> StateMark("Failed", Symbol.FAILED, MaterialTheme.colorScheme.error)
                asleep -> StateMark("Offline", null)
                deploy.live == null -> StateMark("Empty", null)
                program.isStuck -> StateMark("Not running", Symbol.WARNING, palette.warn)
                public.isNotEmpty() -> StateMark("Online", Symbol.GOOD)
                else -> StateMark("Running", Symbol.GOOD)
            }
        }
        if (recent != null && settings.repo != null) Visitors(recent, if (asleep) palette.asleep else siteColor(place))
        server?.problem?.let { Wrong(it) }
        if (server is ServerState.Running && settings.temporary && tunnel !is TunnelState.Connected) TunnelProblem(tunnel)
        when (val now = program) {
            is ProgramState.NeedsRunner -> Wrong("It needs a Runner. Tap here to install it.")
            is ProgramState.NeedsSettings -> Wrong("It needs a few settings. Tap here to fill them in.")
            is ProgramState.Resting -> Wrong(now.reason)
            ProgramState.Starting -> Muted("Its program is starting.")
            ProgramState.Off, is ProgramState.Running -> Unit
        }
        val record = deploy.record.takeIf { it.repo == settings.repo?.toString() }
        record?.problem?.let { Wrong(it) }
        deploy.live?.warning?.let { Wrong(it) }
        record?.available?.let { Text("$it is ready to install.") }
        if (typed != null) {
            Text("$typed isn't installed yet.")
            Button(onClick = { install(typed) }) { Text("Install") }
        } else if (settings.repo == null) Button(onClick = open) { Text("Set up") }
    }
}

/** Until somebody or the app does something, visitors get no answer from the program. */
internal val ProgramState.isStuck get() = this is ProgramState.NeedsRunner || this is ProgramState.NeedsSettings || this is ProgramState.Resting

/** How many came in the last 24 hours, and when. */
@Composable
internal fun Visitors(recent: StatsJson, color: Color) = Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
    Column {
        Text(count(recent.total.visitors), style = NumberStyle)
        Muted(if (recent.total.visitors == 1L) "visitor in 24 hours" else "visitors in 24 hours")
    }
    Spark(recent.series.map { it.visitors }, color, Modifier.weight(1f))
}

@Composable
internal fun SettingsCard(app: HostApp, settings: HostSettings) {
    val look by app.look.look.collectAsStateWithLifecycle()
    // Until the first unlock after a restart, Android keeps the storage of apps encrypted.
    val keyguard = LocalContext.current.getSystemService(KeyguardManager::class.java)
    var locked by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        locked = keyguard.isDeviceSecure
        onPauseOrDispose { }
    }

    Section("General", Symbol.SETTINGS) {
        LookRow(look, app.look::choose)
        SwitchRow(
            "Start with the phone",
            "After a restart, the websites come back by themselves, unless you stopped them. So does the admin page, if it's on." +
                if (locked) " This phone has a screen lock, so it first has to be unlocked once." else "",
            settings.startWithPhone, Symbol.POWER,
        ) { on -> app.settings.update { it.copy(startWithPhone = on) } }
        SwitchRow(
            "Statistics",
            "Counts visits and what the app needs, on this phone only and without storing who visited.",
            settings.statistics, Symbol.STATISTICS,
        ) { on -> app.settings.update { it.copy(statistics = on) } }
    }
}

private const val CURVES_MS = 15_000L
