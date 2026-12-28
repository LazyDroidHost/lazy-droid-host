package io.github.lazydroidhost.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class DurationTest {
    @Test fun `picks a readable unit`() {
        val minute = 60_000L
        assertEquals(
            listOf("1 minute", "1 minute", "59 minutes", "1 hour", "47 hours", "2 days"),
            listOf(-5L, 40_000L, 59 * minute, 119 * minute, 47 * 60 * minute, 71 * 60 * minute).map(::duration),
        )
    }
}
