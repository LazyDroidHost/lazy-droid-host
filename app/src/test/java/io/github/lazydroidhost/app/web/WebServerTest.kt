package io.github.lazydroidhost.app.web

import io.github.lazydroidhost.app.stats.CpuMeter
import io.github.lazydroidhost.app.stats.Hit
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.lang.management.ManagementFactory
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.TimeUnit

/** Real requests against the real server, on a free port. */
class WebServerTest {
    @get:Rule val temp = TemporaryFolder()
    private lateinit var site: File
    private lateinit var server: WebServer
    private var port = 0

    @Before fun start() {
        site = newSite("one")
        server = WebServer { SiteFiles(site) }
        server.start(0, "127.0.0.1")
        port = runBlocking { server.port() }
    }

    @After fun stop() = server.stop()

    private fun newSite(name: String) = temp.newFolder(name).also { root ->
        File(root, "index.html").writeText("home $name")
        File(root, "404.html").writeText("lost $name")
        File(root, "digits.txt").writeText("0123456789")
        File(root, "guide").mkdir()
        File(root, "guide/index.html").writeText("guide")
    }

    private fun request(path: String, method: String = "GET", vararg headers: Pair<String, String>) =
        (URI("http://127.0.0.1:$port$path").toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = method
            instanceFollowRedirects = false
            headers.forEach { (name, value) -> setRequestProperty(name, value) }
        }

    private val HttpURLConnection.body get() = (errorStream ?: inputStream).bufferedReader().readText()

    @Test fun `serves a page that browsers check on every visit`() {
        val home = request("/")
        assertEquals(200, home.responseCode)
        assertEquals("home one", home.body)
        assertEquals("text/html; charset=UTF-8", home.contentType)
        assertEquals("no-cache", home.getHeaderField("Cache-Control"))
        assertEquals("nosniff", home.getHeaderField("X-Content-Type-Options"))
    }

    @Test fun `answers 304 when nothing changed`() {
        val etag = request("/").getHeaderField("ETag")
        assertEquals(304, request("/", headers = arrayOf("If-None-Match" to etag)).responseCode)
        assertEquals(200, request("/", headers = arrayOf("If-None-Match" to "\"other\"")).responseCode)
    }

    @Test fun `sends part of a file`() {
        val part = request("/digits.txt", headers = arrayOf("Range" to "bytes=2-5"))
        assertEquals(206, part.responseCode)
        assertEquals("2345", part.body)
        assertEquals("bytes 2-5/10", part.getHeaderField("Content-Range"))
    }

    @Test fun `answers 404 with the site's own page`() {
        val lost = request("/nope", headers = arrayOf("Range" to "bytes=0-1"))
        assertEquals(404, lost.responseCode)
        assertEquals("lost one", lost.body)
        assertEquals(404, request("/..%2f..%2fetc%2fhosts").responseCode)
    }

    @Test fun `sends the whole 404 page every time, however big it is`() {
        val page = File(site, "404.html").apply { writeText("lost ".repeat(100_000)) }
        val etag = "\"${page.lastModified().toString(16)}-${page.length().toString(16)}\""
        for (header in listOf("Accept" to "*/*", "Range" to "bytes=0-1", "Range" to "bytes=9999999-", "If-None-Match" to etag)) {
            val lost = request("/nope", headers = arrayOf(header))
            assertEquals("$header", 404, lost.responseCode)
            assertEquals("$header", page.length().toString(), lost.getHeaderField("Content-Length"))
            assertEquals("$header", "text/html; charset=UTF-8", lost.contentType)
            assertNull("$header", lost.getHeaderField("ETag"))
            assertNull("$header", lost.getHeaderField("Content-Range"))
            assertEquals("$header", page.readText(), lost.body)
        }
        val head = request("/nope", "HEAD")
        assertEquals(listOf(404, page.length().toString(), ""), listOf(head.responseCode, head.getHeaderField("Content-Length"), head.errorStream?.reader()?.readText().orEmpty()))
    }

    @Test fun `redirects to the folder and keeps the query`() {
        val redirect = request("/guide?page=2")
        assertEquals(307, redirect.responseCode)
        assertEquals("/guide/?page=2", redirect.getHeaderField("Location"))
    }

    @Test fun `answers HEAD without a body and refuses to be written to`() {
        val head = request("/digits.txt", "HEAD")
        assertEquals(200, head.responseCode)
        assertEquals("10", head.getHeaderField("Content-Length"))
        assertEquals("", head.body)
        val post = request("/", "POST")
        assertEquals(405, post.responseCode)
        assertEquals("GET, HEAD", post.getHeaderField("Allow"))
    }

    @Test fun `protects every website a little`() {
        listOf("/", "/nope", "/guide").forEach {
            assertEquals(it, "SAMEORIGIN", request(it).getHeaderField("X-Frame-Options"))
            assertEquals(it, "strict-origin-when-cross-origin", request(it).getHeaderField("Referrer-Policy"))
        }
    }

    @Test fun `sends the headers that the website asks for, with every answer`() {
        site = newSite("two").also {
            File(it, "_headers").writeText("/*\n  X-Frame-Options: DENY\n  Content-Security-Policy: default-src 'self'\n  Cache-Control: max-age=60\n")
        }
        val etag = request("/").getHeaderField("ETag")
        val answers = listOf(
            200 to request("/"), 304 to request("/", headers = arrayOf("If-None-Match" to etag)), 206 to request("/digits.txt", headers = arrayOf("Range" to "bytes=2-5")),
            200 to request("/", "HEAD"), 404 to request("/nope"), 307 to request("/guide"), 405 to request("/", "POST"),
        )
        for ((status, answer) in answers) {
            assertEquals(status, answer.responseCode)
            // One of each: with two different ones, browsers do something else than either of them says.
            assertEquals("$status", listOf("DENY"), answer.headerFields["X-Frame-Options"])
            assertEquals("$status", listOf("default-src 'self'"), answer.headerFields["Content-Security-Policy"])
            assertEquals("$status", listOf(if (status < 300 || status == 304) "max-age=60" else "no-cache"), answer.headerFields["Cache-Control"])
        }
        assertEquals("lost two", request("/_headers").also { assertEquals(404, it.responseCode) }.body)
    }

    @Test fun `asks for HTTPS only if the visitor came that way`() {
        fun policy(vararg headers: Pair<String, String>) = request("/", headers = headers).headerFields["Content-Security-Policy"]
        assertNull("in the browser of the phone", policy())
        assertEquals(listOf("upgrade-insecure-requests"), policy("X-Forwarded-Proto" to "https"))
        assertNull(policy("X-Forwarded-Proto" to "http"))
    }

    @Test fun `nobody remembers for long what a single-page app says about an unknown address`() {
        File(site, "_headers").writeText("/*\n  Cache-Control: max-age=60")
        val app = WebServer { SiteFiles(site, singlePageApp = true) }
        app.start(0, "127.0.0.1")
        try {
            port = runBlocking { app.port() }
            assertEquals("max-age=60", request("/").getHeaderField("Cache-Control"))
            assertEquals("no-cache", request("/user/42").getHeaderField("Cache-Control"))
        } finally {
            app.stop()
        }
    }

    @Test fun `a new version brings its own headers`() {
        File(site, "_headers").writeText("/*\n  X-One: 1")
        assertEquals("1", request("/").getHeaderField("X-One"))
        site = newSite("two")
        assertNull(request("/").getHeaderField("X-One"))
    }

    @Test fun `switches to another folder without a restart`() {
        val old = request("/").getHeaderField("ETag")
        site = newSite("two").also { File(it, "index.html").setLastModified(1_000) }
        val home = request("/", headers = arrayOf("If-None-Match" to old))
        assertEquals(200, home.responseCode)
        assertEquals("home two", home.body)
    }

    @Test fun `says so when the port is taken, and can start again after a stop`() {
        val second = WebServer { SiteFiles(site) }
        assertThrows(Exception::class.java) { second.start(port, "127.0.0.1") }
        server.stop()
        assertTrue(runCatching { request("/").responseCode }.isFailure)
        second.start(port, "127.0.0.1")
        assertEquals(200, request("/").responseCode)
        second.stop()
    }

    @Test fun `doesn't name the software it runs`() {
        assertNull(request("/").getHeaderField("Server"))
    }

    /** Collects what the server says about its requests. */
    private class Notes : Watch {
        val hits = java.util.concurrent.LinkedBlockingQueue<Hit>()
        override val meter = CpuMeter { ManagementFactory.getThreadMXBean().currentThreadCpuTime }
        override var counting = true
        override fun visitor(address: String): Long? = address.hashCode().toLong()
        override fun add(hit: Hit) { hits += hit }
        fun next(): Hit = hits.poll(5, TimeUnit.SECONDS)!!
    }

    private fun restart(notes: Notes) {
        server.stop()
        server = WebServer(notes) { SiteFiles(site) }
        server.start(0, "127.0.0.1")
        port = runBlocking { server.port() }
    }

    @Test fun `says what it answered, and to whom`() {
        val notes = Notes()
        restart(notes)
        val browser = "User-Agent" to "Mozilla/5.0 Firefox/140.0"
        val home = request("/?token=secret", "GET", browser, "CF-Connecting-IP" to "203.0.113.7", "CF-IPCountry" to "DE", "Referer" to "https://news.example.com/x")
        assertEquals("home one", home.body)
        notes.next().run {
            assertEquals(listOf("/", 200, 8L, true, false), listOf(path, status, bytes, page, bot))
            assertEquals("203.0.113.7".hashCode().toLong(), visitor)
            assertEquals("news.example.com" to "DE", referrer to country)
            assertTrue("$micros", micros in 1..5_000_000)
        }
        request("/", "GET", browser, "If-None-Match" to home.getHeaderField("ETag")).responseCode
        notes.next().run { assertEquals(listOf(304, 0L, true), listOf(status, bytes, page)) }
        request("/digits.txt", "GET", browser, "Range" to "bytes=2-4").body
        notes.next().run { assertEquals(listOf(206, 3L, false, null), listOf(status, bytes, page, visitor)) }
        request("/", "HEAD", browser).responseCode
        notes.next().run { assertEquals(listOf(200, 0L, false), listOf(status, bytes, page)) }
        // By hand, because Java's client leaves this header out.
        java.net.Socket("127.0.0.1", port).use {
            it.getOutputStream().write("GET / HTTP/1.1\r\nHost: x\r\nUser-Agent: Firefox\r\nSec-Purpose: prefetch;prerender\r\nConnection: close\r\n\r\n".toByteArray())
            it.getInputStream().readBytes()
        }
        assertEquals(false, notes.next().page)
        request("/nothing", "GET", browser).responseCode
        notes.next().run { assertEquals(listOf("/nothing", 404, 8L, false), listOf(path, status, bytes, page)) }
        request("/", "POST", browser).responseCode
        assertEquals(405, notes.next().status)
        request("/guide", "GET").responseCode
        notes.next().run { assertEquals(307 to false, status to page) }
        notes.counting = false
        request("/").body
        assertNull(notes.hits.poll(300, TimeUnit.MILLISECONDS))
    }

    @Test fun `counts the processor time of one website, not that of its neighbor`() {
        val quiet = Notes()
        restart(quiet)
        val other = Notes()
        val neighbor = WebServer(other) { SiteFiles(site) }
        neighbor.start(0, "127.0.0.1")
        try {
            File(site, "big.bin").writeBytes(ByteArray(2_000_000))
            val before = quiet.meter.millis
            val busy = runBlocking { neighbor.port() }
            repeat(100) { assertEquals(2_000_000, URI("http://127.0.0.1:$busy/big.bin").toURL().readBytes().size) }
            assertTrue("${other.meter.millis} ms", other.meter.millis > 10)
            assertTrue("${quiet.meter.millis - before} ms", quiet.meter.millis - before < 5)
        } finally {
            neighbor.stop()
        }
    }

    @Test fun `answers even if counting fails`() {
        server.stop()
        server = WebServer(object : Watch {
            override val meter = CpuMeter { 0 }
            override val counting = true
            override fun visitor(address: String) = throw IllegalStateException("broken")
            override fun add(hit: Hit) = throw IllegalStateException("broken")
        }) { SiteFiles(site) }
        server.start(0, "127.0.0.1")
        port = runBlocking { server.port() }
        repeat(3) { assertEquals("home one", request("/").body) }
    }
}
