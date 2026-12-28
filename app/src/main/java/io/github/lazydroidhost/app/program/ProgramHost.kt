package io.github.lazydroidhost.app.program

import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.site.SiteVersion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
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
)

sealed interface ProgramState {
    /** Nothing should run: it's a website without a program, or the server is off. */
    data object Off : ProgramState

    /** Somebody has to install the Runner with this [number], or choose another one. Null if all of them are taken. */
    data class NeedsRunner(val number: Int?) : ProgramState
    data object Starting : ProgramState
    data class Running(val port: Int, val since: Long) : ProgramState

    /** It ended, and is started again after a while. */
    data class Resting(val reason: String) : ProgramState
}

/** What the settings and the phone ask for. */
sealed interface ProgramWish {
    data object Nothing : ProgramWish
    data class Runner(val number: Int?) : ProgramWish
    data class Run(val target: ProgramTarget) : ProgramWish
}

/** What should happen to the website with these [settings], whose visitors should see [live]. */
internal fun wish(serving: Boolean, live: SiteVersion?, settings: HostSettings, id: String, installed: Set<Int>): ProgramWish {
    val site = settings.site(id)
    if (!serving || site == null || live?.isProgram != true) return ProgramWish.Nothing
    return when (site.runner) {
        0 -> ProgramWish.Runner(Runners.free(settings, installed))
        !in installed -> ProgramWish.Runner(site.runner)
        else -> ProgramWish.Run(ProgramTarget(site.runner, live.folder, live.tag, live.repo))
    }
}

/** Runs programs somewhere. Apart from [ProgramHost], so that can be tested without a phone. */
interface ProgramStarter {
    /**
     * Runs a web app until it ends, and returns why it did. If this is cancelled, it ends the program first. [said] hears
     * every line that it prints.
     */
    suspend fun run(target: ProgramTarget, port: Int, said: (String) -> Unit): String
}

/** Keeps the program of one web app running: starts it, waits until it answers, and starts it again if it ends. */
class ProgramHost(
    private val starter: ProgramStarter,
    /** Hears what happened, in words. Problems are in the [state]. */
    private val tell: (String) -> Unit = {},
    private val said: (String) -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
    private val patienceMs: Long = 60_000,
    private val restMs: (failures: Int) -> Long = ::rest,
) {
    private val _state = MutableStateFlow<ProgramState>(ProgramState.Off)
    val state: StateFlow<ProgramState> = _state.asStateFlow()

    /** Never returns. A change of the wish first ends what runs, so there are never two of them on the same data. */
    suspend fun follow(wishes: Flow<ProgramWish>) = wishes.distinctUntilChanged().collectLatest { wish ->
        when (wish) {
            ProgramWish.Nothing -> _state.value = ProgramState.Off
            is ProgramWish.Runner -> _state.value = ProgramState.NeedsRunner(wish.number)
            is ProgramWish.Run -> keepRunning(wish.target)
        }
    }

    private suspend fun keepRunning(target: ProgramTarget): Nothing {
        var failures = 0
        while (true) {
            _state.value = ProgramState.Starting
            val start = now()
            val reason = try {
                once(target, first = failures == 0)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Couldn't start the web app: ${e.message ?: e.javaClass.simpleName}"
            }
            // Somebody has fixed it since, or it only happens now and then.
            failures = if (now() - start > GOOD_MS) 1 else failures + 1
            _state.value = ProgramState.Resting(reason)
            delay(restMs(failures))
        }
    }

    private suspend fun once(target: ProgramTarget, first: Boolean): String = coroutineScope {
        val port = freePort()
        val run = async { starter.run(target, port, said) }
        val answers = withTimeoutOrNull(patienceMs) {
            while (!run.isCompleted && !answers(port)) delay(LOOK_MS)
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
                return@coroutineScope "The web app didn't open the port in PORT within ${patienceMs / 1000} seconds."
            }
        }
        run.await()
    }

    private suspend fun answers(port: Int) = withContext(Dispatchers.IO) {
        runCatching { Socket().use { it.connect(InetSocketAddress(LOOPBACK, port), 1_000) } }.isSuccess
    }

    companion object {
        private const val LOOK_MS = 200L
        private const val GOOD_MS = 10 * 60_000L
        private val LOOPBACK = InetAddress.getByName("127.0.0.1")

        /** 1 second, 2, 4 and so on, up to 5 minutes. */
        internal fun rest(failures: Int) = (1_000L shl (failures - 1).coerceIn(0, 9)).coerceAtMost(5 * 60_000L)

        private suspend fun freePort() = withContext(Dispatchers.IO) { ServerSocket(0, 1, LOOPBACK).use { it.localPort } }
    }
}
