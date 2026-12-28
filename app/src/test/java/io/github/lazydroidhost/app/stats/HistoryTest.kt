package io.github.lazydroidhost.app.stats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime

class HistoryTest {
    @get:Rule val temp = TemporaryFolder()
    private val zone = ZoneId.of("Europe/Berlin")
    private var time = ZonedDateTime.of(2026, 3, 10, 12, 30, 0, 0, zone)
    private lateinit var history: History<Traffic>
    private val dir get() = File(temp.root, "stats")

    @Before fun open() {
        history = History(dir, Traffic.serializer(), ::Traffic, { zone }, { time.toInstant().toEpochMilli() })
    }

    /** Like a new start of the app. */
    private fun reopen() {
        history.save()
        open()
    }

    private fun visit(count: Int = 1) = repeat(count) { history.record { it.requests++; it.visitors.add(it.requests shl 40) } }
    private fun read(range: StatsRange) = history.read(range).map { it.tally.requests }
    private fun files() = dir.list().orEmpty().sorted()

    @Test fun `an empty history has all its slices`() {
        assertEquals(listOf(24, 7, 30, 12), StatsRange.entries.map { read(it).size })
        assertTrue(files().isEmpty())
    }

    @Test fun `the last 24 hours reach into yesterday, also after a restart`() {
        visit(2)
        time = time.plusHours(5)
        visit(3)
        time = time.plusHours(10)
        assertEquals(5, read(StatsRange.DAY).sum())
        visit()
        assertEquals(6, read(StatsRange.DAY).sum())
        reopen()
        assertEquals(6, read(StatsRange.DAY).sum())
        assertEquals(1, read(StatsRange.DAY).last())
        time = time.plusHours(9)
        assertEquals("the first two are 24 hours old", 4, read(StatsRange.DAY).sum())
        assertEquals(listOf(5L, 1L), read(StatsRange.WEEK).takeLast(2))
        val slices = history.read(StatsRange.DAY)
        assertEquals(time.withMinute(0).toInstant().toEpochMilli(), slices.last().start)
        assertEquals(23 * 3_600_000L, slices.last().start - slices.first().start)
    }

    @Test fun `days with 23 or 25 hours lose nothing`() {
        for (change in listOf(ZonedDateTime.of(2026, 3, 28, 0, 0, 0, 0, zone), ZonedDateTime.of(2026, 10, 24, 0, 0, 0, 0, zone))) {
            time = change
            repeat(48) {
                visit()
                time = time.plusHours(1)
            }
            time = time.minusHours(1)
            assertEquals(48, read(StatsRange.WEEK).sum())
            history.clear()
        }
    }

    @Test fun `a year keeps everything in a few files`() {
        var total = 0L
        repeat(400) { day ->
            visit(1 + day % 3)
            total += 1 + day % 3
            if (day % 50 == 0) reopen()
            time = time.plusDays(1)
        }
        time = time.minusDays(1)
        val year = history.read(StatsRange.YEAR)
        assertEquals(12, year.size)
        assertEquals(1, java.time.Instant.ofEpochMilli(year.first().start).atZone(zone).dayOfMonth)
        // 12 months: from the first of the oldest month until today.
        val first = java.time.LocalDate.of(2026, 5, 1)
        val expected = (0L until 400).filter { java.time.LocalDate.of(2026, 3, 10).plusDays(it) >= first }.sumOf { 1 + it % 3 }
        assertEquals(expected, year.sumOf { it.tally.requests })
        assertEquals(30, read(StatsRange.MONTH).count { it > 0 })
        history.save()
        assertTrue("${files()}", files().size <= 62 + 12)
        assertTrue(total > expected)
        reopen()
        assertEquals(expected, read(StatsRange.YEAR).sum())
    }

    @Test fun `a crash between two files counts no day twice`() {
        visit(5)
        history.save()
        val day = File(dir, "2026-03-10.json").readText()
        time = time.plusDays(70)
        visit()
        assertEquals(listOf("2026-03.json"), files())
        File(dir, "2026-03-10.json").writeText(day)
        assertEquals(6, read(StatsRange.YEAR).sum())
        time = time.plusDays(1)
        visit()
        assertEquals(7, read(StatsRange.YEAR).sum())
        assertFalse(File(dir, "2026-03-10.json").exists())
    }

    @Test fun `damaged files don't stop anything`() {
        visit()
        history.save()
        File(dir, "2026-03-10.json").writeText("{")
        File(dir, "notes.txt").writeText("x")
        open()
        visit()
        assertEquals(1, read(StatsRange.WEEK).sum())
    }

    @Test fun `starts from zero after clearing`() {
        visit(3)
        history.save()
        history.clear()
        assertEquals(0, read(StatsRange.YEAR).sum())
        visit()
        reopen()
        assertEquals(1, read(StatsRange.YEAR).sum())
    }
}
