package io.github.lazydroidhost.app.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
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
import io.github.lazydroidhost.app.PublicMode
import io.github.lazydroidhost.app.tunnel.CloudflaredTunnel
import io.github.lazydroidhost.app.tunnel.TunnelState
import io.github.lazydroidhost.app.tunnel.TunnelToken

/** Whether the site is on the internet, and at which address. */
@Composable
internal fun PublicCard(
    tunnel: CloudflaredTunnel,
    state: TunnelState,
    serverRuns: Boolean,
    settings: HostSettings,
    apply: (HostSettings) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Public address", style = MaterialTheme.typography.titleLarge)
            Muted("Puts the site on the internet through Cloudflare Tunnel. Anyone with the address can open it.")
            Column(Modifier.selectableGroup()) {
                for (mode in PublicMode.entries) {
                    Choice(
                        when (mode) {
                            PublicMode.OFF -> "Off"
                            PublicMode.TEMPORARY -> "Temporary address"
                            PublicMode.OWN_DOMAIN -> "My own domain"
                        },
                        selected = mode == settings.public,
                    ) { if (mode != settings.public) apply(settings.copy(public = mode)) }
                }
            }
            when (settings.public) {
                PublicMode.OFF -> Unit
                PublicMode.TEMPORARY -> Muted("For trying it out. Needs no account, but the address changes with every start.")
                PublicMode.OWN_DOMAIN -> Token(settings, apply)
            }
            if (settings.public == PublicMode.TEMPORARY || (settings.public == PublicMode.OWN_DOMAIN && settings.tunnelToken != null)) {
                if (serverRuns) Status(state) else Muted("Connects when the web server starts.")
                Log(tunnel)
            }
        }
    }
}

@Composable
private fun Token(settings: HostSettings, apply: (HostSettings) -> Unit) {
    if (settings.tunnelToken != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Token saved", Modifier.weight(1f))
            TextButton(onClick = { apply(settings.copy(tunnelToken = null)) }) { Text("Remove") }
        }
        return
    }
    val focus = LocalFocusManager.current
    // Not rememberSaveable: Android would write the token to disk with the state of the screen.
    var text by remember { mutableStateOf("") }
    val token = TunnelToken.find(text)
    fun save() {
        if (token == null) return
        focus.clearFocus()
        apply(settings.copy(tunnelToken = token))
        text = ""
    }
    Muted(
        "1. In Cloudflare, create a tunnel of the type Cloudflared, and copy its token or install command.\n" +
            "2. Give the tunnel a public hostname with the service http://localhost:${settings.port}.\n" +
            "3. Paste the token here.",
    )
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        label = { Text("Tunnel token") },
        isError = text.isNotBlank() && token == null,
        supportingText = { if (text.isNotBlank() && token == null) Text("This isn't a complete tunnel token.") },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(
            autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { save() }),
        modifier = Modifier.fillMaxWidth(),
    )
    Button(enabled = token != null, onClick = ::save) { Text("Save") }
}

@Composable
private fun Status(state: TunnelState) {
    val error = MaterialTheme.colorScheme.error
    when (state) {
        TunnelState.Off, TunnelState.Connecting -> Text("Connecting…")
        TunnelState.NotBundled -> Text("This phone's processor isn't supported.", color = error)
        TunnelState.WaitingForNetwork -> Text("Waiting for a network.", color = error)
        is TunnelState.Reconnecting -> Text("Not connected. Trying again. ${state.reason}", color = error)
        is TunnelState.Connected -> {
            Text("Connected", color = MaterialTheme.colorScheme.primary)
            state.url?.let { SelectionContainer { Text(it, style = MaterialTheme.typography.bodyLarge) } }
            state.warning?.let { Text(it, color = error) }
        }
    }
}

/** What cloudflared says, for when it doesn't connect. */
@Composable
private fun Log(tunnel: CloudflaredTunnel) {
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
