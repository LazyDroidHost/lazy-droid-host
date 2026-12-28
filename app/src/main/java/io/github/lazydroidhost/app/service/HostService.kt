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
import io.github.lazydroidhost.app.R
import io.github.lazydroidhost.app.UpdateMode
import io.github.lazydroidhost.app.ui.MainActivity
import io.github.lazydroidhost.app.web.SiteFiles
import io.github.lazydroidhost.app.web.WebServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File

sealed interface HostState {
    data object Stopped : HostState
    data object Starting : HostState
    data class Running(val port: Int, val localNetwork: Boolean) : HostState
    data class Failed(val message: String) : HostState
}

/**
 * Keeps the web server alive. A foreground service with a permanent notification, which holds wake
 * and Wi-Fi locks so the phone keeps answering with its screen off.
 */
class HostService : Service() {
    private val app get() = application as HostApp
    private val server = WebServer {
        SiteFiles(app.sites.currentRoot(), app.settings.values.value.singlePageApp)
    }
    private var checks: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            app.settings.switchedOn = false
            // Only if nothing asked for a start since.
            stopSelf(startId)
            return START_NOT_STICKY
        }
        app.settings.switchedOn = true
        goForeground()
        // Opening and closing ports can block, which the main thread must not do.
        work.launch { startServer() }
        // After Android kills the app for memory, it starts the service again without an intent.
        return START_STICKY
    }

    /** Starts the server, or restarts it with the current settings. */
    private fun startServer() {
        val settings = app.settings.values.value
        _state.value = HostState.Starting
        try {
            server.stop()
            unpackWelcomePage()
            server.start(settings.port, if (settings.localNetwork) "0.0.0.0" else "127.0.0.1")
            holdLocks()
            if (checks == null) checks = checking.launch {
                launch { notifyAvailable() }
                checkForReleases()
            }
            _state.value = HostState.Running(settings.port, settings.localNetwork)
        } catch (e: Exception) {
            Log.e(TAG, "Could not start the web server", e)
            _state.value = HostState.Failed("Port ${settings.port} can't be opened. Another app may be using it.")
            stopSelf()
        }
    }

    /** The web server reads plain files, so the page that ships in the APK is copied out first. */
    private fun unpackWelcomePage() {
        val target = app.sites.welcome.apply { mkdirs() }
        assets.list(WELCOME)?.forEach { name ->
            assets.open("$WELCOME/$name").use { input ->
                File(target, name).outputStream().use { input.copyTo(it) }
            }
        }
    }

    /** Runs as long as the server does. The wake lock keeps the waits from stretching. */
    private suspend fun checkForReleases() {
        while (true) {
            val settings = app.settings.values.value
            if (settings.repo != null && settings.updates != UpdateMode.OFF) {
                app.deployer.check(settings.repo, install = settings.updates == UpdateMode.AUTOMATIC).join()
            }
            delay(CHECK_EVERY_MS)
        }
    }

    /** With "Ask first", somebody has to be asked. Goes away again once the release is installed. */
    private suspend fun notifyAvailable() =
        app.deployer.status.map { it.record.available }.distinctUntilChanged().collect(::showAvailable)

    private fun showAvailable(tag: String?) {
        val manager = getSystemService(NotificationManager::class.java)
        if (tag == null) return manager.cancel(NOTIFICATION_UPDATE)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_UPDATES, getString(R.string.notification_channel_updates), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_UPDATES)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(this, R.color.brand_violet))
            .setContentTitle("New version of your website")
            .setContentText("$tag is ready to install.")
            .setContentIntent(openApp())
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        manager.notify(NOTIFICATION_UPDATE, notification)
    }

    private fun openApp() =
        PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    override fun onDestroy() {
        work.launch {
            checks?.cancel()
            checks = null
            server.stop()
            releaseLocks()
            if (_state.value !is HostState.Failed) _state.value = HostState.Stopped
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
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(this, R.color.brand_violet))
            .setContentTitle("Your website is awake")
            .setContentText("Served from this phone")
            .setOngoing(true)
            .setContentIntent(openApp())
            .addAction(0, "Stop", stop)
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
        private const val WELCOME = "welcome"
        private const val ACTION_STOP = "io.github.lazydroidhost.app.STOP"

        /**
         * Starts and stops run here, strictly one after the other. Shared by all instances: after a
         * quick stop and start, the new service must wait until the old one has closed the port.
         */
        @OptIn(ExperimentalCoroutinesApi::class)
        private val work = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

        /** The checks mostly wait, so they need their own place, or no stop would ever get its turn. */
        private val checking = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        private val _state = MutableStateFlow<HostState>(HostState.Stopped)
        val state: StateFlow<HostState> = _state.asStateFlow()

        /** Starts the server. If it's running, restarts it with the current settings. */
        fun start(context: Context) =
            ContextCompat.startForegroundService(context, Intent(context, HostService::class.java))

        /**
         * Asks the running service to stop. Sent the same way as a start, so the two arrive in order:
         * Android crashes an app whose service is stopped before a pending start reached it.
         */
        fun stop(context: Context) {
            context.startService(Intent(context, HostService::class.java).setAction(ACTION_STOP))
        }
    }
}
