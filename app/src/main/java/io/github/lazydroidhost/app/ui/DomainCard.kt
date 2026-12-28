package io.github.lazydroidhost.app.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.tunnel.CloudflaredTunnel
import io.github.lazydroidhost.app.tunnel.Route
import io.github.lazydroidhost.app.tunnel.TunnelState
import io.github.lazydroidhost.app.tunnel.TunnelToken
import io.github.lazydroidhost.app.tunnel.addressOf
import kotlinx.coroutines.delay

/** The addresses on the internet that lead to the website on [port]. */
internal fun publicAddresses(port: Int, domain: TunnelState, temporary: TunnelState): List<String> = listOfNotNull(
    (domain as? TunnelState.Connected)?.routes?.addressOf(port),
    (temporary as? TunnelState.Connected)?.url,
)

/** The tunnel for the user's own domain, which all websites share. */
@Composable
internal fun DomainCard(
    tunnel: CloudflaredTunnel,
    state: TunnelState,
    serverRuns: Boolean,
    settings: HostSettings,
    update: ((HostSettings) -> HostSettings) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SwitchRow(
                "My own domain",
                "Puts the websites on the internet through one Cloudflare Tunnel. Each one can have its own address.",
                settings.ownDomain,
            ) { on -> update { it.copy(ownDomain = on) } }
            if (!settings.ownDomain) return@Column
            Token(settings) { token -> update { it.copy(tunnelToken = token) } }
            if (settings.tunnelToken == null) return@Column
            when {
                !serverRuns -> Muted("Connects when you tap Start.")
                state is TunnelState.Connected -> {
                    Text("Connected", color = MaterialTheme.colorScheme.primary)
                    Domains(state.routes, settings)
                }
                else -> TunnelProblem(state)
            }
            TunnelLogView(tunnel)
        }
    }
}

/** Which address leads to which website, and which ones lead nowhere. */
@Composable
private fun Domains(routes: List<Route>, settings: HostSettings) {
    val missing = settings.sites.filter { site -> routes.none { it.leadsTo(site.port) } }
    for (route in routes) {
        val site = settings.sites.firstOrNull { route.leadsTo(it.port) }
        when {
            settings.admin.enabled && route.leadsTo(settings.admin.port) -> Text("${route.hostname}${route.path} \u2192 the admin page")
            site != null -> Text("${route.hostname}${route.path} \u2192 ${site.name}, port ${site.port}")
            // Routes to other devices may be there on purpose. One to this phone should end at a website.
            route.port != null -> Text(
                "${route.hostname}${route.path} \u2192 port ${route.port}, which no website here uses.",
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
    if (missing.isNotEmpty() && rememberWaited()) {
        Muted("Without an address on your domain: ${missing.joinToString { it.name }}. The settings of a website show how to add one.")
    }
}

/** On the screen of one website: its address on the user's own domain. If it has none yet, [missing] says what to do. */
@Composable
internal fun DomainAddress(port: Int, routes: List<Route>, missing: @Composable () -> Unit) {
    val address = routes.addressOf(port)
    if (address != null) {
        SelectionContainer { Text(address, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyLarge) }
        return
    }
    routes.firstOrNull { it.leadsTo(port) }?.let { return Text("All addresses of ${it.hostname} lead here.") }
    if (rememberWaited()) missing() else Text("Connecting\u2026")
}

/** How to give the website on [port] an address. */
@Composable
internal fun MissingRoute(port: Int, routes: List<Route>, usedPorts: List<Int>) {
    Text("No address yet. Add one in Cloudflare:")
    routes.firstOrNull { it.port != null && it.port !in usedPorts }?.let {
        Muted("If ${it.hostname} is meant for this website, change its service URL to http://localhost:$port instead.")
    }
    RouteSteps(port)
}

/** The routes arrive a moment after the connection. Until then, it's too early to say that one is missing. */
@Composable
private fun rememberWaited(): Boolean {
    var waited by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(5_000)
        waited = true
    }
    return waited
}

@Composable
private fun Token(settings: HostSettings, save: (String?) -> Unit) {
    if (settings.tunnelToken != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Token saved", Modifier.weight(1f))
            TextButton(onClick = { save(null) }) { Text("Remove") }
        }
        return
    }
    val focus = LocalFocusManager.current
    // Not rememberSaveable: Android would write the token to disk with the state of the screen.
    var text by remember { mutableStateOf("") }
    val token = TunnelToken.find(text)
    fun saveTyped() {
        if (token == null) return
        focus.clearFocus()
        save(token)
        text = ""
    }
    TokenSteps()
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        label = { Text("Token or install command") },
        isError = text.isNotBlank() && token == null,
        supportingText = { if (text.isNotBlank() && token == null) Text("This isn't a complete tunnel token.") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(
            autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { saveTyped() }),
        modifier = Modifier.fillMaxWidth(),
    )
    Button(enabled = token != null, onClick = ::saveTyped) { Text("Save") }
}

@Composable
internal fun TemporaryStatus(state: TunnelState) {
    val url = (state as? TunnelState.Connected)?.url ?: return TunnelProblem(state)
    SelectionContainer { Text(url, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyLarge) }
}

/** Why a tunnel isn't connected. */
@Composable
internal fun TunnelProblem(state: TunnelState) {
    val error = MaterialTheme.colorScheme.error
    when (state) {
        TunnelState.Off, TunnelState.Connecting, is TunnelState.Connected -> Text("Connecting\u2026")
        TunnelState.NotBundled -> Text("This phone's processor isn't supported.", color = error)
        TunnelState.WaitingForNetwork -> Text("Waiting for a network.", color = error)
        is TunnelState.Reconnecting ->
            Text(listOfNotNull("Not connected. Trying again.", state.reason).joinToString(" "), color = error)
    }
}

/** What cloudflared says, for when it doesn't connect. */
@Composable
internal fun TunnelLogView(tunnel: CloudflaredTunnel) {
    var open by rememberSaveable { mutableStateOf(false) }
    TextButton(onClick = { open = !open }) { Text(if (open) "Hide log" else "Show log") }
    if (!open) return
    val lines by tunnel.log.collectAsStateWithLifecycle()
    SelectionContainer(Modifier.horizontalScroll(rememberScrollState())) {
        Text(
            lines.takeLast(40).joinToString("\n").ifEmpty { "Nothing yet." },
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
            softWrap = false,
        )
    }
}
