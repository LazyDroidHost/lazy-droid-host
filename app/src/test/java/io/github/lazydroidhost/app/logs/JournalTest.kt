package io.github.lazydroidhost.app.logs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class JournalTest {
    @get:Rule val temp = TemporaryFolder()
    private val day = 24 * 60 * 60 * 1000L
    private var time = 1_800_000_000_000L
    private var days = 7
    private val dir get() = File(temp.root, "log")
    private lateinit var log: Journal

    @Before fun open() = open(80_000)

    /** Like a new start of the app. */
    private fun open(maxBytes: Long) { log = Journal(dir, { days }, maxBytes) { time } }

    private fun request(path: String = "/", status: Int = 200, bot: Boolean = false) = log.add(LoggedRequest("GET", path, status, 10, 1.5, "PH", bot))
    private fun read(query: LogQuery = LogQuery(limit = 1000)) = log.read(query).entries.map { it.request?.path ?: it.text }
    private fun files() = dir.listFiles().orEmpty()

    @Test fun `shows the newest first, page by page`() {
        for (i in 1..5) log.add("app", "$i")
        assertEquals(listOf("5", "4", "3", "2", "1"), read())
        val first = log.read(LogQuery(limit = 2))
        assertEquals(listOf(5L, 4L) to true, first.entries.map { it.n } to first.more)
        val second = log.read(LogQuery(limit = 3, before = 4))
        assertEquals(listOf("3", "2", "1") to false, second.entries.map { it.text } to second.more)
        assertEquals(listOf("5", "4"), read(LogQuery(after = 3)))
        assertEquals(emptyList<String>(), read(LogQuery(after = 5)))
        assertEquals(LogPage(emptyList(), false), Journal(File(temp.root, "none"), { 7 }).read(LogQuery()))
    }

    @Test fun `filters`() {
        request("/a"); request("/b", 404); request("/c", bot = true); request("/d", 500, bot = true)
        log.add("website", "trouble with \"error\":true"); log.add("website", "bad", error = true)
        assertEquals(listOf("bad", "/d", "/b"), read(LogQuery(errors = true)))
        assertEquals(listOf("bad", "trouble with \"error\":true", "/b", "/a"), read(LogQuery(bots = false)))
        assertEquals(listOf("bad", "/b"), read(LogQuery(errors = true, bots = false)))
        val one = log.read(LogQuery(errors = true, limit = 1))
        assertTrue(one.more)
        assertFalse(log.read(LogQuery(errors = true, limit = 1, before = 4)).more)
    }

    @Test fun `goes on after a restart, also in the middle of a line`() {
        log.add("app", "1"); log.add("app", "2")
        log.flush()
        open()
        log.add("app", "3")
        assertEquals(listOf(3L, 2L, 1L), log.read(LogQuery()).entries.map { it.n })
        files().maxBy { it.name.removeSuffix(".log").toLong() }.apply { appendText("{\"time\":18000"); setLastModified(time) }
        open()
        log.add("app", "5")
        assertEquals(listOf("5" to 5L, "3" to 3L, "2" to 2L, "1" to 1L), log.read(LogQuery()).entries.map { it.text to it.n })
    }

    @Test fun `forgets what is too old`() {
        log.add("app", "old"); log.flush()
        time += 3 * day
        log.add("app", "new"); log.flush()
        time += 4 * day + 1
        assertEquals(listOf("new"), read())
        log.tidy()
        assertEquals(1, files().size)
        time += 4 * day
        log.tidy()
        assertEquals("only the empty one with the number", listOf(0L), files().map { it.length() })
        log.add("app", "newer")
        assertEquals(listOf(3L), log.read(LogQuery()).entries.map { it.n })
        days = 1
        time += day + 1
        assertEquals(emptyList<String>(), read())
    }

    @Test fun `never gets bigger than allowed`() {
        for (i in 1..3000) {
            log.add("app", "$i ${"x".repeat(50)}")
            if (i % 7 == 0) log.flush()
        }
        assertEquals("3000", read().first().substringBefore(' '))
        assertTrue(files().sumOf { it.length() } in 50_000..80_000)
        val numbers = log.read(LogQuery(limit = 1000)).entries.map { it.n }
        assertEquals("without holes", (3000L downTo 3001L - numbers.size).toList(), numbers)
    }

    @Test fun `a flood of requests ends up as a number`() {
        open(2_000_000)
        time = time / 60_000 * 60_000
        repeat(Journal.PER_MINUTE + 40) { request("/$it") }
        log.add("website", "still told")
        assertEquals(Journal.PER_MINUTE + 1, read().size)
        time += 60_000
        request("/next")
        assertEquals(listOf("/next", "40 more requests in this minute, which aren't listed.", "still told"), read().take(3))
        time += 60_000
        assertEquals("/next", read().first())
    }

    @Test fun `deleting it keeps the numbers going`() {
        log.add("app", "1"); log.add("app", "2")
        log.clear()
        assertEquals("what was never written is gone too", emptyList<String>(), read())
        log.add("app", "a"); log.flush()
        log.clear()
        open()
        log.add("app", "b")
        assertEquals(listOf("b" to 2L), log.read(LogQuery()).entries.map { it.text to it.n })
    }

    @Test fun `with 0 days, there is none`() {
        request("/before"); log.flush()
        days = 0
        request("/a")
        log.tidy()
        assertEquals(emptyList<String>(), read())
        assertEquals(0L, files().sumOf { it.length() })
        days = 7
        assertEquals(emptyList<String>(), read())
        request("/b")
        assertEquals(listOf("/b"), read())
    }

    @Test fun `a removed website doesn't come back`() {
        request("/a"); log.flush()
        log.close()
        request("/late"); log.flush(); log.tidy()
        assertFalse(dir.exists())
        assertEquals(emptyList<String>(), read())
    }

    @Test fun `leaves out what a terminal would act on`() {
        log.add("website", "v1\u001b[2J\u0007 is\nlive")
        assertEquals(listOf("v1[2J is\nlive"), read())
    }
}
