package io.github.lazydroidhost.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.lazydroidhost.app.HostApp
import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.deploy.GitPlace
import io.github.lazydroidhost.app.deploy.Repo
import io.github.lazydroidhost.app.git.GitAddress
import io.github.lazydroidhost.app.git.GitLogin
import io.github.lazydroidhost.app.git.GitServer
import io.github.lazydroidhost.design.Muted
import io.github.lazydroidhost.design.Pick
import io.github.lazydroidhost.design.Picker
import io.github.lazydroidhost.design.Symbol
import io.github.lazydroidhost.design.SymbolButton

/** Stands for GitHub's releases where otherwise the ID of a git server goes. */
private const val RELEASES = ""

/** What somebody has typed or pasted, taken apart: where it leads to, and the repository there. */
internal data class TypedRepo(val server: String, val text: String) {
    companion object {
        /** Finds the git server in an address by itself, so nobody has to choose what they have pasted already. */
        fun of(text: String, server: String, servers: List<GitServer>): TypedRepo {
            val address = GitAddress.parse(text)?.takeIf { it.path.isNotEmpty() } ?: return TypedRepo(server, text)
            if (servers.any { it.id == server && it.host == address.host }) return TypedRepo(server, address.path)
            if (Repo.parse(text) != null) return TypedRepo(RELEASES, text)
            return servers.firstOrNull { it.host == address.host }?.let { TypedRepo(it.id, address.path) } ?: TypedRepo(server, text)
        }
    }
}

/** Where a website comes from: the releases of a GitHub repository, or a branch on a git server. */
@Composable
internal fun RepoForm(app: HostApp, all: HostSettings, repo: Repo?, typed: String, onType: (String) -> Unit, onCancel: (() -> Unit)?, onSave: (Repo) -> Unit) {
    val focus = LocalFocusManager.current
    val links = LocalUriHandler.current
    val start = remember { if (repo == null) TypedRepo.of(typed, RELEASES, all.gitServers) else TypedRepo(repo.git?.server ?: RELEASES, repo.path) }
    var from by rememberSaveable { mutableStateOf(start.server) }
    var text by rememberSaveable { mutableStateOf(start.text) }
    var branch by rememberSaveable { mutableStateOf(repo?.git?.branch ?: GitPlace.BRANCH) }
    var adding by rememberSaveable { mutableStateOf(false) }
    // Its key has to be added there first.
    var added by rememberSaveable { mutableStateOf<String?>(null) }
    val server = all.gitServers.firstOrNull { it.id == from }
    val chosen = if (server == null) Repo.parse(text) else Repo.parse(text, GitPlace(server.id, server.host, branch.trim()))
    val stranger = GitAddress.parse(text)?.takeIf { it.path.isNotEmpty() && chosen == null && it.host != "github.com" }

    // The keyboard would otherwise cover the button that belongs to the field.
    val buttons = remember { BringIntoViewRequester() }
    var focused by remember { mutableStateOf(false) }
    val keyboardHeight = WindowInsets.ime.getBottom(LocalDensity.current)
    LaunchedEffect(focused, keyboardHeight) {
        if (focused && keyboardHeight > 0) buttons.bringIntoView()
    }

    fun type(it: String, server: String = from) {
        val now = TypedRepo.of(it, server, all.gitServers)
        from = now.server
        text = now.text
        // As an address, so that it isn't taken for a repository on GitHub later.
        val host = all.gitServers.firstOrNull { one -> one.id == now.server }?.host
        onType(if (host == null) now.text else if (host == "github.com") "" else "git@$host:${now.text}")
    }

    fun save() {
        if (chosen == null) return
        focus.clearFocus()
        onSave(chosen)
    }

    Picker(
        "From",
        listOf(Pick(RELEASES, "GitHub releases", "Of a public repository")) + all.gitServers.map { Pick(it.id, it.name, "Branch on ${it.address}") } +
            Pick(null, "Another git server", "For private repositories, GitLab, or a server of your own"),
        if (adding) null else server?.id ?: RELEASES,
    ) { id ->
        adding = id == null
        if (id != null) type(text, id)
    }
    if (adding) {
        BackHandler { adding = false }
        return GitServerForm(app, if (stranger != null) text else "", null, { adding = false }) { id ->
            adding = false
            added = id
            from = id
            // The settings know the new one, but this screen may not have heard of it yet.
            text = stranger?.path ?: if (Repo.parse(text) == null) "" else text
        }
    }
    if (server != null && server.id == added && server.login == GitLogin.SSH_KEY) {
        AddKey(server, chosen?.path)
        Test(app, server)
        HorizontalDivider()
        Text("Repository", style = MaterialTheme.typography.titleMedium)
    }
    Muted(
        if (server == null) "A public GitHub repository whose releases have a site.zip, or for web apps with a program, an ldh-app.zip."
        else "The branch needs the finished files: those of a website, or an ldh-app.zip for a web app with a program. Each new commit there is a new version.",
    )
    if (server != null) SymbolButton("How to fill the branch", Symbol.GUIDE) { runCatching { links.openUri(GIT_GUIDE) } }
    OutlinedTextField(
        value = text,
        onValueChange = ::type,
        label = { Text("Repository") },
        placeholder = { Text("owner/repo") },
        isError = text.isNotBlank() && chosen == null && stranger == null,
        supportingText = stranger?.let { { Text("${it.host} isn't one of your git servers yet.") } },
        singleLine = true,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = if (server == null) ImeAction.Done else ImeAction.Next),
        keyboardActions = KeyboardActions(onDone = { save() }),
        modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
    )
    if (stranger != null) OutlinedButton(onClick = { adding = true }) { Text("Add ${stranger.host}") }
    if (server != null) OutlinedTextField(
        value = branch,
        onValueChange = { branch = it },
        label = { Text("Branch") },
        isError = !GitPlace.isBranch(branch.trim()),
        singleLine = true,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { save() }),
        modifier = Modifier.fillMaxWidth(),
    )
    Row(Modifier.bringIntoViewRequester(buttons), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(enabled = chosen != null, onClick = ::save) { Text("Install") }
        if (onCancel != null) TextButton(onClick = onCancel) { Text("Cancel") }
    }
}
