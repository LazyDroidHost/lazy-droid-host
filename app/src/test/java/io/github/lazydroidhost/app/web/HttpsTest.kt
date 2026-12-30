package io.github.lazydroidhost.app.web

import io.github.lazydroidhost.app.stats.CpuMeter
import io.github.lazydroidhost.app.stats.Hit
import io.github.lazydroidhost.app.tls.TlsMaterial
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyStore
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.TrustManagerFactory
import kotlin.concurrent.thread

/** Real encrypted connections, through the real servers. */
class HttpsTest {
    @get:Rule val temp = TemporaryFolder()
    private val material = TlsMaterial.selfSigned(listOf("127.0.0.1"))
    private val hits = CopyOnWriteArrayList<Hit>()
    private val visitors = CopyOnWriteArrayList<String>()
    private val servers = mutableListOf<HttpServer>()
    private val program = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val got = CopyOnWriteArrayList<String>()

    private val watch = object : Watch {
        override val meter = CpuMeter { 0 }
        override val counting = true
        override fun visitor(address: String): Long { visitors += address; return 1 }
        override fun add(hit: Hit) { hits += hit }
    }

    private val trusting = SSLContext.getInstance("TLS").apply {
        val store = KeyStore.getInstance("PKCS12").apply { load(null, null); setCertificateEntry("phone", material.leaf) }
        init(null, TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store) }.trustManagers, null)
    }

    @Before fun start() {
        thread(isDaemon = true) {
            while (true) {
                val socket = runCatching { program.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    socket.use {
                        got += it.getInputStream().head()
                        it.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: 5\r\n\r\nhello".toByteArray())
                    }
                }
            }
        }
    }

    @After fun stop() {
        servers.forEach { it.stop() }
        program.close()
    }

    private fun <T : HttpServer> open(server: T): T = server.also { servers += it; it.start(0, "127.0.0.1", inner = true); it.startHttps(0, material) }
    private fun website() = temp.newFolder().let { folder ->
        File(folder, "index.html").writeText("welcome")
        File(folder, "big.bin").writeBytes(ByteArray(3_000_000) { (it % 251).toByte() })
        open(WebServer(watch) { SiteFiles(folder) })
    }

    private fun InputStream.head(): String {
        val text = StringBuilder()
        while (!text.endsWith("\r\n\r\n")) text.append(read().also { check(it >= 0) { "cut off after $text" } }.toChar())
        return text.toString()
    }

    private fun Socket.ask(path: String = "/", more: String = ""): ByteArray = use {
        it.soTimeout = 10_000
        it.getOutputStream().write("GET $path HTTP/1.1\r\nHost: phone\r\nUser-Agent: Mozilla/5.0\r\n${more}Connection: close\r\n\r\n".toByteArray())
        it.getInputStream().readBytes()
    }

    private fun encrypted(server: HttpServer) = trusting.socketFactory.createSocket("127.0.0.1", server.httpsPort)
    private fun plain(server: HttpServer) = Socket("127.0.0.1", runBlocking { server.port() })
    private fun waitFor(done: () -> Boolean) { repeat(200) { if (done()) return; Thread.sleep(20) }; error("It never happened") }

    @Test fun `serves a website with and without encryption at the same time`() {
        val server = website()
        assertTrue(server.servesHttps)
        assertTrue(encrypted(server).ask().decodeToString().endsWith("welcome"))
        assertTrue(plain(server).ask().decodeToString().endsWith("welcome"))
        val big = encrypted(server).ask("/big.bin")
        assertEquals(3_000_000, big.size - big.decodeToString().substringBefore("\r\n\r\n").length - 4)
    }

    @Test fun `answers several requests on one connection`() {
        encrypted(website()).use { socket ->
            socket.soTimeout = 10_000
            repeat(3) {
                socket.getOutputStream().write("GET / HTTP/1.1\r\nHost: phone\r\n\r\n".toByteArray())
                assertTrue(socket.getInputStream().head().startsWith("HTTP/1.1 200"))
                assertEquals("welcome", String(ByteArray(7) { socket.getInputStream().read().toByte() }))
            }
        }
    }

    @Test fun `a browser that doesn't know the certificate doesn't connect`() {
        val server = website()
        assertThrows(SSLHandshakeException::class.java) { SSLContext.getDefault().socketFactory.createSocket("127.0.0.1", server.httpsPort).ask() }
        assertTrue("the next one still can", encrypted(server).ask().decodeToString().endsWith("welcome"))
    }

    /** All of it ends at 127.0.0.1, as a tunnel does. But only what a tunnel says about its visitors is true. */
    @Test fun `nobody can pass for a visitor of the tunnel over HTTPS`() {
        val server = website()
        val made = "CF-Connecting-IP: 203.0.113.9\r\nCF-IPCountry: PH\r\n"
        encrypted(server).ask(more = made)
        waitFor { hits.size == 1 }
        assertEquals(listOf("127.0.0.1"), visitors)
        assertNull(hits[0].country)
        plain(server).ask(more = made)
        waitFor { hits.size == 2 }
        assertEquals("203.0.113.9", visitors[1])
        assertEquals("PH", hits[1].country)
    }

    @Test fun `a page over HTTPS asks for the rest over HTTPS, whatever somebody makes up`() {
        val server = website()
        val asks = "Content-Security-Policy: upgrade-insecure-requests\r\n"
        assertTrue(encrypted(server).ask(more = "X-Forwarded-Proto: http\r\n").decodeToString().contains(asks))
        assertFalse(plain(server).ask().decodeToString().contains("upgrade-insecure-requests"))
    }

    @Test fun `a web app hears who it was and that it was encrypted, but nothing made up`() {
        val server = open(ProxyServer(watch) { program.localPort })
        val made = "Cf-Access-Authenticated-User-Email: boss@example.com\r\nX-Forwarded-For: 203.0.113.9\r\nX-Forwarded-Proto: http\r\n"
        assertTrue(encrypted(server).ask(more = made).decodeToString().endsWith("hello"))
        val head = got.single()
        assertFalse(head, head.contains("boss@example.com") || head.contains("203.0.113.9"))
        assertTrue(head, head.contains("X-Forwarded-Proto: https\r\n") && head.contains("X-Forwarded-For: 127.0.0.1\r\n"))
        plain(server).ask(more = made)
        assertTrue(got.last().contains("boss@example.com"))
    }

    @Test fun `a port that is taken leaves the rest running`() {
        val taken = ServerSocket(0)
        val server = WebServer(watch) { SiteFiles(temp.root) }.also { servers += it }
        File(temp.root, "index.html").writeText("welcome")
        server.start(0, "127.0.0.1", inner = true)
        assertThrows(java.io.IOException::class.java) { server.startHttps(taken.localPort, material) }
        assertFalse(server.servesHttps)
        assertTrue(plain(server).ask().decodeToString().endsWith("welcome"))
        taken.close()
        server.startHttps(taken.localPort, material)
        assertTrue(encrypted(server).ask().decodeToString().endsWith("welcome"))
    }

    @Test fun `closes everything when it stops`() {
        val server = website()
        val port = server.httpsPort
        val socket = encrypted(server)
        socket.soTimeout = 10_000
        socket.getOutputStream().write("GET / HTTP/1.1\r\nHost: phone\r\n\r\n".toByteArray())
        socket.getInputStream().head()
        server.stop()
        ServerSocket(port).close()
        // Closed properly or cut off, but not left waiting, which would be a SocketTimeoutException.
        val end = runCatching { socket.getInputStream().readBytes() }.exceptionOrNull()
        assertFalse("$end", end is java.net.SocketTimeoutException)
    }
}
