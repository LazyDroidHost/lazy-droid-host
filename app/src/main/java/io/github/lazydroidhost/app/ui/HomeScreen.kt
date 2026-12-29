package io.github.lazydroidhost.app.ui

import android.Manifest
import android.app.KeyguardManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lazydroidhost.app.HostApp
import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.R
import io.github.lazydroidhost.app.SiteSettings
import io.github.lazydroidhost.app.deploy.Repo
import io.github.lazydroidhost.app.program.ProgramState
import io.github.lazydroidhost.app.service.HostService
import io.github.lazydroidhost.app.service.HostState
import io.github.lazydroidhost.app.service.ServerState
import io.github.lazydroidhost.app.service.isUp
import io.github.lazydroidhost.app.site.HostedSite
import io.github.lazydroidhost.app.stats.NumbersJson
import io.github.lazydroidhost.app.stats.StatsRange
import io.github.lazydroidhost.app.stats.UsageJson
import io.github.lazydroidhost.app.tunnel.TunnelState

/** A scrolling page of cards. With [back], the title has an arrow. [tabs] stay in place under it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Page(
    title: String,
    back: (() -> Unit)? = null,
    scroll: ScrollState = rememberScrollState(),
    tabs: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = {
                        if (back != null) IconButton(onClick = back) { Icon(painterResource(R.drawable.ic_back), "Back") }
                    },
                )
                tabs()
            }
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(scroll),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                // On a tablet or an unfolded phone, lines of full width would be hard to read.
                Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                content = content,
            )
        }
    }
}

/** The server and all websites. */
@Composable
internal fun HomeScreen(
    app: HostApp,
    sites: List<HostedSite>,
    settings: HostSettings,
    scroll: ScrollState,
    order: () -> Unit,
    open: (String, SiteTab) -> Unit,
) {
    val state by HostService.state.collectAsStateWithLifecycle()
    val domain by app.domainTunnel.state.collectAsStateWithLifecycle()
    val problems by app.problems.problems.collectAsStateWithLifecycle()
    val usage = rememberFresh(state is HostState.Running) { if (state is HostState.Running) app.usage() else null }
    val recent = rememberFresh(sites.size) { app.statistics.report(null, StatsRange.DAY).sites.associate { it.id to it.total } }

    // While the server runs, it does this by itself.
    LifecycleResumeEffect(state) {
        if (state == HostState.Stopped) app.checkForAppUpdate(alone = false)
        onPauseOrDispose { }
    }

    Page("LazyDroidHost", scroll = scroll) {
        AppUpdateCard(app)
        ServerCard(state, sites.size, usage, new = settings.sites.all { it.repo == null })
        if (state.isUp) BatteryCard()
        for (siteSettings in settings.sites) {
            val site = sites.firstOrNull { it.id == siteSettings.id } ?: continue
            key(site.id) {
                SiteSummary(site, siteSettings, state, domain, recent?.get(site.id).takeIf { settings.statistics }, install = { app.sites.install(site.id, it) }) {
                    // Without a repository, there is nothing to look at yet.
                    open(site.id, if (siteSettings.repo == null) SiteTab.SETTINGS else SiteTab.OVERVIEW)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { open(app.sites.add(), SiteTab.SETTINGS) }, Modifier.weight(1f)) { Text("Add a website") }
            if (settings.sites.size > 1) OutlinedButton(onClick = order, Modifier.weight(1f)) { Text("Change order") }
        }
        ProblemsCard(problems) { id -> settings.site(id)?.name ?: "Website" }
    }
}

@Composable
private fun ServerCard(state: HostState, sites: Int, usage: UsageJson?, new: Boolean) {
    val context = LocalContext.current
    // The server also runs without the permission; only its notification stays hidden.
    val askThenStart = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        HostService.start(context)
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                when (state) {
                    HostState.Stopped, is HostState.Asleep -> "Asleep"
                    HostState.Starting -> "Waking up"
                    is HostState.Running -> "Awake"
                },
                style = MaterialTheme.typography.headlineSmall,
            )
            when {
                state is HostState.Asleep -> Muted("Start to serve your websites from this phone. The admin page is open.")
                state !is HostState.Running -> Muted("Start to serve your websites from this phone.")
                sites == 0 -> Muted("No websites yet.")
                else -> {
                    val running = state.servers.values.count { it is ServerState.Running }
                    Muted(if (running == sites) "Serving ${websites(sites)}." else "Serving $running of ${websites(sites)}.")
                }
            }
            if (state is HostState.Running && usage != null) {
                Muted("Processor ${percent(usage.cpuPercent)}, memory ${bytes(usage.memoryBytes)}, storage ${bytes(usage.diskBytes)}")
            }
            if (state is HostState.Running) {
                OutlinedButton(onClick = { HostService.stop(context) }) { Text("Stop") }
            } else {
                Button(
                    enabled = state != HostState.Starting,
                    onClick = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            askThenStart.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            HostService.start(context)
                        }
                    },
                ) { Text("Start") }
            }
            if (new) {
                Muted("New here? The setup guide leads from an empty phone to your first website.")
                SetupGuideButton()
            }
        }
    }
}

private fun websites(count: Int) = if (count == 1) "1 website" else "$count websites"

/** One website on the home screen: what it serves, where, and whether something needs a look. */
@Composable
private fun SiteSummary(
    site: HostedSite,
    settings: SiteSettings,
    state: HostState,
    domain: TunnelState,
    recent: NumbersJson?,
    install: (Repo) -> Unit,
    open: () -> Unit,
) {
    // Only typed so far. Not installed by itself: it may be half a name, and the address may be public.
    val typed = if (settings.repo == null) Repo.parse(settings.typedRepo) else null
    val links = LocalUriHandler.current
    val deploy by site.deployer.status.collectAsStateWithLifecycle()
    val tunnel by site.tunnel.state.collectAsStateWithLifecycle()
    val server = (state as? HostState.Running)?.servers?.get(site.id)
    val program by site.program.state.collectAsStateWithLifecycle()
    val public = publicAddresses(settings.port, domain, tunnel)
    val error = MaterialTheme.colorScheme.error

    Card(onClick = open, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(settings.name, style = MaterialTheme.typography.titleLarge)
            Muted((deploy.live?.tag ?: "Welcome page") + ", port ${settings.port}" + if (settings.localNetwork) ", local network" else "")
            if (server is ServerState.Failed) Text(server.message, color = error)
            if (server is ServerState.Running) {
                SelectionContainer {
                    Column { public.forEach { Text(it, color = MaterialTheme.colorScheme.primary) } }
                }
                if (settings.temporary && tunnel !is TunnelState.Connected) TunnelProblem(tunnel)
            }
            when (val now = program) {
                is ProgramState.NeedsRunner -> Text("It needs a Runner, see Details.", color = error)
                is ProgramState.NeedsSettings -> Text("It needs a few settings, see Details.", color = error)
                is ProgramState.Resting -> Text(now.reason, color = error)
                ProgramState.Starting -> Muted("Its program is starting.")
                ProgramState.Off, is ProgramState.Running -> Unit
            }
            if (recent != null && settings.repo != null) {
                Muted("Last 24 hours: ${many(recent.visitors, "visitor")}, ${many(recent.requests, "request")}, ${bytes(recent.bytes)}")
            }
            val record = deploy.record.takeIf { it.repo == settings.repo?.toString() }
            record?.problem?.let { Text(it, color = error) }
            record?.available?.let { Text("$it is ready to install.") }
            typed?.let { Text("$it isn't installed yet.") }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (typed != null) Button(onClick = { install(typed) }) { Text("Install") }
                if (settings.repo == null && typed == null) Button(onClick = open) { Text("Set up") }
                else OutlinedButton(onClick = open) { Text("Details") }
                if (server is ServerState.Running) {
                    // runCatching: a phone without a browser would otherwise crash the app.
                    OutlinedButton(
                        onClick = { runCatching { links.openUri(public.firstOrNull() ?: "http://127.0.0.1:${server.port}/") } },
                    ) { Text("Open") }
                }
            }
        }
    }
}

@Composable
internal fun SettingsCard(settings: HostSettings, update: ((HostSettings) -> HostSettings) -> Unit) {
    // Until the first unlock after a restart, Android keeps the storage of apps encrypted.
    val keyguard = LocalContext.current.getSystemService(KeyguardManager::class.java)
    var locked by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        locked = keyguard.isDeviceSecure
        onPauseOrDispose { }
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("General", style = MaterialTheme.typography.titleLarge)
            SwitchRow(
                "Start with the phone",
                "After a restart, the websites come back by themselves, unless you stopped them." +
                    if (locked) " This phone has a screen lock, so it first has to be unlocked once." else "",
                settings.startWithPhone,
            ) { on -> update { it.copy(startWithPhone = on) } }
            SwitchRow(
                "Statistics",
                "Counts visits and what the app needs, on this phone only and without storing who visited.",
                settings.statistics,
            ) { on -> update { it.copy(statistics = on) } }
        }
    }
}

@Composable
internal fun SwitchRow(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    // The whole row is one switch, which is easier to hit and reads as one item in a screen reader.
    Row(
        Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Muted(detail)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** One line for a menu. With very large text, it gets smaller before any of it is cut off. */
@Composable
internal fun FittingText(text: String, size: TextUnit) =
    Text(text, maxLines = 1, autoSize = TextAutoSize.StepBased(minFontSize = 6.sp, maxFontSize = size, stepSize = 0.5.sp))

@Composable
internal fun Muted(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
