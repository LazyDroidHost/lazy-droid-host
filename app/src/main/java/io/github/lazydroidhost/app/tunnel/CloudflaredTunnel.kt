package io.github.lazydroidhost.app.tunnel

import android.content.Context
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** What to connect. Without a [token], Cloudflare hands out a temporary address. */
data class TunnelTarget(val port: Int, val token: String?) {
    override fun toString() = "TunnelTarget(port=$port, ${if (token == null) "temporary" else "own domain"})"
}

sealed interface TunnelState {
    data object Off : TunnelState
    data object NotBundled : TunnelState
    data object WaitingForNetwork : TunnelState
    data object Connecting : TunnelState
    /**
     * [url] is null until Cloudflare has told us. [warning] is set if visitors can't get to the site, and
     * [needsRoute] if that's because the tunnel is new and Cloudflare has no address for it yet.
     */
    data class Connected(val url: String?, val warning: String? = null, val needsRoute: Boolean = false) : TunnelState
    /** [reason] is null if the connection was just lost. */
    data class Reconnecting(val reason: String?) : TunnelState
}

/** The state once connected, from what cloudflared has reported so far. */
internal fun connectedState(target: TunnelTarget, temporaryUrl: String?, routes: List<Route>?): TunnelState.Connected {
    if (target.token == null) return TunnelState.Connected(temporaryUrl)
    // Cloudflare sends the routes right after connecting, but nothing at all while there are none.
    if (routes.isNullOrEmpty()) return TunnelState.Connected(null, needsRoute = true)
    val ours = routes.filter { it.leadsTo(target.port) }
    // A route for the whole hostname is a better address to show than one for a part of it.
    val route = ours.firstOrNull { it.path.isEmpty() && "*" !in it.hostname } ?: ours.firstOrNull { "*" !in it.hostname }
    return TunnelState.Connected(
        url = route?.let { "https://${it.hostname}" },
        warning = if (ours.isNotEmpty()) null else {
            "Cloudflare sends visitors to ${routes.map { it.service }.distinct().joinToString()}, which isn't this app. " +
                "In Cloudflare, open the Routes tab of the tunnel and change the service URL to http://localhost:${target.port}."
        },
    )
}

/**
 * Whether the network change at [changedAt] still calls for a restart. [startedAt] is when cloudflared was
 * started, or null while it isn't running. One started after the change already uses the new network.
 */
internal fun needsRestart(changedAt: Long, startedAt: Long?, connected: Boolean): Boolean =
    startedAt == null || (!connected && startedAt < changedAt)

/**
 * Runs the cloudflared program that ships in the APK, and keeps it connected.
 *
 * - If it stops or crashes, it's started again after 2s, 4s, 8s, ... up to a minute.
 * - When the phone gets a network back or changes to another one, cloudflared gets [RECONNECT_GRACE_MS]
 *   to reconnect by itself. Only if it can't, it's restarted. A restart takes the site offline for a
 *   moment, and a temporary address is replaced by a new one.
 */
class CloudflaredTunnel(private val context: Context) {
    // A bug in here shouldn't take the web server down with it.
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, e ->
            Log.e(TAG, "Tunnel failed", e)
            _state.value = TunnelState.Reconnecting("Internal error. Turn the public address off and on again.")
        },
    )
    private val targets = Channel<TunnelTarget?>(Channel.CONFLATED)

    private val _state = MutableStateFlow<TunnelState>(TunnelState.Off)
    val state: StateFlow<TunnelState> = _state.asStateFlow()

    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log.asStateFlow()

    private val binary get() = File(context.applicationInfo.nativeLibraryDir, "libcloudflared.so")

    init {
        scope.launch {
            var job: Job? = null
            for (target in targets) {
                job?.cancelAndJoin()
                job = null
                when {
                    target == null -> _state.value = TunnelState.Off
                    !binary.exists() -> _state.value = TunnelState.NotBundled
                    else -> {
                        _log.value = emptyList()
                        _state.value = TunnelState.Connecting
                        job = scope.launch { supervise(target) }
                    }
                }
            }
        }
    }

    /** Connects [target] instead of the current one. Null disconnects. */
    fun connect(target: TunnelTarget?) {
        targets.trySend(target)
    }

    /** The cloudflared that runs now. */
    private class Run {
        /** Null while none is running. */
        @Volatile var startedAt: Long? = null

        /** What to show while it has a connection to Cloudflare. Null while it has none. */
        @Volatile var connected: TunnelState.Connected? = null
    }

    private suspend fun supervise(target: TunnelTarget) {
        val watcher = NetworkWatcher(context)
        watcher.start()
        val restarts = Channel<String>(Channel.CONFLATED)
        val run = Run()
        try {
            killLeftovers()
            coroutineScope {
                launch {
                    var previous = watcher.network.value
                    watcher.network.collect { network ->
                        if (network == null) {
                            note("Network lost")
                            _state.value = TunnelState.WaitingForNetwork
                        } else if (network != previous) {
                            note("Network available")
                            // The connection can outlive a short interruption. Then nothing else says so.
                            run.connected?.let { _state.value = it }
                            val changedAt = SystemClock.elapsedRealtime()
                            launch {
                                if (run.startedAt != null) delay(RECONNECT_GRACE_MS)
                                if (needsRestart(changedAt, run.startedAt, run.connected != null)) {
                                    restarts.trySend("Network changed")
                                }
                            }
                        }
                        previous = network
                    }
                }
                runLoop(target, watcher, restarts, run)
            }
        } finally {
            watcher.stop()
        }
    }

    private suspend fun runLoop(
        target: TunnelTarget,
        watcher: NetworkWatcher,
        restarts: Channel<String>,
        run: Run,
    ) = coroutineScope {
        var failures = 0
        while (isActive) {
            if (watcher.network.value == null) {
                _state.value = TunnelState.WaitingForNetwork
                watcher.network.first { it != null }
            }
            run.startedAt = SystemClock.elapsedRealtime()
            restarts.tryReceive() // This start covers anything asked for before it.
            _state.value = TunnelState.Connecting
            val process = try {
                spawn(target)
            } catch (e: IOException) {
                run.startedAt = null
                note("Could not start cloudflared: ${e.message}")
                failures++
                _state.value = TunnelState.Reconnecting("Could not start cloudflared")
                waitBeforeRestart(failures, restarts)
                continue
            }

            var connected = false
            var lastError: String? = null
            val reader = launch(Dispatchers.IO) {
                val connections = mutableSetOf<Int>()
                var temporaryUrl: String? = null
                var routes: List<Route>? = null
                fun showConnected() {
                    if (connections.isEmpty()) return
                    val state = connectedState(target, temporaryUrl, routes)
                    run.connected = state
                    _state.value = state
                }
                try {
                    process.inputStream.bufferedReader().forEachLine { line ->
                        note(line)
                        when (val event = TunnelLog.parse(line)) {
                            is LogEvent.Registered -> {
                                connections += event.connection
                                connected = true
                                lastError = null
                                showConnected()
                            }
                            is LogEvent.Dropped -> {
                                event.connection?.let { connections -= it }
                                if (connections.isEmpty()) run.connected = null
                                if (connections.isEmpty() && watcher.network.value != null) {
                                    _state.value = TunnelState.Reconnecting(lastError)
                                }
                            }
                            is LogEvent.TemporaryUrl -> { temporaryUrl = event.url; showConnected() }
                            is LogEvent.Routes -> { routes = event.routes; showConnected() }
                            // While connected, errors are about single visitors, not about the connection.
                            is LogEvent.Error -> if (connections.isEmpty()) lastError = event.message
                            null -> Unit
                        }
                    }
                } catch (e: IOException) {
                    // Stopping cloudflared closes its output under this reader. Nothing left to read.
                    Log.d(TAG, "cloudflared's output closed: ${e.message}")
                }
            }
            val exit = async(Dispatchers.IO) { process.waitFor() }

            val restartReason = try {
                select<String?> {
                    exit.onAwait { null }
                    restarts.onReceive { it }
                }
            } catch (e: CancellationException) {
                withContext(NonCancellable) { kill(process) }
                throw e
            }

            if (restartReason != null) {
                note("Restarting cloudflared: $restartReason")
                _state.value = TunnelState.Reconnecting(null)
                withContext(NonCancellable) { kill(process) }
                exit.await()
                reader.join()
                run.connected = null
                failures = 0
                continue
            }

            reader.join()
            run.connected = null
            run.startedAt = null
            note("cloudflared stopped with code ${exit.await()}")
            failures = if (connected) 1 else failures + 1
            _state.value = TunnelState.Reconnecting(lastError ?: "cloudflared stopped")
            waitBeforeRestart(failures, restarts)
        }
    }

    private suspend fun waitBeforeRestart(failures: Int, restarts: Channel<String>) {
        withTimeoutOrNull(restartDelayMillis(failures)) { restarts.receive() }
    }

    private fun spawn(target: TunnelTarget): Process {
        val home = File(context.filesDir, "cloudflared").apply { mkdirs() }
        // cloudflared can't use Android's DNS to look up Cloudflare's servers, so EdgeAddresses does it.
        // It still tries once itself, through 1.1.1.1 on port 853. On a network that blocks that port,
        // connecting takes 15 seconds longer. The pre-checks only add a report to the log.
        val args = mutableListOf(binary.path, "tunnel", "--no-autoupdate", "--no-prechecks", "--grace-period", "1s")
        val edges = EdgeAddresses.resolve()
        if (edges.isEmpty()) note("Could not look up Cloudflare's tunnel servers; letting cloudflared try")
        edges.forEach { args += listOf("--edge", it) }
        args += if (target.token != null) listOf("run") else listOf("--url", "http://127.0.0.1:${target.port}")
        note("Starting cloudflared")
        return ProcessBuilder(args)
            .directory(home)
            .redirectErrorStream(true)
            .apply {
                environment()["HOME"] = home.path
                environment()["TMPDIR"] = context.cacheDir.path
                // Not as an argument, which would show up in the list of processes.
                target.token?.let { environment()["TUNNEL_TOKEN"] = it }
            }
            .start()
    }

    private fun kill(process: Process) {
        process.destroy()
        if (!process.waitFor(3, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            process.waitFor(2, TimeUnit.SECONDS)
        }
    }

    /** Ends cloudflared processes from before, if Android killed the app without a chance to clean up. */
    private fun killLeftovers() {
        for (dir in File("/proc").listFiles().orEmpty()) {
            val pid = dir.name.toIntOrNull()?.takeIf { it != android.os.Process.myPid() } ?: continue
            val command = runCatching { File(dir, "cmdline").readText() }.getOrNull() ?: continue
            if (command.startsWith(binary.path)) android.os.Process.killProcess(pid)
        }
    }

    private fun note(line: String) {
        Log.i(TAG, line)
        _log.update { (it + line).takeLast(LOG_LINES) }
    }

    private companion object {
        const val TAG = "CloudflaredTunnel"
        const val LOG_LINES = 200
        const val RECONNECT_GRACE_MS = 15_000L
    }
}
