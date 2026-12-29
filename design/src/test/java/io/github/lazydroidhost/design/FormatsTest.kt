package io.github.lazydroidhost.design

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId

class FormatsTest {
    @Test fun `writes numbers as people read them`() {
        assertEquals(listOf("0", "9,999", "10K", "12.9K", "150K", "3.4M"), listOf(0L, 9_999, 10_000, 12_900, 150_000, 3_400_000).map(::count))
        assertEquals(listOf("999 B", "1 kB", "3.4 MB", "183 MB", "1.5 GB"), listOf(999L, 1_000, 3_400_000, 183_000_000, 1_500_000_000).map(::bytes))
        assertEquals(listOf("0%", "<0.1%", "2.5%", "42%"), listOf(0.0, 0.01, 2.5, 42.4).map(::percent))
        assertEquals(listOf("\u2013", "<1 ms", "12 ms", "1.5 s"), listOf(null, 0.4, 12.2, 1_500.0).map(::millis))
        assertEquals(listOf("0 visitors", "1 visitor", "2 visitors"), listOf(0L, 1, 2).map { many(it, "visitor") })
    }

    @Test fun `knows countries, and leaves everything else alone`() {
        assertEquals(listOf("Germany", "T1", "???"), listOf("DE", "T1", "???").map(::countryName))
        assertEquals("\uD83C\uDDE9\uD83C\uDDEA", flag("DE"))
        assertEquals(listOf(null, null, null), listOf("T1", "???", "").map(::flag))
    }

    @Test fun `an axis ends at a plain number, and people are whole`() {
        assertEquals(listOf(2.0, 2.0, 2.0, 4.0, 6.0, 8.0, 30.0, 200.0), listOf(0.0, 1.0, 2.0, 3.0, 5.0, 7.0, 21.0, 101.0).map { axisEnd(it, whole = true) })
        assertEquals(listOf(1.0, 0.5, 5.0, 20.0), listOf(0.0, 0.3, 4.2, 20.0).map { axisEnd(it, whole = false) })
    }

    @Test fun `names the time of a column`() {
        val zone = ZoneId.of("UTC")
        val time = 1_798_459_200_000 // 2026-12-28, 12:00
        assertEquals(listOf("12:00", "Mon", "Dec 28", "Dec"), Range.entries.map { it.nameOf(time, long = false, zone) })
        assertEquals(listOf("Mon, 12:00", "Mon, Dec 28", "Mon, Dec 28", "December 2026"), Range.entries.map { it.nameOf(time, long = true, zone) })
    }
}
