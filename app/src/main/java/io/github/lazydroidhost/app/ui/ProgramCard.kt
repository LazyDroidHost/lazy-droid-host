package io.github.lazydroidhost.app.ui

import androidx.compose.material3.Button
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
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lazydroidhost.app.HostApp
import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.SiteSettings
import io.github.lazydroidhost.app.program.ProgramState
import io.github.lazydroidhost.app.program.Runners
import io.github.lazydroidhost.app.site.HostedSite
import io.github.lazydroidhost.design.Muted
import io.github.lazydroidhost.design.Section
import io.github.lazydroidhost.design.Symbol
import io.github.lazydroidhost.design.SymbolRow
import io.github.lazydroidhost.design.Working
import io.github.lazydroidhost.design.Wrong
import io.github.lazydroidhost.design.bytes
import io.github.lazydroidhost.design.palette
import io.github.lazydroidhost.design.percent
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
    Section("Program", Symbol.PROGRAM) {
        when (val now = state) {
            ProgramState.Off -> Muted("It starts together with the web server.")
            is ProgramState.NeedsRunner -> ChooseRunner(app, settings, all, now.number, installed.keys)
            is ProgramState.NeedsSettings -> Text("It starts once its settings are filled in.")
            ProgramState.Starting -> Working("Starting", null)
            is ProgramState.Running -> {
                SymbolRow(Symbol.GOOD, "Running", "Started ${ago(now.since)}", tint = palette.good)
                Use(app, site)
            }
            is ProgramState.Resting -> {
                Wrong(now.reason)
                Muted("It starts again by itself. What it printed is under Log.")
            }
        }
        if (deploy.live?.signer == null) Muted("This version isn't signed, so nobody can tell if it comes from its makers.")
        deploy.trial?.let { trial ->
            val old = deploy.versions.firstOrNull { it.folder == trial.from }?.tag
            if (!trial.back && old != null) Muted("${deploy.live?.tag} is new. If it fails in its first minute, $old comes back, with its data.")
        }
        if (state !is ProgramState.NeedsRunner && settings.runner != 0) {
            val others = all.sites.filter { it.runner == settings.runner && it.id != settings.id }.map { it.name }
            val version = installed[settings.runner]?.let { ", version $it" }.orEmpty()
            Muted("In Runner ${settings.runner}$version" + if (others.isEmpty()) "." else ", together with ${others.joinToString()}.")
            if (settings.runner in app.runners.outdated()) UpdateRunners(app)
        }
        problem?.let { Wrong(it) }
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

/** For the top of the first screen, but only if there is something to do. */
@Composable
internal fun RunnersCard(app: HostApp) {
    val installed by app.runners.installed.collectAsStateWithLifecycle()
    val problem by app.runners.problem.collectAsStateWithLifecycle()
    if (installed.none { it.value < Runners.NEWEST }) return
    Section("Runners need an update", Symbol.UPDATE) {
        Muted("The small apps in which your web apps run. The update is part of LazyDroidHost, so nothing is downloaded.")
        UpdateRunners(app)
        problem?.let { Wrong(it) }
    }
}

/** All Runners on this phone, with their versions. */
@Composable
internal fun RunnerVersionsCard(app: HostApp, all: HostSettings) {
    val installed by app.runners.installed.collectAsStateWithLifecycle()
    val problem by app.runners.problem.collectAsStateWithLifecycle()
    if (installed.isEmpty()) return
    Section("Runners", Symbol.PROGRAM) {
        Muted("Small apps in which web apps run, away from the rest of the phone. They come with LazyDroidHost.")
        for ((number, version) in installed.toSortedMap()) {
            val names = all.inRunner(number)
            val old = version < Runners.NEWEST
            SymbolRow(
                if (old) Symbol.UPDATE else Symbol.GOOD, "Runner $number, version $version" + if (old) ", needs an update" else "",
                if (names.isEmpty()) "No web app in it" else names.joinToString(), tint = if (old) palette.warn else palette.good,
            )
        }
        if (installed.any { it.value < Runners.NEWEST }) UpdateRunners(app) else Muted("All of them are up to date.")
        problem?.let { Wrong(it) }
    }
}

/** Updates all old Runners, whichever screen it's on. */
@Composable
private fun UpdateRunners(app: HostApp) {
    val installed by app.runners.installed.collectAsStateWithLifecycle()
    val updating by app.runners.updating.collectAsStateWithLifecycle()
    val old = installed.filterValues { it < Runners.NEWEST }.keys.sorted()
    updating?.let { Working("Updating Runner $it", null) }
    Muted("Each web app is offline for a few seconds." + if (old.size > 1 && !app.installer.worksAlone) " Android asks once for each Runner." else "")
    InstallButton(app, if (old.size > 1) "Update all Runners" else "Update Runner ${old.firstOrNull() ?: ""}") { app.runners.updateAll(asked = true) }
}

@Composable
private fun InstallRunner(app: HostApp, text: String, number: Int, choose: () -> Unit) = InstallButton(app, text) {
    choose()
    app.runners.install(number, asked = true)
}

/** Android asks before it installs, and once before that, whether this app may install apps at all. [work] isn't on the main thread. */
@Composable
private fun InstallButton(app: HostApp, text: String, work: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var allowing by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    fun install() {
        busy = true
        scope.launch(Dispatchers.IO) { work() }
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
