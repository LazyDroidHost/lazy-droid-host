package io.github.lazydroidhost.app

import android.app.Application
import android.os.Build
import android.util.Log
import io.github.lazydroidhost.app.deploy.BothSources
import io.github.lazydroidhost.app.deploy.GitHubReleases
import io.github.lazydroidhost.app.git.BundledGit
import io.github.lazydroidhost.app.git.GitSecrets
import io.github.lazydroidhost.app.git.GitServers
import io.github.lazydroidhost.app.git.GitSource
import io.github.lazydroidhost.app.logs.Logs
import io.github.lazydroidhost.app.logs.endings
import io.github.lazydroidhost.app.program.ProgramValues
import io.github.lazydroidhost.app.program.Runners
import io.github.lazydroidhost.app.service.HostService
import io.github.lazydroidhost.app.service.HostState
import io.github.lazydroidhost.app.service.Watchdog
import io.github.lazydroidhost.app.service.isUp
import io.github.lazydroidhost.app.site.HostedSites
import io.github.lazydroidhost.app.stats.PhoneMeters
import io.github.lazydroidhost.app.stats.Statistics
import io.github.lazydroidhost.app.stats.UsageJson
import io.github.lazydroidhost.app.stats.VisitorIds
import io.github.lazydroidhost.app.tls.Certificates
import io.github.lazydroidhost.app.tunnel.CloudflaredTunnel
import io.github.lazydroidhost.app.tunnel.TunnelState
import io.github.lazydroidhost.app.tunnel.TunnelTarget
import io.github.lazydroidhost.app.update.ApkInstaller
import io.github.lazydroidhost.app.update.AppUpdater
import io.github.lazydroidhost.app.update.GitHubAppReleases
import io.github.lazydroidhost.design.LookStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** Holds the app-wide singletons. */
class HostApp : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var settings: SettingsStore
        private set

    /** Dark or light, only for the screens of this phone. */
    val look by lazy { LookStore(this) }
    lateinit var logs: Logs
        private set
    lateinit var problems: ProblemLog
        private set
    lateinit var sites: HostedSites
        private set

    /** For the user's own domain. One tunnel for all websites; Cloudflare's routes tell them apart by port. */
    lateinit var domainTunnel: CloudflaredTunnel
        private set

    /** For new versions of this app itself. */
    lateinit var updater: AppUpdater
        private set
    val installer = ApkInstaller(this)

    /** The apps in which web apps run. */
    lateinit var runners: Runners
        private set

    /** For HTTPS on the local network. */
    val certificates by lazy { Certificates(this) }

    /** Where websites can come from, next to GitHub's releases. */
    lateinit var gitServers: GitServers
        private set

    lateinit var meters: PhoneMeters
        private set
    lateinit var statistics: Statistics
        private set

    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore(this)
        logs = Logs(File(filesDir, "logs"), { settings.values.value }, scope)
        logs.started(BuildConfig.VERSION_NAME, settings.bootCount()) { since -> endings(this, since) }
        logCrashes()
        settings.onChange = { before, after ->
            logs.changed(before, after)
            if (after.appLogDays < before.appLogDays || after.siteLogDays < before.siteLogDays) scope.launch(Dispatchers.IO) { logs.tidy() }
        }
        problems = ProblemLog(File(filesDir, "problems.json"), onChange = logs::problem)
        meters = PhoneMeters(
            this,
            programs = {
                val all = settings.values.value
                sites.all.value.mapNotNull { site -> all.site(site.id)?.let { site.programUse(it.port) } }
            },
            runners = { runnerDisk().values.sum() },
        )
        runners = Runners(this, installer, scope)
        statistics = Statistics(
            dir = File(filesDir, "stats"),
            meters = meters,
            visitorIds = { VisitorIds(settings.visitorSalt) },
            enabled = { settings.values.value.statistics },
            sites = { settings.values.value.sites.map { Statistics.Site(it.id, it.name, it.port) } },
        )
        val github = GitHubReleases(userAgent = "LazyDroidHost/${BuildConfig.VERSION_NAME}")
        val git = BundledGit(File(applicationInfo.nativeLibraryDir, "libldhgit.so"), File(cacheDir, "git"))
        val gitSecrets = GitSecrets(EncryptedStorage(this, "git"))
        gitServers = GitServers(settings::update, gitSecrets, git, phone = "LazyDroidHost on ${Build.MODEL}")
        sites = HostedSites(
            context = this,
            settings = settings,
            problems = problems,
            source = BothSources(github, GitSource(git, { id -> settings.values.value.gitServers.firstOrNull { it.id == id } }, gitSecrets::get)),
            runners = runners,
            values = ProgramValues(EncryptedStorage(this, "web-apps")),
            scope = scope,
            tell = { id, text -> logs.tellSite(id, text) },
            said = logs::printed,
            follow = { tunnel, id -> logs.follow(tunnel, id) },
            onRemoved = {
                statistics.forget(it)
                logs.forget(it)
            },
        )
        domainTunnel = CloudflaredTunnel(this)
        updater = AppUpdater(
            current = BuildConfig.VERSION_NAME,
            releases = GitHubAppReleases(github),
            recordFile = File(filesDir, "app-update.json"),
            cacheDir = File(cacheDir, "app-update"),
            scope = scope,
            install = { apk, asked ->
                Watchdog.lookSoon(this)
                // Android ends the app without asking.
                statistics.save()
                logs.flush()
                installer.install(apk, asked)
            },
            tell = { text, error -> logs.tell("update", text, error) },
        )
        scope.launch {
            combine(HostService.state.filter { it != HostState.Starting }, settings.values, ::domainTarget)
                .distinctUntilChanged()
                .collect(domainTunnel::connect)
        }
        scope.launch {
            settings.values.map { it.admin.open }.distinctUntilChanged().drop(1).collectLatest { open -> if (open) openAdmin() }
        }
        scope.launch { problems.reportTunnel(domainTunnel, site = null) }
        scope.launch { logs.follow(domainTunnel, site = null) }
        scope.launch {
            settings.values.map { it.ownDomain && it.tunnelToken != null }.distinctUntilChanged()
                .collect { wanted -> if (!wanted) problems.report(ProblemSource.TUNNEL, null) }
        }
    }

    /** Opens the admin page for a user who just switched it on. The websites stay asleep. */
    private suspend fun openAdmin() {
        // While the server runs, it does this by itself. But it may be about to end, because the page was just switched off.
        withTimeoutOrNull(5_000) { HostService.state.first { it == HostState.Stopped } } ?: return
        settings.switched(on = false)
        // Android always allows it while the app is on the screen, and nobody can switch this on from anywhere else.
        runCatching { HostService.resume(this, "because somebody switched it on") }.onFailure { Log.w("HostApp", "Android doesn't let the admin page open", it) }
    }

    /** Android then ends the app as usual, and says so too. But only this knows where it happened. */
    private fun logCrashes() {
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching { logs.crashed(e) }
            next?.uncaughtException(thread, e)
        }
    }

    /** What the app needs right now. Not on the main thread: it reads files. */
    fun usage(): UsageJson = meters.json(
        statistics.usage(),
        siteDisk = sites.all.value.associate { site -> site.id to meters.versions(site.store).values.sum() },
        runnerDisk = runnerDisk(),
        withAdmin = settings.values.value.admin.open,
    )

    /** What the running web apps have in their Runners, by website. */
    private fun runnerDisk(): Map<String, Long> =
        sites.all.value.mapNotNull { site -> site.programDisk()?.let { (data, files) -> site.id to data + files } }.toMap()

    /** Looks for a new version of this app, if it's time to. With [alone], also installs it, if the user wants that. */
    fun checkForAppUpdate(alone: Boolean) {
        val mode = settings.values.value.appUpdates
        // Debug builds are a different app to Android, so no release can update them.
        if (BuildConfig.DEBUG || mode == UpdateMode.OFF) return
        val install = alone && mode == UpdateMode.AUTOMATIC && installer.worksAlone
        if (updater.due(install)) updater.check(install)
    }
}

/**
 * Doesn't depend on the websites or their ports, so a change there never interrupts the others. While they are asleep, it stays
 * for the admin page.
 */
internal fun domainTarget(state: HostState, settings: HostSettings): TunnelTarget? =
    if (state.isUp && settings.ownDomain) settings.tunnelToken?.let(TunnelTarget::OwnDomain) else null

internal suspend fun Logs.follow(tunnel: CloudflaredTunnel, site: String?) {
    var connected: TunnelState.Connected? = null
    tunnel.state.collect { connected = tunnel(site, connected, it) }
}

/** Right after the app starts, "off" doesn't mean that an old problem is solved. */
internal suspend fun ProblemLog.reportTunnel(tunnel: CloudflaredTunnel, site: String?) =
    tunnel.state.dropWhile { it == TunnelState.Off }.collect {
        when (it) {
            TunnelState.Connecting, TunnelState.NotBundled -> Unit // Neither well nor a new problem.
            TunnelState.Off, is TunnelState.Connected -> report(ProblemSource.TUNNEL, null, site = site)
            TunnelState.WaitingForNetwork -> report(ProblemSource.TUNNEL, "This phone had no network.", site = site)
            is TunnelState.Reconnecting ->
                report(ProblemSource.TUNNEL, it.reason ?: "Lost the connection to Cloudflare.", vague = it.reason == null, site = site)
        }
    }
