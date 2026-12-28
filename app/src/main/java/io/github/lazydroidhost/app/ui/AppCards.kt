package io.github.lazydroidhost.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lazydroidhost.app.BuildConfig
import io.github.lazydroidhost.app.HostApp
import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.UpdateMode
import io.github.lazydroidhost.app.update.ApkInstaller
import io.github.lazydroidhost.app.update.AppUpdateStep
import io.github.lazydroidhost.app.update.GitHubAppReleases
import kotlinx.coroutines.launch

/** On `main`, so it can be corrected without a new app. */
private const val SETUP_GUIDE = "https://github.com/LazyDroidHost/lazy-droid-hosting/blob/main/docs/GETTING-STARTED.md"

@Composable
internal fun SetupGuideButton() {
    val links = LocalUriHandler.current
    // runCatching: a phone without a browser would otherwise crash the app.
    OutlinedButton(onClick = { runCatching { links.openUri(SETUP_GUIDE) } }) { Text("Setup guide") }
}

/** Shown at the top, but only if there is a new version of the app. */
@Composable
internal fun AppUpdateCard(app: HostApp) {
    val status by app.updater.status.collectAsStateWithLifecycle()
    val tag = status.record.available ?: return
    val context = LocalContext.current
    val links = LocalUriHandler.current
    var allowing by rememberSaveable { mutableStateOf(false) }
    // Android's setting opens on top of the app. Go on where the user left off.
    LifecycleResumeEffect(Unit) {
        if (allowing && app.installer.allowed) app.updater.install()
        allowing = false
        onPauseOrDispose { }
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("New version of the app", style = MaterialTheme.typography.titleLarge)
            when (val step = status.step) {
                is AppUpdateStep.Downloading -> Working("Downloading $tag", step.percent)
                is AppUpdateStep.Installing -> Working("Installing $tag. The app closes when it's done.", null)
                AppUpdateStep.Idle, AppUpdateStep.Checking -> {
                    Text("$tag is ready to install. You have v${BuildConfig.VERSION_NAME}.")
                    Muted(DURING_UPDATE)
                    if (!app.installer.allowed) {
                        Muted("Android first asks you to allow this app to install apps. It only installs its own updates and its Runners.")
                    }
                    status.record.problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Button(
                            enabled = step == AppUpdateStep.Idle,
                            onClick = {
                                if (app.installer.allowed) app.updater.install()
                                else allowing = runCatching { context.startActivity(app.installer.settings()) }.isSuccess
                            },
                        ) { Text("Update") }
                        TextButton(onClick = { runCatching { links.openUri(GitHubAppReleases.page(tag)) } }) { Text("What's new") }
                    }
                }
            }
        }
    }
}

private const val DURING_UPDATE = "The websites are offline for a few seconds, and temporary addresses change."

/** Which version this is, and how the next one gets here. [showUpdate] brings [AppUpdateCard] into view. */
@Composable
internal fun AboutCard(app: HostApp, settings: HostSettings, showUpdate: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val status by app.updater.status.collectAsStateWithLifecycle()
    var allowed by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) {
        allowed = app.installer.allowed
        onPauseOrDispose { }
    }
    val mode = settings.appUpdates
    // A backup may come from a phone that can do more.
    val shown = if (mode == UpdateMode.AUTOMATIC && !ApkInstaller.POSSIBLE_ALONE) UpdateMode.ASK else mode

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("This app", style = MaterialTheme.typography.titleLarge)
            Text("Version ${BuildConfig.VERSION_NAME}")
            if (BuildConfig.DEBUG) {
                Muted("A debug build doesn't look for new versions.")
            } else {
                HorizontalDivider()
                Text("New versions", style = MaterialTheme.typography.titleMedium)
                Modes(shown, if (ApkInstaller.POSSIBLE_ALONE) UpdateMode.entries else listOf(UpdateMode.ASK, UpdateMode.OFF)) { chosen ->
                    app.settings.update { it.copy(appUpdates = chosen) }
                    app.checkForAppUpdate(alone = true)
                }
                if (shown == UpdateMode.AUTOMATIC) {
                    Muted(DURING_UPDATE)
                    if (!allowed) {
                        Text("Android has to allow this app to install apps. Until then, it asks first.", color = MaterialTheme.colorScheme.error)
                        Button(onClick = { runCatching { context.startActivity(app.installer.settings()) } }) { Text("Allow") }
                    }
                }
                when (status.step) {
                    AppUpdateStep.Checking -> Working("Checking for a new version", null)
                    AppUpdateStep.Idle -> {
                        val record = status.record
                        // With a new version, the card at the top says what's wrong.
                        if (record.available == null) {
                            record.problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                                ?: record.checkedAt?.let { Muted("This is the newest version. Last checked ${ago(it)}.") }
                        } else {
                            Muted("${record.available} is ready to install, see the top of Websites.")
                        }
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    app.updater.check(install = false).join()
                                    // Only after a tap. The regular checks must not change the screen under somebody's finger.
                                    if (app.updater.status.value.record.available != null) showUpdate()
                                }
                            },
                        ) { Text("Check now") }
                    }
                    else -> Unit
                }
            }
            HorizontalDivider()
            SetupGuideButton()
        }
    }
}
