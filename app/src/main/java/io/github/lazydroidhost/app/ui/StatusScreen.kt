package io.github.lazydroidhost.app.ui

import android.Manifest
import android.app.KeyguardManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lazydroidhost.app.BuildConfig
import io.github.lazydroidhost.app.HostApp
import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.service.HostService
import io.github.lazydroidhost.app.service.HostState
import io.github.lazydroidhost.app.service.localAddresses
import io.github.lazydroidhost.app.site.SiteVersion
import io.github.lazydroidhost.app.tunnel.TunnelState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatusScreen(app: HostApp) {
    val context = LocalContext.current
    val state by HostService.state.collectAsStateWithLifecycle()
    val settings by app.settings.values.collectAsStateWithLifecycle()
    val tunnel by app.tunnel.state.collectAsStateWithLifecycle()
    val deploy by app.deployer.status.collectAsStateWithLifecycle()
    val problems by app.problems.problems.collectAsStateWithLifecycle()

    fun apply(changed: HostSettings) {
        val reopen = changed.port != settings.port || changed.localNetwork != settings.localNetwork
        app.settings.save(changed)
        if (reopen && state is HostState.Running) HostService.start(context)
    }

    Scaffold(topBar = { TopAppBar(title = { Text("LazyDroidHost") }) }) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ServerCard(state, deploy.live, (tunnel as? TunnelState.Connected)?.url)
            if (state is HostState.Running) BatteryCard()
            SiteCard(app.deployer, deploy, settings, ::apply)
            PublicCard(app.tunnel, tunnel, state is HostState.Running, settings, ::apply)
            ProblemsCard(problems)
            SettingsCard(settings, ::apply)
            Text(
                "Version ${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ServerCard(state: HostState, live: SiteVersion?, publicUrl: String?) {
    val context = LocalContext.current
    val links = LocalUriHandler.current
    // The server also runs without the permission; only its notification stays hidden.
    val askThenStart = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        HostService.start(context)
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                when (state) {
                    HostState.Stopped -> "Asleep"
                    HostState.Starting -> "Waking up"
                    is HostState.Running -> "Awake"
                    is HostState.Failed -> "Couldn't start"
                },
                style = MaterialTheme.typography.headlineSmall,
            )
            when (state) {
                is HostState.Running -> {
                    Muted(if (live == null) "Serving the welcome page." else "Serving ${live.tag} of ${live.repo}.")
                    Addresses(state, publicUrl)
                }
                is HostState.Failed -> Text(state.message, color = MaterialTheme.colorScheme.error)
                else -> Muted("Start the web server to serve your site from this phone.")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (state is HostState.Running) {
                    // runCatching: a phone without a browser would otherwise crash the app.
                    Button(onClick = { runCatching { links.openUri(publicUrl ?: "http://127.0.0.1:${state.port}/") } }) { Text("Open") }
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
            }
        }
    }
}

@Composable
private fun Addresses(state: HostState.Running, publicUrl: String?) {
    val context = LocalContext.current
    // Looked up again now and then, because the address changes with the Wi-Fi network.
    val addresses by produceState(emptyList<String>(), state) {
        while (state.localNetwork && isActive) {
            value = withContext(Dispatchers.IO) { localAddresses(context) }
            delay(5_000)
        }
    }
    SelectionContainer {
        Column {
            publicUrl?.let { Text(it, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary) }
            Text("http://127.0.0.1:${state.port}", style = MaterialTheme.typography.bodyLarge)
            addresses.forEach { Text("http://$it:${state.port}", style = MaterialTheme.typography.bodyLarge) }
        }
    }
    if (!state.localNetwork && publicUrl == null) Muted("Only this phone can open it.")
}

@Composable
private fun SettingsCard(settings: HostSettings, apply: (HostSettings) -> Unit) {
    val focus = LocalFocusManager.current
    var port by rememberSaveable(settings.port) { mutableStateOf(settings.port.toString()) }
    val typed = port.toIntOrNull()?.takeIf { it in HostSettings.PORTS }
    // Until the first unlock after a restart, Android keeps the storage of apps encrypted.
    val keyguard = LocalContext.current.getSystemService(KeyguardManager::class.java)
    var locked by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        locked = keyguard.isDeviceSecure
        onPauseOrDispose { }
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Settings", style = MaterialTheme.typography.titleLarge)
            SwitchRow(
                "Start with the phone",
                "After a restart, the site comes back by itself, unless you stopped it." +
                    if (locked) " This phone has a screen lock, so it first has to be unlocked once." else "",
                settings.startWithPhone,
            ) { apply(settings.copy(startWithPhone = it)) }
            SwitchRow(
                "Local network",
                "Other devices on the same network can open the site.",
                settings.localNetwork,
            ) { apply(settings.copy(localNetwork = it)) }
            SwitchRow(
                "Single-page app",
                "Unknown addresses show the start page instead of \"not found\".",
                settings.singlePageApp,
            ) { apply(settings.copy(singlePageApp = it)) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                fun save() {
                    typed?.let { apply(settings.copy(port = it)) }
                    focus.clearFocus()
                }
                OutlinedTextField(
                    value = port,
                    onValueChange = { text -> port = text.filter(Char::isDigit).take(5) },
                    label = { Text("Port") },
                    supportingText = { Text("${HostSettings.PORTS.first} to ${HostSettings.PORTS.last}") },
                    isError = typed == null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (typed != null) save() }),
                    modifier = Modifier.weight(1f),
                )
                OutlinedButton(enabled = typed != null && typed != settings.port, onClick = ::save) { Text("Save") }
            }
        }
    }
}

@Composable
private fun SwitchRow(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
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

@Composable
internal fun Muted(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
