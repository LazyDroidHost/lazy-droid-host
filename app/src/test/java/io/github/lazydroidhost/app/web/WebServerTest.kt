package io.github.lazydroidhost.app.web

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
import java.net.HttpURLConnection
import java.net.URI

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
}
