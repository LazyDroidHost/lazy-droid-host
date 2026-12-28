package io.github.lazydroidhost.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lazydroidhost.app.HostApp
import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.SiteSettings
import io.github.lazydroidhost.app.program.ProgramState
import io.github.lazydroidhost.app.program.Runners
import io.github.lazydroidhost.app.site.HostedSite
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** How the program of a web app is doing, and in which Runner. */
@Composable
internal fun ProgramCard(app: HostApp, site: HostedSite, settings: SiteSettings, all: HostSettings) {
    val state by site.program.state.collectAsStateWithLifecycle()
    val deploy by site.deployer.status.collectAsStateWithLifecycle()
    val installed by app.runners.installed.collectAsStateWithLifecycle()
    val problem by app.runners.problem.collectAsStateWithLifecycle()
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Program", style = MaterialTheme.typography.titleLarge)
            when (val now = state) {
                ProgramState.Off -> Muted("It starts together with the web server.")
                is ProgramState.NeedsRunner -> ChooseRunner(app, settings, all, now.number, installed.keys)
                is ProgramState.NeedsSettings -> Text("It starts once its settings are filled in.")
                ProgramState.Starting -> Working("Starting", null)
                is ProgramState.Running -> {
                    Text("Running, started ${ago(now.since)}.")
                    Use(app, site)
                }
                is ProgramState.Resting -> {
                    Text(now.reason, color = MaterialTheme.colorScheme.error)
                    Muted("It starts again by itself. What it printed is under Log.")
                }
            }
            deploy.trial?.let { trial ->
                val old = deploy.versions.firstOrNull { it.folder == trial.from }?.tag
                if (!trial.back && old != null) Muted("${deploy.live?.tag} is new. If it fails in its first minute, $old comes back, with its data.")
            }
            if (state !is ProgramState.NeedsRunner && settings.runner != 0) {
                val others = all.sites.filter { it.runner == settings.runner && it.id != settings.id }.map { it.name }
                Muted("In Runner ${settings.runner}" + if (others.isEmpty()) "." else ", together with ${others.joinToString()}.")
                if (settings.runner in app.runners.outdated()) InstallRunner(app, "Update Runner ${settings.runner}", settings.runner) {}
            }
            problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}

@Composable
private fun Use(app: HostApp, site: HostedSite) {
    val use by produceState<String?>(null) {
        while (isActive) {
            value = withContext(Dispatchers.IO) {
                val part = app.usage().parts.firstOrNull { it.site == site.id }
                val data = site.programDisk()?.first
                listOfNotNull(
                    part?.cpuPercent?.let { "Processor ${percent(it)}" }, part?.memoryBytes?.let { "memory ${bytes(it)}" }, data?.let { "its data ${bytes(it)}" },
                ).joinToString()
            }
            delay(5_000)
        }
    }
    use?.let { Muted(it) }
}

/** Until a web app has a Runner. It keeps the one that is chosen here, because its data is in there. */
@Composable
private fun ChooseRunner(app: HostApp, settings: SiteSettings, all: HostSettings, number: Int?, installed: Set<Int>) {
    if (number != null) {
        Text("This web app needs Runner $number.")
        Muted(
            "A Runner is a small app that keeps web apps away from the rest of the phone, and from each other. " +
                "It's part of LazyDroidHost, so nothing is downloaded.",
        )
        InstallRunner(app, "Install Runner $number", number) { app.sites.chooseRunner(settings.id, number) }
    } else {
        Text("All ${Runners.ALL.last} Runners are taken.")
    }
    val shared = installed.filter { all.inRunner(it).isNotEmpty() }
    if (settings.runner != 0 || shared.isEmpty()) return
    HorizontalDivider()
    Text("Or share one", style = MaterialTheme.typography.titleMedium)
    Muted("Web apps in the same Runner can read and change each other's data. Only do that with web apps you trust. You can't change it later.")
    for (one in shared) {
        OutlinedButton(onClick = { app.sites.chooseRunner(settings.id, one) }) { Text("Runner $one, with ${all.inRunner(one).joinToString()}") }
    }
}

/** Android asks before it installs, and once before that, whether this app may install apps at all. */
@Composable
private fun InstallRunner(app: HostApp, text: String, number: Int, choose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var allowing by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    fun install() {
        choose()
        busy = true
        scope.launch(Dispatchers.IO) { app.runners.install(number, asked = true) }
    }
    // Android's setting opens on top of the app. Go on where the user left off.
    LifecycleResumeEffect(Unit) {
        if (allowing && app.installer.allowed) install()
        allowing = false
        onPauseOrDispose { }
    }
    // Android's question comes up in a moment. Whoever says no gets the button back.
    LaunchedEffect(busy) {
        delay(3_000)
        busy = false
    }
    if (!app.installer.allowed) Muted("Android first asks you to allow this app to install apps. It only installs its Runners and its own updates.")
    Button(
        enabled = !busy,
        onClick = { if (app.installer.allowed) install() else allowing = runCatching { context.startActivity(app.installer.settings()) }.isSuccess },
    ) { Text(text) }
}
