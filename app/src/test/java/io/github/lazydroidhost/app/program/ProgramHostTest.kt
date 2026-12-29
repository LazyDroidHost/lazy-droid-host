package io.github.lazydroidhost.app.program

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

class ProgramHostTest {
    private val scope = CoroutineScope(Dispatchers.Default)
    private val events = CopyOnWriteArrayList<String>()
    private val wishes = MutableStateFlow<ProgramWish>(ProgramWish.Nothing)
    @Volatile private var end = CompletableDeferred<String>()
    private var listens = true
    private val crashes = mutableSetOf<String>()
    /** What the program says at its health page. */
    @Volatile private var health = 200

    /** Remembers one trial, like the Deployer. */
    private inner class FakeTrials(var step: DataStep?) : Trials {
        override fun step(version: String) = step.takeIf { version == "v2-a" || it is DataStep.Restore }
        override suspend fun passed(copy: String) { events += "passed $copy"; step = null }
        override suspend fun restored(copy: String) { events += "restored $copy"; step = null }
        override suspend fun failed(copy: String, reason: String): Boolean {
            events += "failed $copy: $reason"
            step = DataStep.Restore(copy)
            wishes.value = run("v1")
            return true
        }
    }
    private fun trial(step: DataStep) = ProgramHost(
        starter, FakeTrials(step), tell = { events += it }, patienceMs = 500, trialMs = 240, restMs = { events += "rest $it"; 10 },
    )
    private fun waitUntil(text: String) = runBlocking { withTimeout(5_000) { while (events.none { it.startsWith(text) }) kotlinx.coroutines.delay(10) } }

    /** Opens the port and ends when the test says so. */
    private val starter = object : ProgramStarter {
        override suspend fun prepare(target: ProgramTarget, step: DataStep?) { if (step != null) events += "$step ${target.tag}" }
        override suspend fun forget(target: ProgramTarget) { events += "forget" }
        override suspend fun run(target: ProgramTarget, port: Int, said: (String) -> Unit): String {
            events += "start ${target.tag}"
            said("hello from ${target.tag}")
            if (target.tag in crashes) return "It crashed."
            // Before the port is open: after that, the test may already have put the next one there.
            val end = end
            val socket = if (listens) ServerSocket(port, 10, InetAddress.getByName("127.0.0.1")) else null
            if (socket != null) thread(isDaemon = true) {
                while (true) runCatching { socket.accept() }.getOrNull()?.use { it.runCatching { getOutputStream().write("HTTP/1.1 $health X\r\n\r\n".toByteArray()); Thread.sleep(5) } } ?: break
            }
            try {
                return end.await()
            } finally {
                socket?.close()
                events += "end ${target.tag}"
            }
        }
    }
    private val lines = CopyOnWriteArrayList<String>()
    private val host = ProgramHost(starter, tell = { events += it }, said = { lines += it }, patienceMs = 500, restMs = { events += "rest $it"; 10 })

    @After fun stop() = scope.cancel()

    private fun run(tag: String) = ProgramWish.Run(ProgramTarget(1, "$tag-a", tag, "me/app", health = "/healthz"))
    private inline fun <reified T : ProgramState> waitFor() = runBlocking { withTimeout(5_000) { host.state.first { it is T } as T } }

    @Test fun `runs a program until something else is wanted`() {
        scope.launch { host.follow(wishes) }
        wishes.value = run("v1")
        assertTrue(waitFor<ProgramState.Running>().port > 0)
        assertEquals(listOf("hello from v1"), lines)
        // It's told a moment after the state changes. A new wish before that could end the program first.
        waitUntil("v1 of the web app is running.")
        wishes.value = run("v2")
        waitUntil("v2 of the web app is running.")
        wishes.value = ProgramWish.Nothing
        waitFor<ProgramState.Off>()
        // The first one has ended before the second one starts: they have the same data.
        assertEquals(listOf("start v1", "v1 of the web app is running.", "end v1", "start v2", "v2 of the web app is running.", "end v2"), events)
    }

    @Test fun `starts it again when it ends`() {
        scope.launch { host.follow(wishes) }
        wishes.value = run("v1")
        waitFor<ProgramState.Running>()
        val before = end
        end = CompletableDeferred()
        before.complete("It crashed.")
        runBlocking { withTimeout(5_000) { while (events.count { it == "start v1" } < 2) kotlinx.coroutines.delay(5) } }
        waitFor<ProgramState.Running>()
        assertTrue("rest 1" in events)
        assertEquals(1, events.count { "is running" in it })
    }

    @Test fun `gives up on a program that doesn't listen`() {
        listens = false
        scope.launch { host.follow(wishes) }
        wishes.value = run("v1")
        assertTrue("didn't open the port" in waitFor<ProgramState.Resting>().reason)
        assertTrue("end v1" in events)
    }

    @Test fun `says which Runner is missing`() {
        scope.launch { host.follow(wishes) }
        wishes.value = ProgramWish.Runner(2)
        assertEquals(2, waitFor<ProgramState.NeedsRunner>().number)
    }

    @Test fun `waits longer each time, but never more than 5 minutes`() {
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 256_000L, 300_000L, 300_000L), listOf(1, 2, 3, 9, 10, 500).map(ProgramHost::rest))
    }

    @Test fun `says what is missing`() {
        scope.launch { host.follow(wishes) }
        wishes.value = ProgramWish.Settings(listOf("Your address"))
        assertEquals(listOf("Your address"), waitFor<ProgramState.NeedsSettings>().missing)
    }

    @Test fun `a new version that works stays`() {
        scope.launch { trial(DataStep.Keep("c1")).follow(wishes) }
        wishes.value = run("v2")
        waitUntil("forget")
        assertEquals(listOf("Keep(copy=c1) v2", "start v2", "v2 of the web app is running.", "passed c1", "forget"), events)
        assertTrue("end v2" !in events)
    }

    @Test fun `a new version that ends twice goes, and the old one gets its data back`() {
        scope.launch { trial(DataStep.Keep("c1")).follow(wishes) }
        crashes += "v2"
        wishes.value = run("v2")
        waitUntil("failed c1: It crashed.")
        waitUntil("v1 of the web app is running.")
        assertEquals(2, events.count { it == "start v2" })
        val rest = events.dropWhile { !it.startsWith("failed") }
        assertEquals(listOf("Restore(copy=c1) v1", "restored c1", "start v1"), rest.filter { "v1" in it || "restored" in it }.take(3))
    }

    @Test fun `a new version that isn't well goes, also if that shows later`() {
        health = 500
        scope.launch { trial(DataStep.Keep("c1")).follow(wishes) }
        wishes.value = run("v2")
        waitUntil("failed c1: The web app didn't open the port")
        assertTrue(events.first { it.startsWith("failed") }.contains("/healthz"))

        events.clear()
        health = 200
        wishes.value = ProgramWish.Nothing
        scope.launch { trial(DataStep.Keep("c2")).follow(MutableStateFlow(run("v2"))) }
        waitUntil("v2 of the web app is running.")
        health = 503
        waitUntil("failed c2: It says at /healthz that something is wrong.")
    }

    @Test fun `without a trial, only the port counts`() {
        health = 500
        scope.launch { host.follow(wishes) }
        wishes.value = run("v1")
        waitFor<ProgramState.Running>()
    }
}
