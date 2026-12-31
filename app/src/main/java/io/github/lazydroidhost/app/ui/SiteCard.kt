package io.github.lazydroidhost.app.ui

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.lazydroidhost.app.HostApp
import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.SiteSettings
import io.github.lazydroidhost.app.UpdateMode
import io.github.lazydroidhost.app.deploy.Activity
import io.github.lazydroidhost.app.deploy.DeployStatus
import io.github.lazydroidhost.app.deploy.Deployer
import io.github.lazydroidhost.app.deploy.Repo
import io.github.lazydroidhost.design.Choice
import io.github.lazydroidhost.design.Muted
import io.github.lazydroidhost.design.Section
import io.github.lazydroidhost.design.SwitchRow
import io.github.lazydroidhost.design.Symbol
import io.github.lazydroidhost.design.SymbolButton
import io.github.lazydroidhost.design.SymbolRow
import io.github.lazydroidhost.design.Working
import io.github.lazydroidhost.design.Wrong
import io.github.lazydroidhost.design.palette
import kotlinx.coroutines.delay

/** What the website serves: its repository, the last check, and the versions on this phone. */
@Composable
internal fun SiteCard(deployer: Deployer, status: DeployStatus, settings: SiteSettings, asleep: Boolean, install: (Repo, Boolean?) -> Unit, setUp: () -> Unit) {
    val repo = settings.repo
    Section("Website", Symbol.WEBSITE) {
        if (repo == null) {
            Muted("Nothing is installed yet. Visitors see a welcome page.")
            Button(onClick = setUp) { Text("Set up") }
        } else {
            SelectionContainer { Text("$repo") }
            repo.git?.let { Muted("Branch ${it.branch}") }
            Renamed(status, repo, install)
            val checked = status.record.takeIf { it.repo == repo.toString() }?.checkedAt?.let { "Last checked ${ago(it)}" }
            status.live?.let { SymbolRow(Symbol.GOOD, "${it.tag} is live", checked, tint = if (asleep) MaterialTheme.colorScheme.onSurfaceVariant else palette.good) }
            status.live?.warning?.let { Wrong(it) }
            // A record of another repository is history until the first check of this one is done.
            CheckRow(deployer, status, repo, settings.updates)
        }
    }
    if (status.versions.isNotEmpty()) Section("On this phone", Symbol.PHONE) { Versions(deployer, status) }
}

/** GitHub leads from the old name to the new one, but the signature of a web app is only good for one of them. */
@Composable
private fun Renamed(status: DeployStatus, repo: Repo, install: (Repo, Boolean?) -> Unit) {
    val new = status.movedTo(repo) ?: return
    Text("This repository is now called $new.")
    Muted(if (status.live?.isProgram == true) "With the new name, the web app keeps its data and settings." else "With the new name, everything else stays as it is.")
    Button(enabled = status.activity == Activity.Idle, onClick = { install(new, true) }) { Text("Use the new name") }
}

/** Which repository the website comes from, and what happens with its new releases. */
@Composable
internal fun SourceCard(
    app: HostApp,
    all: HostSettings,
    deployer: Deployer,
    status: DeployStatus,
    settings: SiteSettings,
    change: ((SiteSettings) -> SiteSettings) -> Unit,
    allowUnsigned: (Boolean) -> Unit,
    install: (Repo, Boolean?) -> Unit,
) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var asking by remember { mutableStateOf<Repo?>(null) }
    asking?.let { new -> AskForData(settings.name, new, "$new".lowercase() in app.sites.earlier(settings.id), { asking = null }) { keep -> asking = null; editing = false; install(new, keep) } }
    val repo = settings.repo
    Section("Website", Symbol.WEBSITE) {
        if (repo == null || editing) {
            RepoForm(
                app, all, repo, settings.typedRepo,
                // Kept for a new website, so going back, for example to add its route, doesn't lose it.
                onType = { text -> if (repo == null) change { it.copy(typedRepo = text) } },
                onCancel = { editing = false }.takeIf { repo != null },
            ) { chosen ->
                val renamed = repo != null && status.movedTo(repo) == chosen
                if (!renamed && app.sites.asksForData(settings.id, chosen)) asking = chosen
                else {
                    editing = false
                    install(chosen, if (renamed) true else null)
                }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("$repo", style = MaterialTheme.typography.bodyLarge)
                    repo.git?.let { place -> Muted("Branch ${place.branch}" + all.gitServers.firstOrNull { it.id == place.server }?.let { ", with the login ${it.name}" }.orEmpty()) }
                }
                TextButton(onClick = { editing = true }) { Text("Change") }
            }
            Renamed(status, repo, install)
            HorizontalDivider()
            Text(if (repo.git == null) "New releases" else "New versions", style = MaterialTheme.typography.titleMedium)
            Modes(settings.updates) { mode ->
                change { it.copy(updates = mode) }
                if (mode != UpdateMode.OFF) deployer.check(repo, install = mode == UpdateMode.AUTOMATIC)
            }
            if (settings.updates != UpdateMode.OFF) Muted("Checks every 15 minutes while the server runs.")
            // Only web apps with a program are signed.
            val waits = status.record.takeIf { it.repo == "$repo" }?.unsignedTag
            if (settings.allowUnsigned || waits != null || status.live?.isProgram == true) {
                HorizontalDivider()
                Unsigned(settings.allowUnsigned, waits, allowUnsigned)
            }
        }
    }
}

/**
 * Whether a web app from [new] is still the one that is here. Only the user knows, and it decides who gets to see the data. If it was
 * here [before], it can also have its own data back: then the answer is null.
 */
@Composable
private fun AskForData(name: String, new: Repo, before: Boolean, cancel: () -> Unit, answer: (Boolean?) -> Unit) = AlertDialog(
    onDismissRequest = cancel,
    title = { Text("Still the same web app?") },
    text = {
        Text(
            (if (before) "$new was here before, and still has its own data from then.\n\n" else "") + "If $name only has a new name or a new place, keep its data. $new then goes on with all that it has stored and with its settings, also the " +
                "secret ones. It has to be signed with the same key.\n\nAnother web app has to start empty. The data from before then stays on the phone, out of its " +
                "reach, until you remove this website.",
        )
    },
    confirmButton = {
        Column(horizontalAlignment = Alignment.End) {
            if (before) TextButton(onClick = { answer(null) }) { Text("Go on with its own data from before") }
            TextButton(onClick = { answer(true) }) { Text(if (before) "Same web app as now, keep the data of now" else "Same web app, keep its data") }
            TextButton(onClick = { answer(false) }) { Text("Another one, start empty") }
            TextButton(onClick = cancel) { Text("Cancel") }
        }
    },
)

/** Lets a web app come without a signature. [waits] is a release that isn't installed because of that. */
@Composable
private fun Unsigned(allowed: Boolean, waits: String?, change: (Boolean) -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    SwitchRow(
        "Allow unsigned releases",
        if (waits != null && !allowed) "$waits has no signature, so it isn't installed." else "For web apps whose makers don't sign them, such as your own while you try things out.",
        allowed, Symbol.KEY,
    ) { on -> if (on) asking = true else change(false) }
    if (!asking) return
    AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("Allow unsigned releases?") },
        text = {
            Text(
                "A signature proves that a new version comes from the same people as the one before. Without it, anybody who gets into the " +
                    "repository can run their program on this phone, and in your network. Only do this if it's yours, or if you trust it.",
            )
        },
        confirmButton = { TextButton(onClick = { asking = false; change(true) }) { Text("Allow") } },
        dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } },
    )
}

@Composable
private fun CheckRow(deployer: Deployer, status: DeployStatus, repo: Repo, mode: UpdateMode) {
    val record = status.record.takeIf { it.repo == repo.toString() }
    val available = record?.available
    when (val activity = status.activity) {
        Activity.Idle -> {
            record?.problem?.let { Wrong(it) }
            when {
                available != null -> Text("$available is ready to install.")
                status.live == null && record?.checkedAt != null -> Muted("Last checked ${ago(record.checkedAt)}.")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (available != null) {
                    Button(onClick = { deployer.check(repo, install = true, retry = true) }) { Text("Install") }
                }
                SymbolButton("Check now", Symbol.REFRESH) {
                    val install = mode == UpdateMode.AUTOMATIC
                    deployer.check(repo, install = install, retry = install)
                }
            }
        }
        Activity.Checking -> Working("Checking for a new release", null)
        is Activity.Downloading -> Working("Downloading ${activity.tag}", activity.percent)
        is Activity.Unpacking -> Working("Unpacking ${activity.tag}", null)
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

@Composable
private fun Versions(deployer: Deployer, status: DeployStatus) {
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
