package io.github.lazydroidhost.app.ui

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.lazydroidhost.app.SiteSettings
import io.github.lazydroidhost.app.UpdateMode
import io.github.lazydroidhost.app.deploy.Activity
import io.github.lazydroidhost.app.deploy.DeployStatus
import io.github.lazydroidhost.app.deploy.Deployer
import io.github.lazydroidhost.app.deploy.Repo
import kotlinx.coroutines.delay

/** What the website serves: its repository, the last check, and the versions on this phone. */
@Composable
internal fun SiteCard(deployer: Deployer, status: DeployStatus, settings: SiteSettings, setUp: () -> Unit) {
    val repo = settings.repo
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Website", style = MaterialTheme.typography.titleLarge)
            if (repo == null) {
                Muted("Nothing is installed yet. Visitors see a welcome page.")
                Button(onClick = setUp) { Text("Set up") }
            } else {
                SelectionContainer { Text("$repo", style = MaterialTheme.typography.bodyLarge) }
                // A record of another repository is history until the first check of this one is done.
                CheckRow(deployer, status, repo, settings.updates)
            }
            if (status.versions.isNotEmpty()) {
                HorizontalDivider()
                Versions(deployer, status)
            }
        }
    }
}

/** Which repository the website comes from, and what happens with its new releases. */
@Composable
internal fun SourceCard(
    deployer: Deployer,
    settings: SiteSettings,
    change: ((SiteSettings) -> SiteSettings) -> Unit,
    install: (Repo) -> Unit,
) {
    var editing by rememberSaveable { mutableStateOf(false) }
    val repo = settings.repo
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Website", style = MaterialTheme.typography.titleLarge)
            if (repo == null || editing) {
                RepoField(
                    initial = repo?.toString() ?: settings.typedRepo,
                    // Kept for a new website, so going back, for example to add its route, doesn't lose it.
                    onType = { text -> if (repo == null) change { it.copy(typedRepo = text) } },
                    onCancel = { editing = false }.takeIf { repo != null },
                ) { chosen ->
                    editing = false
                    install(chosen)
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("$repo", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    TextButton(onClick = { editing = true }) { Text("Change") }
                }
                HorizontalDivider()
                Text("New releases", style = MaterialTheme.typography.titleMedium)
                Modes(settings.updates) { mode ->
                    change { it.copy(updates = mode) }
                    if (mode != UpdateMode.OFF) deployer.check(repo, install = mode == UpdateMode.AUTOMATIC)
                }
                if (settings.updates != UpdateMode.OFF) Muted("Checks every 15 minutes while the server runs.")
            }
        }
    }
}

@Composable
private fun RepoField(initial: String, onType: (String) -> Unit, onCancel: (() -> Unit)?, onSave: (Repo) -> Unit) {
    val focus = LocalFocusManager.current
    var text by rememberSaveable { mutableStateOf(initial) }
    val repo = Repo.parse(text)

    // The keyboard would otherwise cover the button that belongs to the field.
    val buttons = remember { BringIntoViewRequester() }
    var focused by remember { mutableStateOf(false) }
    val keyboardHeight = WindowInsets.ime.getBottom(LocalDensity.current)
    LaunchedEffect(focused, keyboardHeight) {
        if (focused && keyboardHeight > 0) buttons.bringIntoView()
    }

    fun save() {
        if (repo == null) return
        focus.clearFocus()
        onSave(repo)
    }
    Muted("A public GitHub repository whose releases have a site.zip, or for web apps with a program, an ldh-app.zip.")
    OutlinedTextField(
        value = text,
        onValueChange = {
            text = it
            onType(it)
        },
        label = { Text("Repository") },
        placeholder = { Text("owner/repo") },
        isError = text.isNotBlank() && repo == null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { save() }),
        modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
    )
    Row(Modifier.bringIntoViewRequester(buttons), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(enabled = repo != null, onClick = ::save) { Text("Install") }
        if (onCancel != null) TextButton(onClick = onCancel) { Text("Cancel") }
    }
}

@Composable
private fun CheckRow(deployer: Deployer, status: DeployStatus, repo: Repo, mode: UpdateMode) {
    val record = status.record.takeIf { it.repo == repo.toString() }
    val available = record?.available
    when (val activity = status.activity) {
        Activity.Idle -> {
            record?.problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            when {
                available != null -> Text("$available is ready to install.")
                record?.checkedAt != null -> Muted("Last checked ${ago(record.checkedAt)}.")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (available != null) {
                    Button(onClick = { deployer.check(repo, install = true, retry = true) }) { Text("Install") }
                }
                OutlinedButton(
                    onClick = {
                        val install = mode == UpdateMode.AUTOMATIC
                        deployer.check(repo, install = install, retry = install)
                    },
                ) { Text("Check now") }
            }
        }
        Activity.Checking -> Working("Checking for a new release", null)
        is Activity.Downloading -> Working("Downloading ${activity.tag}", activity.percent)
        is Activity.Unpacking -> Working("Unpacking ${activity.tag}", null)
    }
}

@Composable
internal fun Working(text: String, percent: Int?) {
    Muted(text)
    if (percent == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
    } else {
        LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
internal fun Modes(selected: UpdateMode, modes: List<UpdateMode> = UpdateMode.entries, onSelect: (UpdateMode) -> Unit) {
    Column(Modifier.selectableGroup()) {
        for (mode in modes) {
            Choice(
                when (mode) {
                    UpdateMode.AUTOMATIC -> "Install automatically"
                    UpdateMode.ASK -> "Ask first"
                    UpdateMode.OFF -> "Don't check"
                },
                selected = mode == selected,
            ) { if (mode != selected) onSelect(mode) }
        }
    }
}

/** One radio button of a group. The whole row can be tapped. */
@Composable
internal fun Choice(text: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(text)
    }
}

@Composable
private fun Versions(deployer: Deployer, status: DeployStatus) {
    Text("On this phone", style = MaterialTheme.typography.titleMedium)
    // The repository is only worth its space when there is more than one.
    val mixed = status.versions.map { it.repo }.distinct().size > 1
    for (version in status.versions) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(version.tag, style = MaterialTheme.typography.bodyLarge)
                Muted((if (mixed) "${version.repo}, " else "") + "installed ${ago(version.installedAt)}")
            }
            if (version == status.live) {
                Text("Live", Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.primary)
            } else {
                TextButton(enabled = status.activity == Activity.Idle, onClick = { deployer.switchTo(version) }) {
                    Text("Go live")
                }
            }
        }
    }
}

/** "just now", "5 minutes ago". Moves on while the screen is open. */
@Composable
internal fun ago(time: Long): String {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(time) {
        while (true) {
            now = System.currentTimeMillis()
            delay(30_000)
        }
    }
    if (now - time < DateUtils.MINUTE_IN_MILLIS) return "just now"
    val text = DateUtils.getRelativeTimeSpanString(time, now, DateUtils.MINUTE_IN_MILLIS).toString()
    // "Yesterday" goes in the middle of a sentence. "Nov 15" keeps its capital.
    return if (text.any(Char::isDigit)) text else text.replaceFirstChar(Char::lowercase)
}
