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

class ProgramHostTest {
    private val scope = CoroutineScope(Dispatchers.Default)
    private val events = CopyOnWriteArrayList<String>()
    private val wishes = MutableStateFlow<ProgramWish>(ProgramWish.Nothing)
    private var end = CompletableDeferred<String>()
    private var listens = true

    /** Opens the port and ends when the test says so. */
    private val starter = object : ProgramStarter {
        override suspend fun run(target: ProgramTarget, port: Int, said: (String) -> Unit): String {
            events += "start ${target.tag}"
            said("hello from ${target.tag}")
            val socket = if (listens) ServerSocket(port, 10, InetAddress.getByName("127.0.0.1")) else null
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

    private fun run(tag: String) = ProgramWish.Run(ProgramTarget(1, "$tag-a", tag, "me/app"))
    private inline fun <reified T : ProgramState> waitFor() = runBlocking { withTimeout(5_000) { host.state.first { it is T } as T } }

    @Test fun `runs a program until something else is wanted`() {
        scope.launch { host.follow(wishes) }
        wishes.value = run("v1")
        assertTrue(waitFor<ProgramState.Running>().port > 0)
        assertEquals(listOf("hello from v1"), lines)
        wishes.value = run("v2")
        runBlocking { withTimeout(5_000) { while ("v2 of the web app is running." !in events) kotlinx.coroutines.delay(10) } }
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
}
