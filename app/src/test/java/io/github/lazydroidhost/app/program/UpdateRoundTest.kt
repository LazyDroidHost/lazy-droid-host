package io.github.lazydroidhost.app.program

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

class UpdateRoundTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val old = CopyOnWriteArrayList(listOf(1, 2, 3))
    private val asks = Channel<Pair<Int, Boolean>>(Channel.UNLIMITED)
    private val round = UpdateRound(scope, { old.toList() }, { number, asked -> asks.trySend(number to asked) }, patienceMs = 5_000)

    @After fun stop() = scope.cancel()

    private fun next() = runBlocking { withTimeout(3_000) { asks.receive() } }
    private fun rest() = runBlocking { withTimeout(3_000) { round.updating.first { it == null } } }.also { assertNull(asks.tryReceive().getOrNull()) }
    private fun done(number: Int) { old -= number; round.answered(number, RunnerAnswer.DONE) }

    @Test fun `asks for one after the other, and waits while Android asks`() {
        round.start(RoundKind.WATCHED)
        assertEquals(1 to true, next())
        round.answered(1, RunnerAnswer.ASKING)
        round.answered(3, RunnerAnswer.DONE)
        Thread.sleep(100)
        assertNull(asks.tryReceive().getOrNull())
        assertEquals(1, round.updating.value)
        done(1)
        assertEquals(2 to true, next())
        done(2)
        assertEquals(3 to true, next())
        done(3)
        rest()
    }

    @Test fun `a no is for all of them, and the next tap starts over`() {
        round.start(RoundKind.WATCHED)
        next()
        round.answered(1, RunnerAnswer.REFUSED)
        rest()
        round.start(RoundKind.WATCHED)
        assertEquals(1 to true, next())
        // Android's question disappeared without an answer.
        round.start(RoundKind.WATCHED)
        assertEquals(1 to true, next())
        done(1)
        assertEquals(2 to true, next())
    }

    @Test fun `without anybody at the phone, one that fails doesn't hold up the others, and isn't tried again`() {
        round.start(RoundKind.ALONE)
        assertEquals(1 to false, next())
        // A second one doesn't get in the way.
        round.start(RoundKind.ALONE)
        round.answered(1, RunnerAnswer.ASKING)
        assertEquals(2 to false, next())
        round.answered(2, RunnerAnswer.FAILED)
        assertEquals(3 to false, next())
        done(3)
        rest()
        round.start(RoundKind.ALONE)
        rest()
        round.start(RoundKind.REMOTE)
        assertEquals(1 to false, next())
        assertEquals(listOf(true, false), listOf(1, 2).map(round::isRemote))
    }

    @Test fun `somebody far away gets a round of their own after that of the app`() {
        round.start(RoundKind.ALONE)
        assertEquals(1 to false, next())
        // Twice is the same as once.
        round.start(RoundKind.REMOTE)
        round.start(RoundKind.REMOTE)
        assertEquals(false, round.isRemote(1))
        round.answered(1, RunnerAnswer.FAILED)
        assertEquals(2 to false, next())
        done(2)
        assertEquals(3 to false, next())
        done(3)
        // The one that failed once more.
        assertEquals(1 to false, next())
        assertEquals(true, round.isRemote(1))
        done(1)
        rest()
    }

    @Test fun `a tap ends all rounds before it`() {
        round.start(RoundKind.ALONE)
        assertEquals(1 to false, next())
        round.start(RoundKind.REMOTE)
        round.start(RoundKind.WATCHED)
        assertEquals(1 to true, next())
        listOf(1 to 2, 2 to 3).forEach { (now, then) -> done(now); assertEquals(then to true, next()) }
        done(3)
        rest()
    }
}
