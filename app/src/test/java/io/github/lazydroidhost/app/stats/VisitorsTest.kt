package io.github.lazydroidhost.app.stats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class VisitorsTest {
    private val ids = VisitorIds(ByteArray(32) { 1 })

    @Test fun `the same visitor keeps the number for as long as the salt is the same`() {
        assertEquals(ids.of("203.0.113.7"), VisitorIds(ByteArray(32) { 1 }).of("203.0.113.7"))
        assertNotEquals(ids.of("203.0.113.7"), ids.of("203.0.113.8"))
        assertNotEquals(ids.of("203.0.113.7"), VisitorIds(ByteArray(32) { 2 }).of("203.0.113.7"))
    }

    @Test fun `one device with IPv6 is one visitor`() {
        assertEquals(ids.of("2001:db8:1:2::5"), ids.of("2001:db8:1:2:aaaa:bbbb:cccc:dddd"))
        assertNotEquals(ids.of("2001:db8:1:2::5"), ids.of("2001:db8:1:3::5"))
        assertNotNull(ids.of("fe80::1%wlan0"))
    }

    @Test fun `never looks up a name`() {
        for (text in listOf("", "example.com", "localhost", "abc", "1.2.3.4.example.com", "x:y", "1".repeat(60))) assertNull(text, ids.of(text))
    }

    @Test fun `counts different visitors`() {
        for (count in listOf(0, 1, 2, 10, 100, 1_000, 10_000, 200_000)) {
            val sketch = Sketch()
            repeat(3) { for (i in 0 until count) sketch.add(ids.of("10.${i shr 16}.${i shr 8 and 255}.${i and 255}")!!) }
            val allowed = if (count <= 10) 0 else maxOf(2, count / 20)
            assertTrue("$count became ${sketch.count()}", abs(sketch.count() - count) <= allowed)
            assertEquals(sketch.count(), Sketch.decode(sketch.encode()).count())
            assertTrue(sketch.encode().length < 5_500)
        }
    }

    @Test fun `whoever is in two sketches counts once`() {
        val monday = Sketch().apply { for (i in 1..20) add(ids.of("10.0.0.$i")!!) }
        val tuesday = Sketch().apply { for (i in 11..30) add(ids.of("10.0.0.$i")!!) }
        val both = Sketch().apply { add(monday); add(tuesday); add(Sketch()) }
        assertEquals(30, both.count())
        assertEquals(20, monday.count())
    }

    @Test fun `a damaged sketch counts as empty`() {
        for (text in listOf("%%%", "AA", "AAAA", "AQAA")) Sketch.decode(text).apply { count(); add(5); assertTrue(count() >= 1) }
    }
}
