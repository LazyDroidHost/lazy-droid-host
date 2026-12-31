package io.github.lazydroidhost.app.ui

import android.net.Uri
import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lazydroidhost.app.HostApp
import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.service.localAddresses
import io.github.lazydroidhost.app.tls.Certificate
import io.github.lazydroidhost.app.tls.CertificateKind
import io.github.lazydroidhost.app.tls.TlsMaterial
import io.github.lazydroidhost.design.Choice
import io.github.lazydroidhost.design.Muted
import io.github.lazydroidhost.design.Pick
import io.github.lazydroidhost.design.Picker
import io.github.lazydroidhost.design.Section
import io.github.lazydroidhost.design.SwitchRow
import io.github.lazydroidhost.design.Symbol
import io.github.lazydroidhost.design.SymbolButton
import io.github.lazydroidhost.design.SymbolRow
import io.github.lazydroidhost.design.Working
import io.github.lazydroidhost.design.Wrong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val HTTPS_GUIDE = "https://github.com/LazyDroidHost/lazy-droid-host/blob/main/docs/HTTPS.md"

/** What a website or the admin page has chosen for HTTPS. */
internal data class HttpsChoice(val on: Boolean, val port: Int, val certificate: String?)

/**
 * HTTPS for one website, or for the admin page if [owner] is [HostSettings.ADMIN]. Only shown while the local network can connect:
 * nothing else needs it. [name] is what a new certificate is called.
 */
@Composable
internal fun HttpsSettings(app: HostApp, all: HostSettings, owner: String, name: String, choice: HttpsChoice, change: (HttpsChoice) -> Unit) {
    val certificates by app.certificates.all.collectAsStateWithLifecycle()
    var choosing by rememberSaveable { mutableStateOf(false) }
    val chosen = certificates.firstOrNull { it.id == choice.certificate }

    SwitchRow(
        "HTTPS",
        "Encrypts the connections on the local network. Other devices then need the address with https, and nothing else works for them. " +
            "The tunnels go on as before.",
        choice.on, Symbol.KEY,
        // Without a certificate, there is something to do first. That also switches it on.
    ) { on -> if (on && chosen?.material == null) choosing = true else change(choice.copy(on = on)) }
    if (choosing) {
        ChooseCertificate(app, all, certificates, choice.certificate, name, cancel = { choosing = false }) { id ->
            choosing = false
            change(choice.copy(on = true, certificate = id))
        }
        return
    }
    if (!choice.on) return
    if (chosen == null) {
        Wrong("The local network can't connect: HTTPS has no certificate. Choose one.")
        OutlinedButton(onClick = { choosing = true }) { Text("Choose a certificate") }
    } else {
        SymbolRow(Symbol.PAGE, chosen.name, "Certificate, " + expiry(chosen)) { TextButton(onClick = { choosing = true }) { Text("Change") } }
        CertificateDetails(chosen)
    }
    PortField(
        choice.port, problem = { all.portProblem(it, owner, https = true) }, label = "Port for HTTPS",
        hint = "Only for the local network",
    ) { port -> change(choice.copy(port = port)) }
}

private fun expiry(certificate: Certificate): String {
    val time = certificate.expiresAt ?: return "can't be read"
    return (if (time < System.currentTimeMillis()) "expired " else "valid until ") + DateFormat.format("MMM d, yyyy", time)
}

private fun usedBy(users: List<String>) = if (users.isEmpty()) "Not in use" else "Used by ${users.joinToString()}"

@Composable
private fun CertificateDetails(certificate: Certificate) {
    certificate.problem()?.let { Wrong(it) }
    val material = certificate.material ?: return
    Muted("Valid for ${material.names.joinToString().ifEmpty { "no address" }}. With any other address, browsers warn.")
    if (material.isSelfSigned) Muted("Browsers don't know it, so they warn the first time. Compare the fingerprint below with the one they show before you go on.")
    Text("SHA-256 fingerprint", style = MaterialTheme.typography.labelLarge)
    // In rows of 8, so that it can be compared, and never breaks inside of a number.
    SelectionContainer { Text(material.sha256Fingerprint.chunked(24).joinToString("\n"), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
}

/** One of the certificates on the phone, or a new one. */
@Composable
private fun ChooseCertificate(
    app: HostApp, all: HostSettings, certificates: List<Certificate>, current: String?, name: String, cancel: () -> Unit, use: (String) -> Unit,
) {
    val usable = certificates.filter { it.material != null }
    var adding by rememberSaveable { mutableStateOf(usable.isEmpty()) }
    var selected by rememberSaveable { mutableStateOf(current?.takeIf { id -> usable.any { it.id == id } } ?: usable.firstOrNull()?.id) }
    BackHandler(onBack = cancel)
    Text("Certificate", style = MaterialTheme.typography.titleMedium)
    Muted("It proves to browsers that they talk to this phone. Several websites can share one, for example one for *.home.example.com.")
    // Not round buttons: a new one has some of its own right below, and they looked like one list.
    if (usable.isNotEmpty()) Picker(
        "Which one", usable.map { one -> Pick(one.id, one.name, usedBy(all.usersOf(one.id))) } + Pick(null, "A new certificate"),
        if (adding) null else selected,
    ) { id ->
        adding = id == null
        if (id != null) selected = id
    }
    if (adding) NewCertificate(name, cancel) { kind, given, material -> use(app.certificates.add(given, kind, material)) }
    else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(enabled = selected != null, onClick = { selected?.let(use) }) { Text("Use it") }
        TextButton(onClick = cancel) { Text("Cancel") }
    }
}

/** The form for a certificate. [name] is what one made here is called. One from elsewhere has a name of its own. */
@Composable
private fun NewCertificate(name: String, cancel: () -> Unit, save: (CertificateKind, String, TlsMaterial) -> Unit) {
    KeepScreenPrivate()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var kind by rememberSaveable { mutableStateOf(CertificateKind.SELF_SIGNED) }
    var names by rememberSaveable { mutableStateOf((localAddresses(context) + listOf("127.0.0.1", "localhost")).joinToString(", ")) }
    // Not rememberSaveable: Android would keep the key outside of the encrypted storage.
    var certificate by remember { mutableStateOf("") }
    var privateKey by remember { mutableStateOf("") }
    var file by remember { mutableStateOf<Uri?>(null) }
    var password by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) file = it }

    fun create() {
        problem = null
        busy = true
        scope.launch {
            val built = withContext(Dispatchers.IO) {
                runCatching {
                    when (kind) {
                        CertificateKind.SELF_SIGNED -> TlsMaterial.selfSigned(names.split(',', ' ', '\n'))
                        CertificateKind.PEM -> TlsMaterial.fromPem(certificate + "\n" + privateKey)
                        CertificateKind.PKCS12 -> TlsMaterial.fromPkcs12(readSmall(context, file!!), password)
                    }
                }
            }
            busy = false
            built.mapCatching { save(kind, if (kind == CertificateKind.SELF_SIGNED) name else it.names.firstOrNull() ?: name, it) }
                .onFailure { problem = it.message ?: "This certificate can't be used." }
        }
    }

    Column(Modifier.selectableGroup()) {
        Choice("Self-signed: made on this phone. Browsers warn until you trust it", kind == CertificateKind.SELF_SIGNED) { kind = CertificateKind.SELF_SIGNED }
        Choice("Paste certificate and key: for example from Let's Encrypt", kind == CertificateKind.PEM) { kind = CertificateKind.PEM }
        Choice("PKCS#12 file: a .p12 or .pfx file and its password", kind == CertificateKind.PKCS12) { kind = CertificateKind.PKCS12 }
    }
    when (kind) {
        CertificateKind.SELF_SIGNED -> OutlinedTextField(
            names, { names = it }, Modifier.fillMaxWidth(), enabled = !busy, label = { Text("Names and addresses") },
            supportingText = { Text("With commas between them. It's only valid for these.") },
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri),
        )
        CertificateKind.PEM -> {
            Pem("Certificate, with those that follow it", "-----BEGIN CERTIFICATE-----", certificate, !busy, secret = false) { certificate = it }
            Pem("Private key, without a password", "-----BEGIN PRIVATE KEY-----", privateKey, !busy, secret = true) { privateKey = it }
        }
        CertificateKind.PKCS12 -> {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(enabled = !busy, onClick = { runCatching { pick.launch(arrayOf("*/*")) } }) { Text(if (file == null) "Choose file" else "Choose another") }
                Muted(file?.lastPathSegment?.substringAfterLast('/') ?: "No file chosen")
            }
            OutlinedTextField(
                password, { password = it }, Modifier.fillMaxWidth(), enabled = !busy, singleLine = true, label = { Text("Password of the file") },
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
            )
        }
    }
    problem?.let { Wrong(it) }
    if (busy) Working("Working", null)
    val ready = when (kind) {
        CertificateKind.SELF_SIGNED -> names.isNotBlank()
        CertificateKind.PEM -> certificate.isNotBlank() && privateKey.isNotBlank()
        CertificateKind.PKCS12 -> file != null
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(enabled = ready && !busy, onClick = ::create) { Text(if (kind == CertificateKind.SELF_SIGNED) "Create" else "Save") }
        TextButton(enabled = !busy, onClick = cancel) { Text("Cancel") }
    }
}

@Composable
private fun Pem(label: String, example: String, value: String, enabled: Boolean, secret: Boolean, change: (String) -> Unit) = OutlinedTextField(
    value, change, Modifier.fillMaxWidth().heightIn(max = 160.dp), enabled, label = { Text(label) }, placeholder = { Text(example) },
    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
    visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = if (secret) KeyboardType.Password else KeyboardType.Ascii),
)

private fun readSmall(context: android.content.Context, file: Uri): ByteArray {
    val bytes = context.contentResolver.openInputStream(file)?.use { input ->
        val some = ByteArray(MAX_FILE + 1)
        var length = 0
        while (length < some.size) {
            val read = input.read(some, length, some.size - length)
            if (read < 0) break
            length += read
        }
        some.copyOf(length)
    } ?: throw IllegalArgumentException("This file can't be read.")
    require(bytes.size <= MAX_FILE) { "This file is too big for a certificate." }
    return bytes
}

private const val MAX_FILE = 1024 * 1024

/** All certificates on this phone, and who uses them. Renewing one is done here, once for everybody. */
@Composable
internal fun CertificatesCard(app: HostApp, all: HostSettings) {
    val certificates by app.certificates.all.collectAsStateWithLifecycle()
    val links = LocalUriHandler.current
    var adding by rememberSaveable { mutableStateOf(false) }
    Section("Certificates", Symbol.KEY) {
        Muted("For HTTPS on the local network. Switch it on for a website under its Settings, and for the admin page in its own card. Several of them can share a certificate.")
        for (one in certificates) key(one.id) {
            OneCertificate(app, one, all.usersOf(one.id))
            HorizontalDivider()
        }
        if (adding) {
            BackHandler { adding = false }
            NewCertificate("This phone", { adding = false }) { kind, name, material ->
                app.certificates.add(name, kind, material)
                adding = false
            }
        } else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SymbolButton("Add a certificate", Symbol.ADD) { adding = true }
            SymbolButton("Guide", Symbol.GUIDE) { runCatching { links.openUri(HTTPS_GUIDE) } }
        }
    }
}

@Composable
private fun OneCertificate(app: HostApp, one: Certificate, users: List<String>) {
    var open by rememberSaveable { mutableStateOf(false) }
    var replacing by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf(false) }
    SymbolRow(Symbol.PAGE, one.name, "${expiry(one).replaceFirstChar(Char::uppercase)}. ${usedBy(users)}.", { open = !open })
    if (!open) return one.problem()?.let { Wrong(it) } ?: Unit
    CertificateDetails(one)
    if (replacing) {
        BackHandler { replacing = false }
        if (users.isNotEmpty()) Muted("The new one is for ${users.joinToString()} at once. Connections on the local network break off for a moment.")
        NewCertificate(one.name, { replacing = false }) { kind, _, material ->
            app.certificates.replace(one.id, kind, material)
            replacing = false
        }
    } else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(onClick = { replacing = true }) { Text("Replace") }
        TextButton(onClick = { renaming = true }) { Text("Rename") }
        TextButton(enabled = users.isEmpty(), onClick = { removing = true }) { Text("Remove") }
    }
    if (renaming) {
        var name by rememberSaveable { mutableStateOf(one.name) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Rename the certificate") },
            text = { OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Name") }) },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { renaming = false; app.certificates.rename(one.id, name) }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } },
        )
    }
    if (removing) AlertDialog(
        onDismissRequest = { removing = false },
        title = { Text("Remove ${one.name}?") },
        text = { Text("The certificate and its key are deleted from this phone.") },
        confirmButton = { TextButton(onClick = { removing = false; app.certificates.remove(one.id) }) { Text("Remove") } },
        dismissButton = { TextButton(onClick = { removing = false }) { Text("Cancel") } },
    )
}
