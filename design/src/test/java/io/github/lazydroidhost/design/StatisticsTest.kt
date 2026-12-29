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
        val places = Places()
        fun sides(vararg heights: Int) = places.apply { find(heights.toList(), List(heights.size) { null }, 10) }.sides
        assertArrayEquals(intArrayOf(0, 1, 1, 0), sides(300, 100, 250, 50))
        // The first card grew, and nothing jumps across.
        assertArrayEquals(intArrayOf(0, 1, 1, 0), sides(900, 100, 250, 50))
        assertArrayEquals(intArrayOf(0, 1, 1, 1, 1), sides(900, 100, 250, 50, 50))
    }

    @Test fun `a list goes from left to right, whatever the heights are`() {
        val places = Places()
        val spots = listOf(Spot.WHOLE, Spot.ROW, Spot.ROW, Spot.ROW, Spot.ROW, Spot.ROW, Spot.WHOLE)
        assertEquals(850, places.find(listOf(100, 300, 50, 200, 250, 100, 60), spots, 10))
        assertArrayEquals(intArrayOf(0, 0, 1, 0, 1, 0, 0), places.sides)
        // Both of a row start at the same height, below the higher one of the row before.
        assertArrayEquals(intArrayOf(0, 110, 110, 420, 420, 680, 790), places.tops)
    }

    @Test fun `what is empty takes no gap`() {
        val places = Places()
        assertEquals(150, places.find(listOf(0, 100, 0, 40), List(4) { Spot.WHOLE }, 10))
        assertArrayEquals(intArrayOf(0, 0, 110, 110), places.tops)
        assertEquals(0, places.find(listOf(0), listOf(null), 10))
    }
}
