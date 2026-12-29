package io.github.lazydroidhost.design

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class StatisticsTest {
    @Test fun `every request is counted in one kind of answer`() {
        val answers = Answers(Numbers(requests = 100, errors = 12), listOf(Counted("200", 80), Counted("304", 8), Counted("404", 7), Counted("410", 1), Counted("500", 4)))
        assertEquals(listOf(88L, 8L, 4L), listOf(answers.worked, answers.missing, answers.failed))
        assertEquals("404: 7, 410: 1, 500: 4", answers.codes)
    }

    @Test fun `cards fill the shorter side, and stay there`() {
        val sides = Sides()
        assertArrayEquals(intArrayOf(0, 1, 1, 0), sides.of(listOf(300, 100, 250, 50), List(4) { false }, 10))
        // The first card grew, and nothing jumps across.
        assertArrayEquals(intArrayOf(0, 1, 1, 0), sides.of(listOf(900, 100, 250, 50), List(4) { false }, 10))
        assertArrayEquals(intArrayOf(0, 1, 1, 1, 1), sides.of(listOf(900, 100, 250, 50, 50), List(5) { false }, 10))
        // One of the whole width comes first, so the next one starts on the left again.
        assertArrayEquals(intArrayOf(0, 0, 1), sides.of(listOf(50, 300, 100), listOf(true, false, false), 10))
    }
}
