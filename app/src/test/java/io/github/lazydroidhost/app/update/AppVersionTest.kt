package io.github.lazydroidhost.app.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppVersionTest {
    private fun version(text: String) = requireNotNull(AppVersion.parse(text)) { text }

    @Test fun `orders versions`() {
        val sorted = listOf(
            "0.1.0-1", "0.1.0-alpha", "0.1.0-beta", "v0.1.0-beta.1", "0.1.0-beta.9", "v0.1.0-beta.10", "0.1.0-dev-debug",
            "0.1.0", "v0.1.1-beta.1", "0.1.1", "0.2.0", "0.10.0", "1.0.0",
        ).map(::version)
        assertEquals(sorted, sorted.shuffled().sorted())
        assertEquals(0, version("v1.2.3").compareTo(version("1.2.3")))
        assertEquals(0, version("1.0.0-beta.1").compareTo(version("v1.0.0-beta.1")))
    }

    @Test fun `knows test versions`() {
        assertTrue(version("0.1.0-beta.9").isTest)
        assertFalse(version("v0.1.0").isTest)
    }

    @Test fun `ignores other tags`() {
        listOf("", "v1", "1.2", "1.2.3.4", "1.2.3-", "1.2.3-a..b", "nightly", "1.2.99999999999").forEach { assertNull(it, AppVersion.parse(it)) }
    }
}
