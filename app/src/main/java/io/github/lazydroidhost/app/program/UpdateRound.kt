package io.github.lazydroidhost.app.program

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** What Android said to a Runner that it should install. */
enum class RunnerAnswer {
    DONE,

    /** It asks somebody at the phone first. The real answer comes after that. */
    ASKING,

    /** Somebody said no, or nobody was there to ask. */
    REFUSED,
    FAILED,
}

/** Who wants the Runners to be updated. */
enum class RoundKind {
    /** The app, by itself. Tries each one only once, so that one that fails doesn't stop its web app again and again. */
    ALONE,

    /** Somebody far away. */
    REMOTE,

    /** Somebody at the phone, who can answer Android's questions. */
    WATCHED,
}

/**
 * Updates Runners one after the other. Together, their web apps would all be gone at the same time, and before Android 12, the
 * questions would cover each other.
 */
class UpdateRound(
    private val scope: CoroutineScope,
    private val outdated: () -> List<Int>,
    /** Hands one to Android. The answer comes later, through [answered]. */
    private val install: (number: Int, asked: Boolean) -> Unit,
    private val patienceMs: Long = 3 * 60_000,
    /** A round starts that somebody asked for. */
    private val wanted: () -> Unit = {},
) {
    private class Round(val kind: RoundKind) {
        var job: Job? = null
        var over = false
    }

    private class Waiting(val number: Int, val answer: CompletableDeferred<RunnerAnswer>)

    private val turn = Mutex()
    private val rounds = mutableListOf<Round>()
    @Volatile private var kind = RoundKind.ALONE

    /** Whether somebody far away waits for the Runner with this [number]. */
    fun isRemote(number: Int) = kind == RoundKind.REMOTE && updating.value == number

    private val tried = mutableSetOf<Int>()
    @Volatile private var waiting: Waiting? = null
    private val _updating = MutableStateFlow<Int?>(null)

    /** The number of the one that is being updated right now. */
    val updating: StateFlow<Int?> = _updating.asStateFlow()

    /**
     * A tap starts over: Android's question may be gone without an answer. Somebody far away waits until the app is done by itself,
     * because that leaves out those it has tried before. Otherwise the round before goes on.
     */
    @Synchronized
    fun start(kind: RoundKind) {
        val before = rounds.filter { !it.over }
        if (kind == RoundKind.ALONE && before.isNotEmpty() || kind == RoundKind.REMOTE && before.any { it.kind != RoundKind.ALONE }) return
        if (kind == RoundKind.WATCHED) before.forEach { it.job?.cancel() }
        val round = Round(kind)
        rounds += round
        round.job = scope.launch(Dispatchers.IO) { turn.withLock { go(round) } }.also { job -> job.invokeOnCompletion { forget(round) } }
    }

    private suspend fun go(round: Round) {
        try {
            kind = round.kind
            if (round.kind != RoundKind.ALONE) wanted()
            for (number in outdated()) if (!one(number, round.kind)) break
        } finally {
            waiting = null
            // First this, so that whoever sees that nothing is going on can start the next one.
            synchronized(this) { round.over = true }
            _updating.value = null
        }
    }

    @Synchronized
    private fun forget(round: Round) { rounds -= round }

    /** Whether to go on with the next one. */
    private suspend fun one(number: Int, kind: RoundKind): Boolean {
        val again = !synchronized(tried) { tried.add(number) }
        if (kind == RoundKind.ALONE && again) return true
        val answer = CompletableDeferred<RunnerAnswer>()
        waiting = Waiting(number, answer)
        _updating.value = number
        install(number, kind == RoundKind.WATCHED)
        val said = withTimeoutOrNull(patienceMs) { answer.await() }
        // Whoever says no to one doesn't want to be asked about the next one.
        return kind != RoundKind.WATCHED || said == RunnerAnswer.DONE
    }

    fun answered(number: Int, answer: RunnerAnswer) {
        val waiting = waiting?.takeIf { it.number == number } ?: return
        when {
            answer != RunnerAnswer.ASKING -> waiting.answer.complete(answer)
            // Nobody sees the question.
            kind != RoundKind.WATCHED -> waiting.answer.complete(RunnerAnswer.REFUSED)
        }
    }
}
