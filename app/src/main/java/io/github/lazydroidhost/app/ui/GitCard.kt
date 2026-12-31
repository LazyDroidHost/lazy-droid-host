package io.github.lazydroidhost.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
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
import io.github.lazydroidhost.app.git.GitAddress
import io.github.lazydroidhost.app.git.GitCheck
import io.github.lazydroidhost.app.git.GitKey
import io.github.lazydroidhost.app.git.GitLogin
import io.github.lazydroidhost.app.git.GitServer
import io.github.lazydroidhost.design.Choice
import io.github.lazydroidhost.design.Muted
import io.github.lazydroidhost.design.Pick
import io.github.lazydroidhost.design.Picker
import io.github.lazydroidhost.design.Section
import io.github.lazydroidhost.design.StateMark
import io.github.lazydroidhost.design.Symbol
import io.github.lazydroidhost.design.SymbolButton
import io.github.lazydroidhost.design.SymbolRow
import io.github.lazydroidhost.design.Working
import io.github.lazydroidhost.design.Wrong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val GIT_GUIDE = "https://github.com/LazyDroidHost/lazy-droid-host/blob/main/docs/GIT.md"

/** All git servers, and which websites come from them. */
@Composable
internal fun GitServersCard(app: HostApp, all: HostSettings) {
    val links = LocalUriHandler.current
    var adding by rememberSaveable { mutableStateOf(false) }
    var added by rememberSaveable { mutableStateOf<String?>(null) }
    Section("Git servers", Symbol.BRANCH) {
        Muted("For websites from private repositories, or from other places than GitHub, such as GitLab or a server of your own. Several websites can share a login.")
        for (one in all.gitServers) key(one.id) {
            OneGitServer(app, one, all.sitesFrom(one.id).map { it.name }, isNew = one.id == added)
            HorizontalDivider()
        }
        if (adding) {
            BackHandler { adding = false }
            GitServerForm(app, "", null, { adding = false }) {
                adding = false
                added = it
            }
        } else Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SymbolButton("Add a git server", Symbol.ADD) { adding = true }
            SymbolButton("Guide", Symbol.GUIDE) { runCatching { links.openUri(GIT_GUIDE) } }
        }
    }
}

@Composable
private fun OneGitServer(app: HostApp, one: GitServer, users: List<String>, isNew: Boolean) {
    val known by app.gitServers.known.collectAsStateWithLifecycle()
    var open by rememberSaveable { mutableStateOf(isNew) }
    var replacing by rememberSaveable { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf(false) }
    val lost = one.login != GitLogin.NONE && one.id !in known
    val used = if (users.isEmpty()) "Not in use" else "Used by ${users.joinToString()}"
    SymbolRow(Symbol.BRANCH, one.name, "${one.login.title}. $used.", { open = !open })
    if (lost) Wrong("Its ${if (one.login == GitLogin.SSH_KEY) "key" else "password"} isn't on this phone. Tap Replace login.")
    if (replacing) {
        BackHandler { replacing = false }
        if (users.isNotEmpty()) Muted("The new login is for ${users.joinToString()} at once.")
        return GitServerForm(app, one.address, one, { replacing = false }) {
            replacing = false
            open = true
            app.sites.checkFrom(one.id)
        }
    }
    if (!open && !lost) return
    if (open) {
        SelectionContainer { Muted(one.address) }
        if (!lost) {
            if (one.login == GitLogin.SSH_KEY) AddKey(one)
            Test(app, one)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(onClick = { replacing = true }) { Text("Replace login") }
        TextButton(onClick = { renaming = true }) { Text("Rename") }
        TextButton(enabled = users.isEmpty(), onClick = { removing = true }) { Text("Remove") }
    }
    if (renaming) {
        var name by rememberSaveable { mutableStateOf(one.name) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Rename the git server") },
            text = { OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Name") }) },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { renaming = false; app.gitServers.rename(one.id, name) }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } },
        )
    }
    if (removing) AlertDialog(
        onDismissRequest = { removing = false },
        title = { Text("Remove ${one.name}?") },
        text = { Text("Its login is deleted from this phone." + if (one.login == GitLogin.SSH_KEY) " Delete the key on ${one.host} too: nobody has it anymore." else "") },
        confirmButton = { TextButton(onClick = { removing = false; app.gitServers.remove(one.id) }) { Text("Remove") } },
        dismissButton = { TextButton(onClick = { removing = false }) { Text("Cancel") } },
    )
}

/** The key that the git server has to know, and where to add it there. [path] is the repository that it's for, if somebody has said so. */
@Composable
internal fun AddKey(server: GitServer, path: String? = null) {
    val context = LocalContext.current
    val links = LocalUriHandler.current
    val key = server.publicKey ?: return
    Text("Public key", style = MaterialTheme.typography.titleMedium)
    Muted(
        when (server.host) {
            "github.com" -> "Copy it and add it on GitHub. Safest is a key for only one repository: in its Settings under Deploy keys, with \"Allow write access\" off. For all your repositories, add it in your own settings under SSH keys."
            "gitlab.com" -> "Copy it and add it on GitLab. Safest is a key for only some projects: in their Settings > Repository > Deploy keys, without write permissions. For all your projects, add it in your own settings under SSH Keys."
            else -> "Copy it and add it on ${server.host}. Safest is a key for only some repositories: in their settings under Deploy keys, without write access. For all your repositories, add it in your own settings under SSH keys."
        },
    )
    SelectionContainer { Text(key, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        SymbolButton("Copy", Symbol.COPY) { copy(context, "Public key", key) }
        SymbolButton("Open ${server.host}", Symbol.OPEN) {
            runCatching {
                links.openUri(
                    when (server.host) {
                        "github.com" -> if (path == null) "https://github.com/settings/keys" else "https://github.com/$path/settings/keys/new"
                        "gitlab.com" -> if (path == null) "https://gitlab.com/-/user_settings/ssh_keys" else "https://gitlab.com/$path/-/settings/repository"
                        else -> "https://${server.host}"
                    },
                )
            }
        }
    }
}

/** Asks a saved git server if all is well. */
@Composable
internal fun Test(app: HostApp, server: GitServer) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    // Of this login only.
    var found by remember(server.id, server.login, server.publicKey) { mutableStateOf<GitCheck?>(null) }

    fun test(server: GitServer) {
        busy = true
        scope.launch {
            found = withContext(Dispatchers.IO) { app.gitServers.check(server) }
            busy = false
            // Whatever waited for this can go on.
            if (found == GitCheck.Good) app.sites.checkFrom(server.id)
        }
    }
    when (val now = found) {
        null -> Unit
        GitCheck.Good -> StateMark(if (server.login == GitLogin.SSH_KEY) "It answers, and knows the key" else "It answers", Symbol.GOOD)
        is GitCheck.UnknownKey -> Wrong("${now.problem} Add it there, then test again.")
        is GitCheck.Failed -> Wrong(now.problem)
        is GitCheck.Compare -> Compare(server, now, { found = null }) {
            app.gitServers.trust(server.id, now.fingerprint)
            test(server.copy(fingerprint = now.fingerprint))
        }
    }
    if (found == GitCheck.Good && server.login == GitLogin.PASSWORD) Muted("Whether it accepts the login, you see when a website comes from there.")
    if (busy) Working("Asking ${server.host}", null) else SymbolButton("Test", Symbol.REFRESH) { test(server) }
}

/** Nobody but the user can say if it's the right server. Asked once, and again if it shows something else. */
@Composable
private fun Compare(server: GitServer, found: GitCheck.Compare, cancel: () -> Unit, trust: () -> Unit) = AlertDialog(
    onDismissRequest = cancel,
    title = { Text(if (found.changed) "Is this still your server?" else "Is this your server?") },
    text = {
        val what = if (server.scheme == "ssh") "key" else "certificate"
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (found.changed) Text("${server.host} has another $what than before. That's normal after somebody has set it up again. If nobody did, don't go on.", color = MaterialTheme.colorScheme.error)
            else Text(
                if (server.scheme == "ssh") "The phone sees ${server.host} for the first time. Compare its fingerprint with the one that the server's owner knows, so nobody else can take its place."
                else "${server.host} has a certificate that it made itself. Compare its fingerprint with the one that the server's owner knows, so nobody else can read the password.",
            )
            Text("SHA-256 fingerprint", style = MaterialTheme.typography.labelLarge)
            val text = if (server.scheme == "ssh") found.fingerprint else found.fingerprint.chunked(24).joinToString("\n")
            SelectionContainer { Text(text, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall) }
            Muted(
                if (server.scheme == "ssh") "On the server, this shows it: ssh-keygen -lf followed by its host key, often /etc/ssh/ssh_host_ed25519_key.pub"
                else "A browser on a computer shows it too: open the server there, and look at its certificate.",
            )
        }
    },
    confirmButton = { TextButton(onClick = trust) { Text("It's the same") } },
    dismissButton = { TextButton(onClick = cancel) { Text("Cancel") } },
)

/**
 * The form for a git server, or for a new login of the one that is there [before]. [start] is an address that somebody has typed
 * already, maybe that of a repository.
 */
@Composable
internal fun GitServerForm(app: HostApp, start: String, before: GitServer?, cancel: () -> Unit, done: (String) -> Unit) {
    KeepScreenPrivate()
    val links = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf(start) }
    var chosen by rememberSaveable { mutableStateOf(before?.login) }
    var typedUser by rememberSaveable { mutableStateOf(before?.user) }
    var ownKey by rememberSaveable { mutableStateOf(false) }
    // Not rememberSaveable: Android would keep them outside of the encrypted storage.
    var password by remember { mutableStateOf("") }
    var pasted by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }
    // A second try, after comparing the fingerprint, takes the same one.
    var made by remember { mutableStateOf<GitKey?>(null) }
    var fingerprint by remember { mutableStateOf(before?.fingerprint) }
    var compare by remember { mutableStateOf<Pair<GitServer, GitCheck.Compare>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    val address = GitAddress.parse(text)
    val login = chosen ?: if (address?.scheme?.startsWith("http") == true) GitLogin.PASSWORD else GitLogin.SSH_KEY
    val ssh = login == GitLogin.SSH_KEY
    val user = typedUser ?: address?.user?.takeIf { ssh == (address.scheme == "ssh") } ?: if (ssh) "git" else ""
    val server = address?.let {
        val scheme = if (ssh) "ssh" else if (it.scheme == "http") "http" else "https"
        // The port in an address for the browser isn't the one for SSH.
        val port = if (it.scheme == null || it.scheme == scheme) it.port else 0
        GitServer(before?.id.orEmpty(), before?.name ?: it.host, scheme, it.host, port, if (login == GitLogin.NONE) "" else user.trim(), login, fingerprint = fingerprint)
    }

    fun connect() {
        val wanted = server ?: return
        problem = null
        busy = true
        scope.launch {
            try {
                val key = if (!ssh) null else withContext(Dispatchers.IO) { if (ownKey) app.gitServers.readKey(pasted, passphrase) else made ?: app.gitServers.newKey() }
                if (!ownKey) made = key
                val secret = key?.private ?: if (login == GitLogin.PASSWORD) password else ""
                val complete = wanted.copy(publicKey = key?.public, fingerprint = fingerprint)
                when (val found = withContext(Dispatchers.IO) { app.gitServers.check(complete, secret) }) {
                    is GitCheck.Compare -> compare = complete to found
                    is GitCheck.Failed -> problem = found.problem
                    // A new key can't be known there yet.
                    GitCheck.Good, is GitCheck.UnknownKey -> done(
                        withContext(Dispatchers.IO) { if (before == null) app.gitServers.add(complete, secret) else before.id.also { app.gitServers.replace(complete, secret) } },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = e.message ?: "This doesn't work."
            } finally {
                busy = false
            }
        }
    }

    OutlinedTextField(
        text, { text = it; problem = null }, Modifier.fillMaxWidth(), enabled = !busy, singleLine = true, label = { Text("Address") }, placeholder = { Text("git.example.com") },
        isError = text.isNotBlank() && server == null || before != null && server != null && server.host != before.host,
        supportingText = {
            Text(
                when {
                    before != null && server != null && server.host != before.host -> "Your websites come from ${before.host}. For another server, add a new one."
                    server == null -> "The address of a repository works too."
                    else -> "Connects to ${server.address}"
                },
            )
        },
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri),
    )
    Picker(
        "Login",
        listOf(
            Pick(GitLogin.SSH_KEY, GitLogin.SSH_KEY.title, "Made on this phone, or one of yours"),
            Pick(GitLogin.PASSWORD, GitLogin.PASSWORD.title, "The one you use for git, over https"),
            Pick(GitLogin.NONE, GitLogin.NONE.title, "Only for public repositories"),
        ),
        login,
    ) { chosen = it; typedUser = null; fingerprint = null; problem = null }
    if (login != GitLogin.NONE) OutlinedTextField(
        user, { typedUser = it }, Modifier.fillMaxWidth(), enabled = !busy, singleLine = true, label = { Text("User name") },
        supportingText = if (ssh) ({ Text("Almost always git") }) else null, keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
    )
    when (login) {
        GitLogin.PASSWORD -> {
            OutlinedTextField(
                password, { password = it }, Modifier.fillMaxWidth(), enabled = !busy, singleLine = true, label = { Text("Password or token") },
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
            )
            when (server?.host) {
                "github.com" -> {
                    Muted("GitHub only takes a token here, not your password. Make one that may only read: under Repository permissions, set Contents to Read-only.")
                    SymbolButton("Make a token", Symbol.OPEN) { runCatching { links.openUri("https://github.com/settings/personal-access-tokens/new") } }
                }
                "gitlab.com" -> {
                    Muted("Best is a token that may only read: with the scope read_repository.")
                    SymbolButton("Make a token", Symbol.OPEN) { runCatching { links.openUri("https://gitlab.com/-/user_settings/personal_access_tokens") } }
                }
                else -> Muted("Best is a token that may only read repositories. Most servers can make one, in your settings there under Applications or Access tokens.")
            }
        }
        GitLogin.SSH_KEY -> {
            Column(Modifier.selectableGroup()) {
                Choice("Make a new key on this phone", !ownKey) { ownKey = false; problem = null }
                Choice("Paste a key that I have", ownKey) { ownKey = true; problem = null }
            }
            if (ownKey) {
                OutlinedTextField(
                    pasted, { pasted = it; problem = null }, Modifier.fillMaxWidth().heightIn(max = 160.dp), enabled = !busy, label = { Text("Private key") },
                    placeholder = { Text("-----BEGIN OPENSSH PRIVATE KEY-----") }, textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
                )
                OutlinedTextField(
                    passphrase, { passphrase = it; problem = null }, Modifier.fillMaxWidth(), enabled = !busy, singleLine = true, label = { Text("Passphrase, if it has one") },
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
                )
            } else Muted("Next, you see what to add to the git server.")
        }
        GitLogin.NONE -> Unit
    }
    if (server?.scheme == "http") Wrong("Without https, anybody on the way can read along" + if (login == GitLogin.PASSWORD) ", also the password." else ".")
    problem?.let { Wrong(it) }
    if (busy) Working("Asking ${server?.host}", null)
    val ready = server != null && (before == null || server.host == before.host) && when (login) {
        GitLogin.SSH_KEY -> user.isNotBlank() && (!ownKey || pasted.isNotBlank())
        GitLogin.PASSWORD -> password.isNotEmpty()
        GitLogin.NONE -> true
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(enabled = ready && !busy, onClick = ::connect) { Text("Connect") }
        TextButton(enabled = !busy, onClick = cancel) { Text("Cancel") }
    }
    compare?.let { (asked, found) ->
        Compare(asked, found, { compare = null }) {
            compare = null
            fingerprint = found.fingerprint
            connect()
        }
    }
}
