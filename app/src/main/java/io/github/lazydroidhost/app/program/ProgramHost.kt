package io.github.lazydroidhost.app.program

import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.site.SiteVersion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/** What should run: one version of a web app, in one Runner. */
data class ProgramTarget(
    val runner: Int,
    /** The name of the version's folder, and the release it came from. */
    val version: String,
    val tag: String,
    /** Whose data it is. Another repository doesn't get to see it. */
    val repo: String,
    /** What the user filled in. */
    val values: Values = Values.NONE,
    /** The page that says if all is well, if the web app has one. */
    val health: String? = null,
)

/** What has to happen to the data of a web app before it starts. */
sealed interface DataStep {
    val copy: String

    /** The version is new, and may change the data so that the one before it can't read it anymore. So [copy] is kept first. */
    data class Keep(override val copy: String) : DataStep

    /** The version before is back, and gets its data back too. */
    data class Restore(override val copy: String) : DataStep
}

/** Decides what becomes of a new version, and remembers it. */
interface Trials {
    /** Null if this version has nothing to prove. */
    fun step(version: String): DataStep?
    suspend fun passed(copy: String)
    suspend fun restored(copy: String)

    /** Goes back to the version before, which then is wished for. False if there is none. */
    suspend fun failed(copy: String, reason: String): Boolean

    object None : Trials {
        override fun step(version: String) = null
        override suspend fun passed(copy: String) = Unit
        override suspend fun restored(copy: String) = Unit
        override suspend fun failed(copy: String, reason: String) = false
    }
}

sealed interface ProgramState {
    /** Nothing should run: it's a website without a program, or the server is off. */
    data object Off : ProgramState

    /** Somebody has to install the Runner with this [number], or choose another one. Null if all of them are taken. */
    data class NeedsRunner(val number: Int?) : ProgramState

    /** The user has to fill in these, by their labels. */
    data class NeedsSettings(val missing: List<String>) : ProgramState
    data object Starting : ProgramState
    data class Running(val port: Int, val since: Long) : ProgramState

    /** It ended, and is started again after a while. */
    data class Resting(val reason: String) : ProgramState
}

/** What the settings and the phone ask for. */
sealed interface ProgramWish {
    data object Nothing : ProgramWish
    data class Runner(val number: Int?) : ProgramWish
    data class Settings(val missing: List<String>) : ProgramWish
    data class Run(val target: ProgramTarget) : ProgramWish
}

/** What should happen to the website with these [settings], whose visitors should see [live]. */
internal fun wish(
    serving: Boolean, live: SiteVersion?, settings: HostSettings, id: String, installed: Set<Int>,
    missing: List<String> = emptyList(), values: Values = Values.NONE, health: String? = null,
): ProgramWish {
    val site = settings.site(id)
    if (!serving || site == null || live?.isProgram != true) return ProgramWish.Nothing
    return when (site.runner) {
        0 -> ProgramWish.Runner(Runners.free(settings, installed))
        !in installed -> ProgramWish.Runner(site.runner)
        else -> if (missing.isNotEmpty()) ProgramWish.Settings(missing)
        else ProgramWish.Run(ProgramTarget(site.runner, live.folder, live.tag, live.repo, values, health))
    }
}

/** Runs programs somewhere. Apart from [ProgramHost], so that can be tested without a phone. */
interface ProgramStarter {
    /** Does [step] to the data. Without one, no copy is needed anymore. */
    suspend fun prepare(target: ProgramTarget, step: DataStep?)

    /**
     * Runs a web app until it ends, and returns why it did. If this is cancelled, it ends the program first. [said] hears
     * every line that it prints.
     */
    suspend fun run(target: ProgramTarget, port: Int, said: (String) -> Unit): String

    /** Deletes the copy of the data while the program runs. */
    suspend fun forget(target: ProgramTarget)
}

/** Keeps the program of one web app running: starts it, waits until it answers, and starts it again if it ends. */
class ProgramHost(
    private val starter: ProgramStarter,
    private val trials: Trials = Trials.None,
    /** Hears what happened, in words. Problems are in the [state]. */
    private val tell: (String) -> Unit = {},
    private val said: (String) -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
    private val patienceMs: Long = 60_000,
    private val trialMs: Long = 60_000,
    private val restMs: (failures: Int) -> Long = ::rest,
) {
    private val _state = MutableStateFlow<ProgramState>(ProgramState.Off)
    val state: StateFlow<ProgramState> = _state.asStateFlow()

    /** Never returns. A change of the wish first ends what runs, so there are never two of them on the same data. */
    suspend fun follow(wishes: Flow<ProgramWish>) = wishes.distinctUntilChanged().collectLatest { wish ->
        when (wish) {
            ProgramWish.Nothing -> _state.value = ProgramState.Off
            is ProgramWish.Runner -> _state.value = ProgramState.NeedsRunner(wish.number)
            is ProgramWish.Settings -> _state.value = ProgramState.NeedsSettings(wish.missing)
            is ProgramWish.Run -> keepRunning(wish.target)
        }
    }

    private suspend fun keepRunning(target: ProgramTarget): Nothing {
        var failures = 0
        while (true) {
            _state.value = ProgramState.Starting
            val start = now()
            val end = try {
                val step = trials.step(target.version)
                starter.prepare(target, step)
                if (step is DataStep.Restore) trials.restored(step.copy)
                once(target, first = failures == 0, trial = step as? DataStep.Keep)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                End("Couldn't start the web app: ${e.message ?: e.javaClass.simpleName}")
            }
            // Somebody has fixed it since, or it only happens now and then.
            failures = if (now() - start > GOOD_MS) 1 else failures + 1
            // Once can be bad luck. If the trial has passed, there is none anymore.
            val trial = trials.step(target.version) as? DataStep.Keep
            if (trial != null && (end.sure || failures >= TRIES) && trials.failed(trial.copy, end.reason)) awaitCancellation()
            _state.value = ProgramState.Resting(end.reason)
            delay(restMs(failures))
        }
    }

    /** Why a program doesn't run anymore. [sure] means that another try would most likely end the same way. */
    private class End(val reason: String, val sure: Boolean = false)

    private suspend fun once(target: ProgramTarget, first: Boolean, trial: DataStep.Keep?): End = coroutineScope {
        val port = freePort()
        val run = async { starter.run(target, port, said) }
        val answers = withTimeoutOrNull(patienceMs) {
            while (!run.isCompleted && !(answers(port) && (trial == null || healthy(port, target.health)))) delay(LOOK_MS)
            !run.isCompleted
        }
        when (answers) {
            true -> {
                _state.value = ProgramState.Running(port, now())
                // Otherwise it would say so again and again.
                if (first) tell("${target.tag} of the web app is running.")
            }
            false -> Unit
            null -> {
                run.cancelAndJoin()
                val opened = "The web app didn't open the port in PORT within ${patienceMs / 1000} seconds."
                return@coroutineScope End(if (trial != null && target.health != null) "$opened Or it didn't say at ${target.health} that all is well." else opened, sure = true)
            }
        }
        if (trial != null && answers == true) {
            // Some only fall over a moment later, for example when they first need the database.
            var bad = 0
            withTimeoutOrNull(trialMs) {
                while (!run.isCompleted && bad < 3) {
                    delay(trialMs / 12)
                    bad = if (healthy(port, target.health)) 0 else bad + 1
                }
            }
            if (bad >= 3) {
                run.cancelAndJoin()
                return@coroutineScope End("It says at ${target.health} that something is wrong.", sure = true)
            }
            if (!run.isCompleted) {
                trials.passed(trial.copy)
                // The copy of the data goes away with the next start. If that takes long, somebody may miss the space.
                runCatching { starter.forget(target) }
            }
        }
        End(run.await())
    }

    /** By hand, because this is one short question to this phone itself. */
    private suspend fun healthy(port: Int, path: String?): Boolean = path == null || withContext(Dispatchers.IO) {
        runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(LOOPBACK, port), 1_000)
                socket.soTimeout = 5_000
                socket.getOutputStream().write("GET $path HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nUser-Agent: LazyDroidHost\r\nConnection: close\r\n\r\n".toByteArray())
                val first = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1).readLine().orEmpty()
                first.startsWith("HTTP/1.") && first.split(' ').getOrNull(1)?.toIntOrNull() in 200..399
            }
        }.getOrDefault(false)
    }

    private suspend fun answers(port: Int) = withContext(Dispatchers.IO) {
        runCatching { Socket().use { it.connect(InetSocketAddress(LOOPBACK, port), 1_000) } }.isSuccess
    }

    companion object {
        private const val TRIES = 2
        private const val LOOK_MS = 200L
        private const val GOOD_MS = 10 * 60_000L
        private val LOOPBACK = InetAddress.getByName("127.0.0.1")

        /** 1 second, 2, 4 and so on, up to 5 minutes. */
        internal fun rest(failures: Int) = (1_000L shl (failures - 1).coerceIn(0, 9)).coerceAtMost(5 * 60_000L)

        private suspend fun freePort() = withContext(Dispatchers.IO) { ServerSocket(0, 1, LOOPBACK).use { it.localPort } }
    }
}
