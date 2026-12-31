package io.github.lazydroidhost.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.lazydroidhost.app.HostApp
import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.R
import io.github.lazydroidhost.app.UpdateMode
import io.github.lazydroidhost.app.admin.AdminApi
import io.github.lazydroidhost.app.admin.AdminServer
import io.github.lazydroidhost.app.admin.AppAdminHost
import io.github.lazydroidhost.app.program.ProgramState
import io.github.lazydroidhost.app.site.SiteStore
import io.github.lazydroidhost.app.tls.Certificate
import io.github.lazydroidhost.app.tunnel.NetworkWatcher
import io.github.lazydroidhost.app.ui.MainActivity
import io.github.lazydroidhost.app.update.AppUpdateStep
import io.github.lazydroidhost.app.web.HttpServer
import io.github.lazydroidhost.app.web.ProxyServer
import io.github.lazydroidhost.app.web.SiteFiles
import io.github.lazydroidhost.app.web.WebServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import java.io.File

sealed interface HostState {
    data object Stopped : HostState
    data object Starting : HostState
    /** Only the admin page is there, and the tunnel to it. The websites are off until somebody wakes them up. */
    data class Asleep(val admin: ServerState?) : HostState
    /** [servers] has one entry for each website, by its ID. */
    data class Running(val servers: Map<String, ServerState>, val admin: ServerState? = null) : HostState
}

/** Whether the service does its work, with or without the websites. */
internal val HostState.isUp get() = this is HostState.Running || this is HostState.Asleep

internal val HostState.adminServer: ServerState? get() = when (this) {
    is HostState.Running -> admin
    is HostState.Asleep -> admin
    HostState.Stopped, HostState.Starting -> null
}

sealed interface ServerState {
    /** With [program], the program of a web app answers, not the files of a website. */
    data class Running(val port: Int, val localNetwork: Boolean, val program: Boolean = false, val https: Https? = null) : ServerState {
        /** Where the [local] address of this phone can be opened on the network. Null if it can't. */
        fun url(local: String): String? = when {
            !localNetwork -> null
            https == null -> "http://$local:$port"
            https.problem == null -> "https://$local:${https.port}"
            else -> null
        }
    }
    data class Failed(val message: String) : ServerState
}

/**
 * HTTPS for the local network, which then has no other way in. With a [problem], the network can't connect. It never goes back to
 * a connection without encryption by itself.
 */
data class Https(val port: Int, val problem: String? = null)

/** What needs a look, also if the server runs for everybody else. */
val ServerState.problem: String? get() = when (this) {
    is ServerState.Failed -> message
    is ServerState.Running -> https?.problem
}

/**
 * Keeps the web servers alive, one for each website, and one for the admin page. If that is on, a stop only puts the
 * websites to sleep: otherwise nobody could wake them up from elsewhere. A foreground service with a permanent notification, which holds wake
 * and Wi-Fi locks so the phone keeps answering with its screen off.
 */
class HostService : Service() {
    private val app get() = application as HostApp

    /** The open ones, by website, and the admin page as [HostSettings.ADMIN]. Only used on [work]. */
    private val servers = mutableMapOf<String, OpenServer>()
    private var jobs: Job? = null
    private var destroyed = false

    /** Whether the websites are on. Only changes on [work]. */
    private val awake = MutableStateFlow(false)

    /** Whether this service was asked to run, and not to stop since. Only used on the main thread. */
    private var shouldRun = false
    private var lastStart = 0
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStart = startId
        if (intent?.action == ACTION_STOP) {
            app.settings.switched(on = false)
            if (!app.settings.values.value.admin.open) {
                end()
                return START_NOT_STICKY
            }
        }
        if (intent?.action == ACTION_SHOW) {
            // A swipe can arrive just after a stop, and must not start anything.
            if (shouldRun) goForeground() else stopSelf(startId)
            return if (shouldRun) START_STICKY else START_NOT_STICKY
        }
        shouldRun = true
        // After Android has ended the app, it starts the service again without an intent.
        val wake = when (intent?.action) {
            ACTION_STOP -> false
            ACTION_RESUME -> app.settings.awake
            else -> intent != null || app.settings.awake
        }
        app.settings.switched(on = wake)
        goForeground()
        Watchdog.watch(this)
        AppNotice.STOPPED.cancel(this)
        // Opening and closing ports can block, which the main thread must not do.
        val why = if (intent == null) "by Android, after the app had ended" else intent.getStringExtra(EXTRA_WHY) ?: "by hand"
        work.launch { run(wake, why) }
        return START_STICKY
    }

    /** Ends the service, unless something asked for a start since. */
    private fun end() {
        shouldRun = false
        Watchdog.rest(this)
        stopSelf(lastStart)
    }

    /** Somebody switched the admin page off while the websites were asleep. Then there is nothing left to do. */
    private fun endIfIdle() {
        if (shouldRun && !app.settings.awake && !app.settings.values.value.admin.open) end()
    }

    /** What a server should be like. [certificate] is null if there is none, or if it can't be read. */
    private data class Wanted(val port: Int, val localNetwork: Boolean, val program: Boolean, val httpsPort: Int?, val certificate: Certificate?)

    private class OpenServer(val server: HttpServer, val wanted: Wanted, val state: ServerState.Running)

    /** Wakes the websites up, or puts them to sleep. The first time, also starts everything else. */
    private fun run(wake: Boolean, why: String) {
        if (destroyed || (jobs != null && awake.value == wake)) return
        if (jobs != null) {
            if (wake) app.logs.serverStarted(why) else app.logs.fellAsleep(why)
            awake.value = wake
            openAndClose()
            app.statistics.serving = wake
            if (!wake) app.statistics.save()
            return
        }
        _state.value = HostState.Starting
        if (wake) app.logs.serverStarted(why) else app.logs.adminOpened(why)
        runCatching { unpackWelcomePage() }.onFailure { Log.e(TAG, "Could not unpack the welcome page", it) }
        holdLocks()
        awake.value = wake
        openAndClose()
        app.statistics.serving = wake
        jobs = background.launch {
            launch { followSettings() }
            launch { retryFailed() }
            launch { notifyAvailable() }
            launch { notifyAppUpdate() }
            launch { notifyRunners() }
            launch { measure() }
            launch { followNetwork() }
            // Whoever wakes the websites up wants the newest ones, so that starts the wait over.
            awake.collectLatest { checkForReleases(websites = it) }
        }
    }

    /**
     * Brings the web servers in line with the settings. Leaves alone what hasn't changed, so work on one
     * website never interrupts another.
     */
    private fun openAndClose() {
        if (destroyed) return
        val settings = app.settings.values.value
        val wanted = settings.wantedServers()
        // First all that closes: another website may be waiting for the port.
        servers.entries.removeAll { (id, open) -> (wanted[id] != open.wanted).also { if (it) open.server.stop() } }
        val states = wanted.mapValues { (id, one) -> servers[id]?.let { reopenHttps(id, it) } ?: open(id, one) }
        val admin = states[HostSettings.ADMIN]
        _state.value = if (awake.value) HostState.Running(states - HostSettings.ADMIN, admin) else HostState.Asleep(admin)
        if (wanted.isEmpty() && !awake.value) ContextCompat.getMainExecutor(this).execute { endIfIdle() }
    }

    private fun HostSettings.wantedServers(): Map<String, Wanted> {
        // Only the local network needs HTTPS.
        fun wanted(port: Int, localNetwork: Boolean, https: Boolean, httpsPort: Int, certificate: String?, program: Boolean = false) =
            if (localNetwork && https) Wanted(port, true, program, httpsPort, app.certificates[certificate]?.takeIf { it.material != null })
            else Wanted(port, localNetwork, program, null, null)

        val all = if (!awake.value) emptyMap() else sites.associate {
            it.id to wanted(it.port, it.localNetwork, it.https, it.httpsPort, it.certificate, app.sites[it.id]?.deployer?.status?.value?.live?.isProgram == true)
        }
        return if (admin.open) all + (HostSettings.ADMIN to admin.run { wanted(port, localNetwork, https, httpsPort, certificate) }) else all
    }

    /** Null while the website is being removed. */
    private fun server(id: String, program: Boolean): HttpServer? {
        if (id == HostSettings.ADMIN) {
            return AdminServer(
                AdminApi(AppAdminHost(app)),
                keyHash = { app.settings.values.value.admin.keyHash },
                readKeyHash = { app.settings.values.value.admin.readKeyHash },
                page = { name -> runCatching { assets.open("admin/$name").use { it.readBytes() } }.getOrNull() },
                context = app.statistics.adminMeter(),
                onWrongKey = app.logs::wrongKey,
            )
        }
        val site = app.sites[id] ?: return null
        val watch = app.logs.watch(id, app.statistics.watch(id))
        if (program) return ProxyServer(watch) { (site.program.state.value as? ProgramState.Running)?.port }
        return WebServer(watch) { SiteFiles(site.store.currentRoot(), app.settings.values.value.site(id)?.singlePageApp == true) }
    }

    private fun open(id: String, wanted: Wanted): ServerState {
        val server = server(id, wanted.program) ?: return ServerState.Failed("This website is being removed.")
        return try {
            // With HTTPS, everything without encryption stays on this phone.
            server.start(wanted.port, if (wanted.localNetwork && wanted.httpsPort == null) "0.0.0.0" else "127.0.0.1", inner = wanted.httpsPort != null)
            keep(id, server, wanted)
        } catch (e: Exception) {
            Log.e(TAG, "Could not open port ${wanted.port}", e)
            ServerState.Failed("Port ${wanted.port} can't be opened. Another app may be using it.")
        }
    }

    /** HTTPS can fail for itself: this phone and the tunnels still get their answers. */
    private fun keep(id: String, server: HttpServer, wanted: Wanted): ServerState.Running {
        val https = wanted.httpsPort?.let { port -> Https(port, if (server.servesHttps) null else openHttps(server, port, wanted.certificate)) }
        return ServerState.Running(wanted.port, wanted.localNetwork, wanted.program, https).also { servers[id] = OpenServer(server, wanted, it) }
    }

    /** Tries again if HTTPS has failed before. */
    private fun reopenHttps(id: String, open: OpenServer): ServerState =
        if (open.state.https?.problem == null) open.state else keep(id, open.server, open.wanted)

    /** Returns what went wrong, or null. */
    private fun openHttps(server: HttpServer, port: Int, certificate: Certificate?): String? {
        val material = certificate?.material ?: return "The local network can't connect: HTTPS has no certificate. Choose one."
        return try {
            server.startHttps(port, material)
            null
        } catch (e: Exception) {
            Log.e(TAG, "Could not open port $port for HTTPS", e)
            "The local network can't connect: port $port for HTTPS can't be opened. Another app may be using it."
        }
    }

    private suspend fun followSettings() {
        // A new release can turn a website into a web app with a program.
        val live = app.sites.all.flatMapLatest { sites -> combine(sites.map { it.deployer.status }) { all -> all.map { it.live?.isProgram } }.onStart { emit(emptyList()) } }
        combine(app.settings.values, live.distinctUntilChanged(), app.certificates.all) { settings, _, _ -> settings.wantedServers() }.distinctUntilChanged()
            .collect { work.launch { openAndClose() } }
    }

    /** Another app can hold a port for a moment, for example while the phone starts. */
    private suspend fun retryFailed() {
        while (true) {
            delay(RETRY_EVERY_MS)
            val state = _state.value
            val websites = (state as? HostState.Running)?.servers?.values.orEmpty()
            if ((websites + state.adminServer).any { it?.problem != null }) work.launch { openAndClose() }
        }
    }

    /** For the log. Each tunnel looks after itself. */
    private suspend fun followNetwork() {
        val watcher = NetworkWatcher(this)
        watcher.start()
        try {
            var before: String? = null
            watcher.network.collect { network ->
                val now = if (network == null) NO_NETWORK else watcher.nameOf(network)
                if (now != before) app.logs.tell("network", if (network == null) "The phone has no network." else "The phone is online, through $now.", error = network == null)
                before = now
            }
        } finally {
            watcher.stop()
        }
    }

    /** Adds up what the app needs, and keeps the numbers of the websites. */
    private suspend fun measure() {
        var minutes = 0
        while (true) {
            runCatching { app.statistics.usage() }.onFailure { Log.w(TAG, "Could not measure the app", it) }
            // Not more often, because flash storage wears out.
            if (++minutes % SAVE_EVERY_MINUTES == 0) app.statistics.save()
            // Only adds to the end of a file, so it may be more often.
            if (awake.value) app.logs.alive()
            app.logs.flush()
            if (minutes % TIDY_EVERY_MINUTES == 0) app.logs.tidy()
            delay(MEASURE_EVERY_MS)
        }
    }

    /** The web server reads plain files, so the page that ships in the APK is copied out first. */
    private fun unpackWelcomePage() {
        val target = File(filesDir, SiteStore.WELCOME).apply { mkdirs() }
        assets.list(WELCOME)?.forEach { name ->
            assets.open("$WELCOME/$name").use { input ->
                File(target, name).outputStream().use { input.copyTo(it) }
            }
        }
    }

    /** Runs as long as the server does. The wake lock keeps the waits from stretching. While the [websites] are asleep, only looks for the app. */
    private suspend fun checkForReleases(websites: Boolean) {
        while (true) {
            // They come with this app, so its update isn't over before theirs. Again and again, because the permission may come later.
            app.runners.updateAlone()
            if (websites) for (settings in app.settings.values.value.sites) {
                if (settings.repo == null || settings.updates == UpdateMode.OFF) continue
                app.sites[settings.id]?.deployer?.check(settings.repo, install = settings.updates == UpdateMode.AUTOMATIC)?.join()
            }
            // Last, because an update ends the app.
            app.checkForAppUpdate(alone = true)
            delay(CHECK_EVERY_MS)
        }
    }

    /** With "Ask first", somebody has to be asked. Goes away again once the release is installed. */
    private suspend fun notifyAvailable(): Unit = app.sites.all.collectLatest { sites ->
        coroutineScope {
            for (site in sites) launch {
                try {
                    site.deployer.status.map { it.record.available }.distinctUntilChanged().collect { showAvailable(site.id, it) }
                } finally {
                    if (app.sites[site.id] == null) showAvailable(site.id, null)
                }
            }
        }
    }

    /** Also when it should have installed by itself, but Android wants to ask first. */
    private suspend fun notifyAppUpdate(): Unit = app.updater.status
        .map { status -> status.record.available.takeIf { status.step == AppUpdateStep.Idle } }.distinctUntilChanged()
        .collect {
            if (it == null) AppNotice.AVAILABLE.cancel(this)
            else AppNotice.AVAILABLE.show(this, "New version of LazyDroidHost", "$it is ready to install.")
        }

    /** Before Android 12, each Runner needs a tap. Otherwise nobody would know. */
    private suspend fun notifyRunners(): Unit = combine(app.runners.installed, app.runners.updating) { _, updating ->
        if (updating != null) emptyList() else app.runners.outdated()
    }.distinctUntilChanged().collectLatest { outdated ->
        if (outdated.isEmpty()) return@collectLatest AppNotice.RUNNERS.cancel(this)
        // Where it works alone, that is about to happen.
        delay(RUNNERS_ALONE_MS)
        AppNotice.RUNNERS.show(this, "Runners need an update", "Tap here, and then on Update.")
    }

    private fun showAvailable(id: String, tag: String?) {
        val manager = getSystemService(NotificationManager::class.java)
        if (tag == null) return manager.cancel(id, NOTIFICATION_UPDATE)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_UPDATES, getString(R.string.notification_channel_updates), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_UPDATES)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(this, R.color.brand_violet))
            .setContentTitle("New version of ${app.settings.values.value.site(id)?.name ?: "your website"}")
            .setContentText("$tag is ready to install.")
            .setContentIntent(openApp())
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        manager.notify(id, NOTIFICATION_UPDATE, notification)
    }

    private fun openApp() =
        PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    override fun onDestroy() {
        val byUser = !shouldRun
        work.launch {
            destroyed = true
            jobs?.cancel()
            servers.values.forEach { it.server.stop() }
            servers.clear()
            app.statistics.serving = false
            app.statistics.save()
            releaseLocks()
            app.logs.serverStopped(byUser, wasAwake = awake.value)
            _state.value = HostState.Stopped
        }
        super.onDestroy()
    }

    private fun goForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, HostService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        // Since Android 14, people can swipe it away, and an app can't prevent that. So it comes back.
        val show = PendingIntent.getService(
            this, 2, Intent(this, HostService::class.java).setAction(ACTION_SHOW), PendingIntent.FLAG_IMMUTABLE,
        )
        val wake = PendingIntent.getService(this, 3, Intent(this, HostService::class.java), PendingIntent.FLAG_IMMUTABLE)
        val awake = app.settings.awake
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(this, R.color.brand_violet))
            .setContentTitle(if (awake) "LazyDroidHost is awake" else "Your websites are asleep")
            .setContentText(if (awake) "Your websites are served from this phone" else "The admin page is still open")
            .setOngoing(true)
            .setDeleteIntent(show)
            .setContentIntent(openApp())
            .addAction(0, if (awake) "Stop" else "Start", if (awake) stop else wake)
            .build()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION, notification, type)
    }

    private fun holdLocks() {
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LazyDroidHost::server")
                .apply { acquire() }
        }
        if (wifiLock == null) {
            @Suppress("DEPRECATION") // The newer low-latency mode only works with the screen on.
            wifiLock = applicationContext.getSystemService(WifiManager::class.java)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "LazyDroidHost::server")
                .apply { acquire() }
        }
    }

    private fun releaseLocks() {
        wakeLock?.release()
        wifiLock?.release()
        wakeLock = null
        wifiLock = null
    }

    companion object {
        private const val TAG = "HostService"
        private const val CHANNEL = "server"
        private const val NOTIFICATION = 1
        private const val CHANNEL_UPDATES = "updates"
        private const val NOTIFICATION_UPDATE = 2
        private const val CHECK_EVERY_MS = 15 * 60 * 1000L
        private const val RUNNERS_ALONE_MS = 10 * 1000L
        private const val RETRY_EVERY_MS = 60 * 1000L
        private const val MEASURE_EVERY_MS = 60 * 1000L
        private const val SAVE_EVERY_MINUTES = 5
        private const val TIDY_EVERY_MINUTES = 60
        private const val NO_NETWORK = ""
        private const val WELCOME = "welcome"
        private const val ACTION_STOP = "io.github.lazydroidhost.app.STOP"
        private const val ACTION_RESUME = "io.github.lazydroidhost.app.RESUME"
        private const val EXTRA_WHY = "why"
        private const val ACTION_SHOW = "io.github.lazydroidhost.app.SHOW"

        /**
         * Starts and stops run here, strictly one after the other. Shared by all instances: after a
         * quick stop and start, the new service must wait until the old one has closed the port.
         */
        @OptIn(ExperimentalCoroutinesApi::class)
        private val work = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

        /** What runs along with the servers mostly waits. It needs its own place, or no stop would get its turn. */
        private val background = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        private val _state = MutableStateFlow<HostState>(HostState.Stopped)
        val state: StateFlow<HostState> = _state.asStateFlow()

        /**
         * Starts the web servers, or wakes them up. If they're running, nothing changes: they follow the settings by
         * themselves. [why] is for the log. Without it, somebody did that by hand.
         */
        fun start(context: Context, why: String? = null) =
            ContextCompat.startForegroundService(context, Intent(context, HostService::class.java).putExtra(EXTRA_WHY, why))

        /** Brings back what was there before: the websites, or only the admin page. */
        fun resume(context: Context, why: String) =
            ContextCompat.startForegroundService(context, Intent(context, HostService::class.java).setAction(ACTION_RESUME).putExtra(EXTRA_WHY, why))

        /**
         * Puts the websites to sleep. Without an admin page that could wake them up, the service ends. Sent the same way as a start, so the two arrive in order:
         * Android crashes an app whose service is stopped before a pending start reached it.
         */
        fun stop(context: Context, why: String? = null) {
            context.startService(Intent(context, HostService::class.java).setAction(ACTION_STOP).putExtra(EXTRA_WHY, why))
        }
    }
}
