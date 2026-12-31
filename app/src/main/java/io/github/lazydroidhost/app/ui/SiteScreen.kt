package io.github.lazydroidhost.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lazydroidhost.app.HostApp
import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.SiteSettings
import io.github.lazydroidhost.app.deploy.Repo
import io.github.lazydroidhost.app.program.ProgramState
import io.github.lazydroidhost.app.service.HostService
import io.github.lazydroidhost.app.service.HostState
import io.github.lazydroidhost.app.service.ServerState
import io.github.lazydroidhost.app.service.localAddresses
import io.github.lazydroidhost.app.service.problem
import io.github.lazydroidhost.app.site.HostedSite
import io.github.lazydroidhost.app.stats.StatsRange
import io.github.lazydroidhost.app.tunnel.TunnelState
import io.github.lazydroidhost.design.Header
import io.github.lazydroidhost.design.Muted
import io.github.lazydroidhost.design.Page
import io.github.lazydroidhost.design.Section
import io.github.lazydroidhost.design.SiteTile
import io.github.lazydroidhost.design.SwitchRow
import io.github.lazydroidhost.design.Symbol
import io.github.lazydroidhost.design.SymbolRow
import io.github.lazydroidhost.design.Tabs
import io.github.lazydroidhost.design.Wrong
import io.github.lazydroidhost.design.palette
import io.github.lazydroidhost.design.siteColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

internal enum class SiteTab(val title: String, val symbol: Symbol) {
    OVERVIEW("Overview", Symbol.OVERVIEW),
    STATISTICS("Statistics", Symbol.STATISTICS),
    LOG("Log", Symbol.LOG),
    SETTINGS("Settings", Symbol.SETTINGS),
}

/** Everything about one website. */
@Composable
internal fun SiteScreen(
    app: HostApp,
    site: HostedSite,
    settings: SiteSettings,
    all: HostSettings,
    tab: SiteTab,
    onTab: (SiteTab) -> Unit,
    back: () -> Unit,
) {
    val state by HostService.state.collectAsStateWithLifecycle()
    val deploy by site.deployer.status.collectAsStateWithLifecycle()
    val domain by app.domainTunnel.state.collectAsStateWithLifecycle()
    val tunnel by site.tunnel.state.collectAsStateWithLifecycle()
    val program by site.program.state.collectAsStateWithLifecycle()
    val server = (state as? HostState.Running)?.servers?.get(site.id)

    fun install(repo: Repo, keepData: Boolean?) = app.sites.install(site.id, repo, keepData = keepData)
    fun change(edit: (SiteSettings) -> SiteSettings) = app.settings.update { it.withSite(site.id, edit) }

    val scroll = key(tab) { rememberScrollState() }
    val asleep = state !is HostState.Running
    val place = all.sites.indexOfFirst { it.id == site.id }.coerceAtLeast(0)
    val now = when {
        asleep -> "Offline"
        server is ServerState.Running && !program.isStuck -> if (publicAddresses(settings.port, domain, tunnel).isEmpty()) "Running" else "Online"
        else -> "Not running"
    }
    Page(
        {
            Header(
                settings.name, listOfNotNull(now, deploy.live?.tag).joinToString(", "), asleep = asleep, back = back,
                art = { SiteTile(settings.name, place, asleep, 56.dp, onHeader = true) },
            )
        },
        scroll, columns = tab == SiteTab.OVERVIEW || tab == SiteTab.STATISTICS,
        tabs = { Tabs(SiteTab.entries.map { it.symbol to it.title }, tab.ordinal) { onTab(SiteTab.entries[it]) } },
    ) {
        server?.problem?.let { Wrong(it) }
        when (tab) {
            SiteTab.OVERVIEW -> {
                val hasProgram = deploy.live?.isProgram == true
                // First what somebody has to do.
                if (hasProgram && program is ProgramState.NeedsRunner) ProgramCard(app, site, settings, all)
                if (hasProgram && program is ProgramState.NeedsSettings || deploy.waiting != null) AppSettingsCard(app, site)
                SiteCard(site.deployer, deploy, settings, asleep, ::install) { onTab(SiteTab.SETTINGS) }
                if (hasProgram && program !is ProgramState.NeedsRunner) ProgramCard(app, site, settings, all)
                AddressCard(site, settings, all, server, domain)
                if (all.statistics && settings.repo != null) {
                    val recent = rememberFresh { app.statistics.report(site.id, StatsRange.DAY) }
                    if (recent != null) Section("Last 24 hours", Symbol.PEOPLE, onClick = { onTab(SiteTab.STATISTICS) }) { Visitors(recent, if (asleep) palette.asleep else siteColor(place)) }
                }
            }
            SiteTab.STATISTICS -> StatsView(app, all, site.id)
            SiteTab.LOG -> LogView(app, all, site.id, scroll, printed = deploy.live?.isProgram == true)
            SiteTab.SETTINGS -> {
                SourceCard(app, all, site.deployer, deploy, settings, ::change, allowUnsigned = { app.sites.allowUnsigned(site.id, it) }) { repo, keepData ->
                    install(repo, keepData)
                    // There one can watch it arrive.
                    onTab(SiteTab.OVERVIEW)
                }
                AppSettingsCard(app, site)
                NameCard(settings, ::change)
                AddressSettingsCard(app, site, settings, all, server, domain, ::change)
                ServerSettingsCard(settings, all, program = deploy.live?.isProgram == true, ::change)
                Remove(settings, program = deploy.live?.isProgram == true) {
                    back()
                    app.sites.remove(site.id)
                }
            }
        }
    }
}

/** Where this website can be opened right now, from the widest reach to the smallest. */
@Composable
private fun AddressCard(site: HostedSite, settings: SiteSettings, all: HostSettings, server: ServerState?, domain: TunnelState) {
    val tunnel by site.tunnel.state.collectAsStateWithLifecycle()
    val ownDomain = all.ownDomain && all.tunnelToken != null
    Section("Addresses", Symbol.LINK) {
        if (server !is ServerState.Running) return@Section Muted("They work when the web server runs.")
        if (ownDomain) {
            if (domain is TunnelState.Connected) {
                DomainAddress(settings.port, domain.routes) { Muted("No address on your own domain yet. Under Settings, you see how to add one.") }
            } else {
                SymbolRow(Symbol.WEBSITE, "Your own domain", null)
                TunnelProblem(domain)
            }
        }
        if (settings.temporary) {
            if (tunnel !is TunnelState.Connected) SymbolRow(Symbol.CLOUD, "Temporary address", null)
            TemporaryStatus(tunnel)
        }
        for (url in rememberLocalAddresses(settings.port, server)) {
            if (url == thisPhone(settings.port)) AddressRow(Symbol.PHONE, "Only on this phone", url) else AddressRow(Symbol.NETWORK, "Local network", url)
        }
        if (!ownDomain && !settings.temporary && !settings.localNetwork) Muted("To open it from elsewhere, look under Settings.")
    }
}

/** Who can open this website, and how. */
@Composable
private fun AddressSettingsCard(
    app: HostApp,
    site: HostedSite,
    settings: SiteSettings,
    all: HostSettings,
    server: ServerState?,
    domain: TunnelState,
    change: ((SiteSettings) -> SiteSettings) -> Unit,
) {
    val tunnel by site.tunnel.state.collectAsStateWithLifecycle()
    Section("Addresses", Symbol.LINK) {
        Text("Your own domain", style = MaterialTheme.typography.titleMedium)
        when {
            !all.ownDomain || all.tunnelToken == null ->
                Muted("Off. Set up the tunnel for your domain under Connect. All websites share it.")
            server !is ServerState.Running -> Muted("Connects when the web server runs.")
            domain is TunnelState.Connected -> DomainAddress(settings.port, domain.routes) {
                MissingRoute(settings.port, domain.routes, all.sites.map { it.port } + all.admin.port)
            }
            else -> TunnelProblem(domain)
        }
        HorizontalDivider()

        SwitchRow(
            "Temporary address",
            "For trying it out, without an account. Anyone with the address can open the website. " +
                "It changes with every start.",
            settings.temporary, Symbol.CLOUD,
        ) { on -> change { it.copy(temporary = on) } }
        if (settings.temporary) {
            if (server is ServerState.Running) TemporaryStatus(tunnel) else Muted("Connects when the web server runs.")
            TunnelLogView(site.tunnel)
        }
        HorizontalDivider()

        SwitchRow(
            "Local network",
            "Other devices on the same network can open this website. Off: only this phone and the addresses above." +
                if (settings.localNetwork && !settings.https) " Without HTTPS, visits aren't encrypted on this network." else "",
            settings.localNetwork, Symbol.NETWORK,
        ) { on -> change { it.copy(localNetwork = on) } }
        if (settings.localNetwork) HttpsSettings(app, all, settings.id, settings.name, HttpsChoice(settings.https, settings.httpsPort, settings.certificate)) { new ->
            change { it.copy(https = new.on, httpsPort = new.port, certificate = new.certificate) }
        }
        LocalAddresses(settings.port, server)
    }
}

private fun thisPhone(port: Int) = "http://127.0.0.1:$port"

/** The addresses that work without the internet. Those for other devices depend on the [server]. */
@Composable
private fun rememberLocalAddresses(port: Int, server: ServerState?): List<String> {
    val running = server as? ServerState.Running
    val localNetwork = running?.localNetwork == true
    val context = LocalContext.current
    // Looked up again now and then, because the address changes with the Wi-Fi network.
    val addresses by produceState(emptyList<String>(), localNetwork) {
        value = emptyList()
        while (localNetwork && isActive) {
            value = withContext(Dispatchers.IO) { localAddresses(context) }
            delay(5_000)
        }
    }
    return listOf(thisPhone(port)) + addresses.mapNotNull { running?.url(it) }
}

@Composable
internal fun LocalAddresses(port: Int, server: ServerState?) {
    val addresses = rememberLocalAddresses(port, server)
    SelectionContainer { Column { addresses.forEach { Text(it) } } }
}

@Composable
private fun ServerSettingsCard(settings: SiteSettings, all: HostSettings, program: Boolean, change: ((SiteSettings) -> SiteSettings) -> Unit) {
    Section("Web server", Symbol.NETWORK) {
        // A program decides by itself what it answers.
        if (!program) SwitchRow(
            "Single-page app",
            "Unknown addresses show the start page instead of \"not found\".",
            settings.singlePageApp, Symbol.PAGE,
        ) { on -> change { it.copy(singlePageApp = on) } }
        PortField(
            settings.port,
            problem = { all.portProblem(it, settings.id) },
            warning = "If your domain leads to this website, change the port in Cloudflare too.".takeIf { all.ownDomain },
        ) { port -> change { it.copy(port = port) } }
    }
}

/** What the user calls it, and the ID that stays the same whatever it's called. */
@Composable
private fun NameCard(settings: SiteSettings, change: ((SiteSettings) -> SiteSettings) -> Unit) {
    val focus = LocalFocusManager.current
    var text by rememberSaveable(settings.displayName) { mutableStateOf(settings.displayName) }
    val typed = text.trim()
    val wrong = SiteSettings.nameProblem(typed)
    fun save() {
        if (wrong == null) change { it.copy(displayName = typed) }
        focus.clearFocus()
    }
    Section("Name", Symbol.PAGE) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text("Name") },
                placeholder = { settings.repo?.let { Text(it.name) } },
                supportingText = { Text(wrong ?: "Only for you. Empty: the name of the repository") },
                isError = wrong != null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { save() }),
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(enabled = wrong == null && typed != settings.displayName, onClick = ::save) { Text("Save") }
        }
        SelectionContainer { Muted("ID ${settings.id}. It stays the same, whatever the website or its repository is called.") }
    }
}

/** [problem] says why a port can't be used. [warning] shows up before a change is saved. */
@Composable
internal fun PortField(
    port: Int, problem: (Int?) -> String?, warning: String? = null, label: String = "Port",
    hint: String = "${HostSettings.PORTS.first} to ${HostSettings.PORTS.last}, one for each website", save: (Int) -> Unit,
) {
    val focus = LocalFocusManager.current
    var text by rememberSaveable(port) { mutableStateOf(port.toString()) }
    val typed = text.toIntOrNull()
    val wrong = problem(typed)
    fun saveTyped() {
        if (typed != null && wrong == null) save(typed)
        focus.clearFocus()
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = { new -> text = new.filter(Char::isDigit).take(5) },
            label = { Text(label) },
            supportingText = { Text(wrong ?: hint) },
            isError = wrong != null,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (wrong == null) saveTyped() }),
            modifier = Modifier.weight(1f),
        )
        OutlinedButton(enabled = wrong == null && typed != port, onClick = ::saveTyped) { Text("Save") }
    }
    if (warning != null && wrong == null && typed != port) Muted(warning)
}

@Composable
private fun Remove(settings: SiteSettings, program: Boolean, onRemove: () -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { asking = true }) { Text("Remove this website", color = MaterialTheme.colorScheme.error) }
    if (!asking) return
    AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("Remove ${settings.name}?") },
        text = { Text("It goes offline, and its versions are deleted from this phone" + (if (program) ", with all the data it has stored" else "") + ". The repository on GitHub stays as it is.") },
        confirmButton = { TextButton(onClick = { asking = false; onRemove() }) { Text("Remove") } },
        dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } },
    )
}
