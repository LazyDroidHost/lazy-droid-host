package io.github.lazydroidhost.app.stats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SenderTest {
    @Test fun `tells bots from browsers`() {
        listOf(
            "Mozilla/5.0 (Linux; Android 16; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Mobile Safari/537.36",
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15",
            "Mozilla/5.0 (Linux; Android 12; CUBOT X50) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0.0.0 Mobile Safari/537.36",
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0",
        ).forEach { assertFalse(it, Sender.isBot(it)) }
        listOf(
            null, " ", "curl/8.7.1", "Mozilla/5.0 (compatible; Googlebot/2.1; +http://www.google.com/bot.html)", "python-requests/2.32",
            "Go-http-client/2.0", "UptimeRobot/2.0", "facebookexternalhit/1.1",
        ).forEach { assertTrue("$it", Sender.isBot(it)) }
    }

    @Test fun `believes Cloudflare's headers only from the tunnel`() {
        assertEquals("203.0.113.7", Sender.address("127.0.0.1", "203.0.113.7"))
        assertEquals("127.0.0.1", Sender.address("127.0.0.1", null))
        assertEquals("192.0.2.9", Sender.address("192.0.2.9", "203.0.113.7"))
        assertEquals("DE", Sender.country("127.0.0.1", "DE"))
        assertNull(Sender.country("192.0.2.9", "DE"))
        for (odd in listOf(null, "XX", "T1", "de", "DEU")) assertNull(Sender.country("127.0.0.1", odd))
    }

    @Test fun `keeps the website that linked here, not the page`() {
        assertEquals("news.example.com", Sender.referrer("https://www.news.example.com/secret?q=me", "blog.example.com"))
        assertEquals("example.com", Sender.referrer("https://user:pass@Example.com:8443/", null))
        assertNull(Sender.referrer("https://blog.example.com/a", "blog.example.com:443"))
        for (odd in listOf(null, "", "/a", "android-app://x", "https://<b>.com/", "http://" + "a".repeat(120) + ".com")) {
            assertNull(odd, Sender.referrer(odd, "blog.example.com"))
        }
    }

    @Test fun `a path has only plain characters`() {
        assertEquals("/a%20b?[31m?", Sender.path("/a%20b\u001b[31mé"))
        assertEquals(200, Sender.path("/" + "a".repeat(5000)).length)
    }
}
