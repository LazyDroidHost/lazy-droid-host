package io.github.lazydroidhost.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.lazydroidhost.app.AdminSettings
import io.github.lazydroidhost.app.HostApp
import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.admin.AdminKey
import io.github.lazydroidhost.app.service.HostState
import io.github.lazydroidhost.app.service.ServerState
import io.github.lazydroidhost.app.service.adminServer
import io.github.lazydroidhost.app.tunnel.TunnelState
import io.github.lazydroidhost.app.tunnel.addressOf
import io.github.lazydroidhost.design.Muted
import io.github.lazydroidhost.design.Panel
import io.github.lazydroidhost.design.StateMark
import io.github.lazydroidhost.design.SwitchRow
import io.github.lazydroidhost.design.Symbol
import io.github.lazydroidhost.design.SymbolButton
import io.github.lazydroidhost.design.Wrong

private const val ADMIN_GUIDE = "https://github.com/LazyDroidHost/lazy-droid-host/blob/main/docs/ADMIN.md"

/** Lets the user manage this phone from a browser or the command line. Only set up here, never from there. */
@Composable
internal fun AdminCard(
    app: HostApp,
    settings: HostSettings,
    state: HostState,
    domain: TunnelState,
    update: ((HostSettings) -> HostSettings) -> Unit,
) {
    val admin = settings.admin
    // Not rememberSaveable: Android would write the key to disk with the state of the screen.
    var key by remember { mutableStateOf<String?>(null) }
    var readKey by remember { mutableStateOf<String?>(null) }

    fun change(edit: (AdminSettings) -> AdminSettings) = update { it.copy(admin = edit(it.admin)) }
    fun newKey() {
        val created = AdminKey.create()
        change { it.copy(keyHash = AdminKey.hash(created)) }
        key = created
    }
    fun switch(on: Boolean) {
        update { all ->
            val port = if (on && all.portProblem(all.admin.port, HostSettings.ADMIN) != null) all.freePort() else all.admin.port
            all.copy(admin = all.admin.copy(enabled = on, port = port))
        }
        if (on && admin.keyHash == null) newKey()
    }

    // Its notification says that the page is open.
    val switchOn = rememberAskedToNotify { switch(true) }
    Panel {
        SwitchRow(
            "Admin page",
            "Manage this phone from a browser on another device, or from the command line.",
            admin.enabled, Symbol.SCREEN,
        ) { on -> if (on) switchOn() else switch(false) }
        if (!admin.enabled) return@Panel

        Key(key, done = { key = null }, create = ::newKey)
        HorizontalDivider()
        ReadKey(
            readKey, exists = admin.readKeyHash != null, done = { readKey = null },
            create = {
                val created = AdminKey.create()
                change { it.copy(readKeyHash = AdminKey.hash(created)) }
                readKey = created
            },
            remove = { change { it.copy(readKeyHash = null) } },
        )
        HorizontalDivider()

        when (val server = state.adminServer) {
            is ServerState.Failed -> Wrong(server.message)
            null -> Muted("Opens when you tap Start.")
            is ServerState.Running -> server.https?.problem?.let { Wrong(it) }
        }
        SwitchRow(
            "Local network",
            "Other devices on the same network can open it." + if (admin.https) "" else " Only for networks you trust: without HTTPS, the key isn't encrypted on its way.",
            admin.localNetwork, Symbol.NETWORK,
        ) { on -> change { it.copy(localNetwork = on) } }
        if (admin.localNetwork) HttpsSettings(app, settings, HostSettings.ADMIN, "Admin page", HttpsChoice(admin.https, admin.httpsPort, admin.certificate)) { new ->
            change { it.copy(https = new.on, httpsPort = new.port, certificate = new.certificate) }
        }
        LocalAddresses(admin.port, state.adminServer)
        HorizontalDivider()

        Anywhere(settings, domain)
        HorizontalDivider()
        PortField(
            admin.port,
            problem = { settings.portProblem(it, HostSettings.ADMIN) },
            warning = "If your domain leads to the admin page, change the port in Cloudflare too.".takeIf { settings.ownDomain },
        ) { port -> change { it.copy(port = port) } }
    }
}

/** Right after a key was made. Later, nobody can see it again. */
@Composable
private fun FreshKey(title: String, key: String, about: String, done: () -> Unit) {
    KeepScreenPrivate()
    val context = LocalContext.current
    Text(title, style = MaterialTheme.typography.titleMedium)
    SelectionContainer {
        Text(key, color = MaterialTheme.colorScheme.primary, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyLarge)
    }
    Text(about)
    // It appears below what was tapped, which may be at the lower edge of the screen.
    val buttons = remember { BringIntoViewRequester() }
    LaunchedEffect(key) {
        withFrameNanos { } // Until then, it has no place yet.
        buttons.bringIntoView()
    }
    Row(Modifier.bringIntoViewRequester(buttons), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(onClick = { copy(context, "Key", key, secret = true) }) { Text("Copy") }
        TextButton(onClick = done) { Text("Done") }
    }
}

@Composable
private fun Key(key: String?, done: () -> Unit, create: () -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    if (key != null) {
        FreshKey("Your key", key, "It's the password for the admin page. Write it down now: it's shown only this once.", done)
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StateMark("Key created", Symbol.KEY, MaterialTheme.colorScheme.primary)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { asking = true }) { Text("New key") }
        }
    }
    if (!asking) return
    AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("Create a new key?") },
        text = { Text("The old one stops working at once. Every browser and program that uses it needs the new one.") },
        confirmButton = { TextButton(onClick = { asking = false; create() }) { Text("Create") } },
        dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } },
    )
}

/** A second key, for programs that only watch the phone. To get another one, remove it and create it again. */
@Composable
private fun ReadKey(key: String?, exists: Boolean, done: () -> Unit, create: () -> Unit, remove: () -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    if (key != null) {
        FreshKey("Your read-only key", key, "It can see how the phone is, and change nothing. Write it down now: it's shown only this once.", done)
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (exists) StateMark("Read-only key created", Symbol.KEY, MaterialTheme.colorScheme.primary) else Text("Read-only key")
            Spacer(Modifier.weight(1f))
            if (exists) TextButton(onClick = { asking = true }) { Text("Remove") } else TextButton(onClick = create) { Text("Create") }
        }
        if (!exists) Muted("For a program that only watches this phone, such as a dashboard. It can't change anything.")
    }
    if (!asking) return
    AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("Remove the read-only key?") },
        text = { Text("It stops working at once. Every program that uses it needs a new one.") },
        confirmButton = { TextButton(onClick = { asking = false; remove() }) { Text("Remove") } },
        dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } },
    )
}

/** Through the tunnel for the user's own domain, if there is a route. */
@Composable
private fun Anywhere(settings: HostSettings, domain: TunnelState) {
    val links = LocalUriHandler.current
    val address = (domain as? TunnelState.Connected)?.routes?.addressOf(settings.admin.port)
    Text("From anywhere", style = MaterialTheme.typography.titleMedium)
    if (address != null) {
        AddressRow(Symbol.CLOUD, "On your own domain", address)
        Muted(
            "Anyone on the internet can open this login page. The key keeps them out, but it's better if they don't even get " +
                "that far: put Cloudflare Access in front, which first checks who somebody is.",
        )
    } else if (!settings.ownDomain || settings.tunnelToken == null) {
        Muted("Needs the tunnel for your own domain, see above.")
    } else {
        Muted("In Cloudflare, add a route to this address, on a subdomain of its own. Then protect it with Cloudflare Access.")
        ServiceUrl(settings.admin.port)
    }
    // runCatching: a phone without a browser would otherwise crash the app.
    SymbolButton("Guide", Symbol.GUIDE) { runCatching { links.openUri(ADMIN_GUIDE) } }
}
