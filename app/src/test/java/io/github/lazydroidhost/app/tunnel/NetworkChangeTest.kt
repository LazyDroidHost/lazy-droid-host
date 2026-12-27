package io.github.lazydroidhost.app.tunnel

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkChangeTest {
    @Test fun `a tunnel that still works is left alone`() {
        assertFalse(needsRestart(changedAt = 100, startedAt = 50, connected = true))
    }

    @Test fun `a tunnel that didn't come back is restarted`() {
        assertTrue(needsRestart(changedAt = 100, startedAt = 50, connected = false))
    }

    @Test fun `one started after the change gets the time to connect`() {
        assertFalse(needsRestart(changedAt = 100, startedAt = 110, connected = false))
    }

    @Test fun `one that waits for its next try starts right away`() {
        assertTrue(needsRestart(changedAt = 100, startedAt = null, connected = false))
    }
}
