package io.github.lazydroidhost.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import io.github.lazydroidhost.app.service.HostService
import io.github.lazydroidhost.app.service.HostState
import io.github.lazydroidhost.app.service.ServerState
import io.github.lazydroidhost.app.service.localAddresses
import io.github.lazydroidhost.app.site.HostedSite
import io.github.lazydroidhost.app.tunnel.TunnelState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** Everything about one website. */
@Composable
internal fun SiteScreen(app: HostApp, site: HostedSite, settings: SiteSettings, all: HostSettings, back: () -> Unit) {
    val state by HostService.state.collectAsStateWithLifecycle()
    val deploy by site.deployer.status.collectAsStateWithLifecycle()
    val domain by app.domainTunnel.state.collectAsStateWithLifecycle()
    val server = (state as? HostState.Running)?.servers?.get(site.id)

    fun change(edit: (SiteSettings) -> SiteSettings) = app.settings.update { it.withSite(site.id, edit) }

    Page(settings.name, back) {
        if (server is ServerState.Failed) Text(server.message, color = MaterialTheme.colorScheme.error)
        SiteCard(site.deployer, deploy, settings, ::change) { app.sites.install(site.id, it) }
        AddressCard(site, settings, all, server, domain, ::change)
        SiteSettingsCard(settings, all, ::change)
        Remove(settings) {
            back()
            app.sites.remove(site.id)
        }
    }
}

/** Where this website can be opened, from the widest reach to the smallest. */
@Composable
private fun AddressCard(
    site: HostedSite,
    settings: SiteSettings,
    all: HostSettings,
    server: ServerState?,
    domain: TunnelState,
    change: ((SiteSettings) -> SiteSettings) -> Unit,
) {
    val tunnel by site.tunnel.state.collectAsStateWithLifecycle()
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Addresses", style = MaterialTheme.typography.titleLarge)
            if (settings.repo == null) Muted("Visitors see a welcome page until you install a website above.")

            Text("Your own domain", style = MaterialTheme.typography.titleMedium)
            when {
                !all.ownDomain || all.tunnelToken == null ->
                    Muted("Off. Set up the tunnel for your domain on the home screen. All websites share it.")
                server !is ServerState.Running -> Muted("Connects when the web server runs.")
                domain is TunnelState.Connected -> DomainAddress(settings.port, domain.routes, all.sites.map { it.port })
                else -> TunnelProblem(domain)
            }
            HorizontalDivider()

            SwitchRow(
                "Temporary address",
                "For trying it out, without an account. Anyone with the address can open the website. " +
                    "It changes with every start.",
                settings.temporary,
            ) { on -> change { it.copy(temporary = on) } }
            if (settings.temporary) {
                if (server is ServerState.Running) TemporaryStatus(tunnel) else Muted("Connects when the web server runs.")
                TunnelLogView(site.tunnel)
            }
            HorizontalDivider()

            SwitchRow(
                "Local network",
                "Other devices on the same network can open this website. Off: only this phone and the addresses above.",
                settings.localNetwork,
            ) { on -> change { it.copy(localNetwork = on) } }
            LocalAddresses(settings.port, settings.localNetwork)
        }
    }
}

@Composable
private fun LocalAddresses(port: Int, localNetwork: Boolean) {
    val context = LocalContext.current
    // Looked up again now and then, because the address changes with the Wi-Fi network.
    val addresses by produceState(emptyList<String>(), localNetwork) {
        value = emptyList()
        while (localNetwork && isActive) {
            value = withContext(Dispatchers.IO) { localAddresses(context) }
            delay(5_000)
        }
    }
    SelectionContainer {
        Column {
            Text("http://127.0.0.1:$port")
            addresses.forEach { Text("http://$it:$port") }
        }
    }
}

@Composable
private fun SiteSettingsCard(settings: SiteSettings, all: HostSettings, change: ((SiteSettings) -> SiteSettings) -> Unit) {
    val focus = LocalFocusManager.current
    var text by rememberSaveable(settings.port) { mutableStateOf(settings.port.toString()) }
    val typed = text.toIntOrNull()?.takeIf { it in HostSettings.PORTS }
    val taken = all.sites.firstOrNull { it.id != settings.id && it.port == typed }
    val valid = typed != null && taken == null

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Settings", style = MaterialTheme.typography.titleLarge)
            SwitchRow(
                "Single-page app",
                "Unknown addresses show the start page instead of \"not found\".",
                settings.singlePageApp,
            ) { on -> change { it.copy(singlePageApp = on) } }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                fun save() {
                    if (typed != null && valid) change { it.copy(port = typed) }
                    focus.clearFocus()
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { new -> text = new.filter(Char::isDigit).take(5) },
                    label = { Text("Port") },
                    supportingText = {
                        Text(
                            if (taken != null) "${taken.name} uses this port."
                            else "${HostSettings.PORTS.first} to ${HostSettings.PORTS.last}, one for each website",
                        )
                    },
                    isError = !valid,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (valid) save() }),
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(enabled = valid && typed != settings.port, onClick = ::save) { Text("Save") }
            }
            if (all.ownDomain && valid && typed != settings.port) {
                Muted("If your domain leads to this website, change the port in Cloudflare too.")
            }
        }
    }
}

@Composable
private fun Remove(settings: SiteSettings, onRemove: () -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { asking = true }) { Text("Remove this website", color = MaterialTheme.colorScheme.error) }
    if (!asking) return
    AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("Remove ${settings.name}?") },
        text = { Text("It goes offline, and its versions are deleted from this phone. The repository on GitHub stays as it is.") },
        confirmButton = { TextButton(onClick = { asking = false; onRemove() }) { Text("Remove") } },
        dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } },
    )
}
