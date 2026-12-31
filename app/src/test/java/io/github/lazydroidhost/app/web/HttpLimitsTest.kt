package io.github.lazydroidhost.app.web

import io.github.lazydroidhost.app.tls.TlsMaterial
import io.ktor.http.HttpMethod
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.request.httpMethod
import io.ktor.server.request.receiveChannel
import io.ktor.server.request.uri
import io.ktor.server.response.respondText
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.KeyStore
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import kotlin.concurrent.thread

/** How much one visitor can ask of the phone, tried with real connections. */
class HttpLimitsTest {
    @get:Rule val temp = TemporaryFolder()
    private val material = TlsMaterial.selfSigned(listOf("127.0.0.1"))
    private val servers = mutableListOf<HttpServer>()
    private val programs = mutableListOf<ServerSocket>()

    /** What got as far as the server. */
    private val seen = CopyOnWriteArrayList<String>()

    private val trusting = SSLContext.getInstance("TLS").apply {
        val store = KeyStore.getInstance("PKCS12").apply { load(null, null); setCertificateEntry("phone", material.leaf) }
        init(null, TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store) }.trustManagers, null)
    }

    /** Answers with the path, and with the number and the sum of the bytes in the body. */
    private inner class Counter(maxConnections: Int = 128) : HttpServer(maxConnections = maxConnections) {
        override fun Application.module() {
            intercept(ApplicationCallPipeline.Call) {
                seen += call.request.uri
                val body = call.receiveChannel()
                val buffer = ByteArray(8 * 1024)
                var count = 0
                var sum = 0L
                // Ktor only ends the body of a GET that asks for an upgrade once it has the answer.
                while (call.request.httpMethod == HttpMethod.Post) {
                    val read = body.readAvailable(buffer)
                    if (read < 0) break
                    count += read
                    for (i in 0 until read) sum += buffer[i]
                }
                call.respondText("${call.request.uri} $count $sum")
            }
        }
    }

    @After fun stop() {
        servers.forEach { it.stop() }
        programs.forEach { it.close() }
    }

    private fun <T : HttpServer> open(server: T): T = server.also { servers += it; it.start(0, "127.0.0.1", inner = true); it.startHttps(0, material) }
    private fun plain(server: HttpServer) = Socket("127.0.0.1", runBlocking { server.port() }).also { it.soTimeout = 5_000 }
    private fun encrypted(server: HttpServer): Socket = trusting.socketFactory.createSocket("127.0.0.1", server.httpsPort).also { it.soTimeout = 5_000 }
    private fun bothWays(server: HttpServer) = listOf<() -> Socket>({ plain(server) }, { encrypted(server) })

    private fun Socket.say(text: String) = getOutputStream().run { write(text.toByteArray(Charsets.ISO_8859_1)); flush() }

    private fun InputStream.head(): String {
        val text = StringBuilder()
        while (!text.endsWith("\r\n\r\n")) text.append(read().also { check(it >= 0) { "cut off after $text" } }.toChar())
        return text.toString()
    }

    /** One answer with a length, as "status body". The connection stays open. */
    private fun Socket.answer(): String {
        val head = getInputStream().head()
        val length = Regex("(?i)content-length: (\\d+)").find(head)!!.groupValues[1].toInt()
        return head.split(' ')[1] + " " + String(ByteArray(length).also { DataInputStream(getInputStream()).readFully(it) })
    }

    /** All that comes until the connection ends. If it doesn't end, that's a SocketTimeoutException. */
    private fun Socket.rest(): String {
        val all = ByteArrayOutputStream()
        try {
            getInputStream().copyTo(all)
        } catch (e: SocketTimeoutException) {
            throw e
        } catch (_: java.io.IOException) {
            // Cut off, because the server hasn't read everything.
        }
        return all.toString("ISO-8859-1")
    }

    /** A request whose first line and headers have exactly [size] bytes, in lines of a normal length. */
    private fun request(size: Int, path: String = "/big"): String {
        val start = "GET $path HTTP/1.1\r\nHost: phone\r\n"
        val end = "\r\n"
        val text = StringBuilder(start)
        while (true) {
            val left = size - text.length - end.length
            if (left == 0) break
            // Never leaves less than a header needs.
            val line = if (left <= 1_000) left else minOf(1_000, left - 100)
            text.append("X-A: ").append("a".repeat(line - 7)).append("\r\n")
        }
        return text.append(end).toString().also { check(it.length == size) }
    }

    /** Sends [first] and then a second request that is far too big. It must not get to the server. */
    private fun assertStopsSecond(socket: Socket, first: String, expected: Regex) = socket.use {
        // The server may end the connection before everything is sent.
        val sending = thread { runCatching { it.say(first); Thread.sleep(200); it.say(request(1_000_000, "/second")) } }
        val answers = it.rest()
        sending.join(5_000)
        assertTrue(answers, expected.containsMatchIn(answers))
        assertEquals(answers, 1, Regex("HTTP/1\\.\\d \\d{3} ").findAll(answers).count())
        assertFalse("$seen", "/second" in seen)
    }

    @Test fun `refuses a request with too many headers, and goes on with others`() {
        val server = open(Counter())
        for (connect in bothWays(server)) {
            seen.clear()
            // One byte too many, so that nothing is left unread, which could cut off the answer.
            connect().use {
                it.say(request(RequestGuard.MAX_HEADER_BYTES + 1))
                assertTrue(it.rest().startsWith("HTTP/1.1 431 "))
            }
            assertEquals(emptyList<String>(), seen)
            connect().use {
                it.say(request(RequestGuard.MAX_HEADER_BYTES))
                assertEquals("200 /big 0 0", it.answer())
            }
        }
    }

    @Test fun `headers without an end don't stay in memory`() {
        val server = open(Counter())
        for (connect in bothWays(server)) connect().use { socket ->
            val sent = runCatching { repeat(20_000) { socket.say("X-A: " + "a".repeat(1_000) + "\r\n") } }
            assertTrue("the server should end the connection", sent.isFailure && sent.exceptionOrNull() !is SocketTimeoutException)
        }
        assertEquals(emptyList<String>(), seen)
    }

    @Test fun `the limit is for each request, not for the connection`() {
        for (connect in bothWays(open(Counter()))) connect().use {
            repeat(4) { n ->
                it.say(request(40_000, "/$n"))
                assertEquals("200 /$n 0 0", it.answer())
            }
            // Also when they come all at once.
            it.say(request(40_000, "/a") + request(40_000, "/b"))
            assertEquals("200 /a 0 0", it.answer())
            assertEquals("200 /b 0 0", it.answer())
        }
    }

    @Test fun `a later request with too many headers ends the connection`() {
        val server = open(Counter())
        for (connect in bothWays(server)) assertStopsSecond(connect(), "GET /first HTTP/1.1\r\nHost: phone\r\n\r\n", Regex("/first 0 0$"))
    }

    @Test fun `a body can be larger than the limit for headers`() {
        val body = "b".repeat(300_000)
        val sum = body.length * 'b'.code.toLong()
        for (connect in bothWays(open(Counter()))) connect().use {
            it.say("POST /length HTTP/1.1\r\nHost: phone\r\nContent-Length: ${body.length}\r\n\r\n$body")
            assertEquals("200 /length 300000 $sum", it.answer())
            it.say("POST /chunks HTTP/1.1\r\nHost: phone\r\ntransfer-encoding: Chunked\r\n\r\n")
            body.chunked(70_000).forEach { chunk -> it.say("${chunk.length.toString(16)};note=1\r\n$chunk\r\n") }
            it.say("0\r\n\r\n")
            assertEquals("200 /chunks 300000 $sum", it.answer())
            it.say("GET /after HTTP/1.1\r\nHost: phone\r\n\r\n")
            assertEquals("the next request begins at the right place", "200 /after 0 0", it.answer())
        }
    }

    @Test fun `what comes after the last chunk has a limit too`() {
        val start = "POST / HTTP/1.1\r\nHost: phone\r\nTransfer-Encoding: chunked\r\n\r\n1\r\na\r\n0\r\n"
        val handedOn = ByteArrayOutputStream()
        fun forward(trailers: String) {
            handedOn.reset()
            RequestGuard.forwardRequests(ByteArrayInputStream((start + trailers).toByteArray()), handedOn, ByteArrayOutputStream(), 1_000)
        }
        val few = "X-A: 1\r\n\r\nGET /next HTTP/1.1\r\n\r\n"
        forward(few)
        assertEquals(start + few, handedOn.toString())
        forward("X-A: 1\r\n".repeat(200) + "\r\nGET /next HTTP/1.1\r\n\r\n")
        assertEquals(start, handedOn.toString())

        val server = open(Counter())
        for (connect in bothWays(server)) connect().use {
            runCatching { it.say(start + "X-A: 1\r\n".repeat(20_000) + "\r\nGET /second HTTP/1.1\r\nHost: phone\r\n\r\n") }
            it.rest()
            assertFalse("/second" in seen)
        }
    }

    @Test fun `ends the connection when nobody can say where the body ends`() {
        val next = "GET /next HTTP/1.1\r\n\r\n"
        for (length in listOf("Content-Length: 1\r\nContent-Length: 2", "Content-Length: 1, 2", "Content-Length: -1", "Content-Length: x", "Content-Length:")) {
            val head = "POST / HTTP/1.1\r\n$length\r\n\r\n"
            val handedOn = ByteArrayOutputStream()
            RequestGuard.forwardRequests(ByteArrayInputStream((head + next).toByteArray()), handedOn, ByteArrayOutputStream())
            assertEquals(head, handedOn.toString())
        }
        for (size in listOf("x", "-1", "", "1;a=\"b\"")) {
            val head = "POST / HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n"
            val handedOn = ByteArrayOutputStream()
            RequestGuard.forwardRequests(ByteArrayInputStream("$head$size\r\na\r\n0\r\n\r\n$next".toByteArray()), handedOn, ByteArrayOutputStream())
            assertEquals(head, handedOn.toString())
        }
    }

    @Test fun `nobody gets around the limit with an upgrade that doesn't happen`() {
        val server = open(Counter())
        val answer = Regex("/first 0 0$")
        for (connect in bothWays(server)) {
            // Not a real one: the header Connection doesn't mention it, or it isn't a GET.
            assertStopsSecond(connect(), "GET /first HTTP/1.1\r\nHost: phone\r\nUpgrade: x\r\n\r\n", answer)
            assertStopsSecond(connect(), "POST /first HTTP/1.1\r\nHost: phone\r\nUpgrade: x\r\nConnection: Upgrade\r\nContent-Length: 0\r\n\r\n", answer)
            // A real one, but the server doesn't do it.
            assertStopsSecond(connect(), "GET /first HTTP/1.1\r\nHost: phone\r\nUpgrade: websocket\r\nConnection: keep-alive, Upgrade\r\n\r\n", answer)
            assertStopsSecond(connect(), "GET /first HTTP/1.1\r\nHost: phone\r\nconnection: keep-alive\r\nUpgrade: websocket\r\nCONNECTION: upgrade\r\n\r\n", answer)
        }
    }

    @Test fun `nobody gets around the limit with a line break between quotes`() {
        val server = open(Counter())
        val first = "POST /first HTTP/1.1\r\nHost: phone\r\nTransfer-Encoding: chunked\r\n\r\n5;\"\n12345\r\n7fffffff\r\n\"\r\nabcde\r\n0\r\n\r\n"
        for (connect in bothWays(server)) connect().use {
            val sending = thread { runCatching { it.say(first); Thread.sleep(200); it.say(request(1_000_000, "/second")) } }
            it.rest()
            sending.join(5_000)
            assertFalse("$seen", "/second" in seen)
        }
    }

    @Test fun `the real servers end the connection after an upgrade that doesn't happen`() {
        File(temp.root, "index.html").writeText("welcome")
        val program = program { it.say("HTTP/1.1 403 Forbidden\r\nContent-Length: 2\r\n\r\nno") }
        val first = "GET / HTTP/1.1\r\nHost: phone\r\nUpgrade: websocket\r\nConnection: keep-alive, Upgrade\r\n\r\n"
        for (connect in bothWays(open(WebServer { SiteFiles(temp.root) }))) assertStopsSecond(connect(), first, Regex("^HTTP/1.1 200 .*welcome$", RegexOption.DOT_MATCHES_ALL))
        for (connect in bothWays(open(ProxyServer { program.localPort }))) assertStopsSecond(connect(), first, Regex("^HTTP/1.1 403 .*no$", RegexOption.DOT_MATCHES_ALL))
        assertEquals("the program only hears of the first one", 2, seen.size)
    }

    /** A program of a web app. It gets one request for each connection, and [act] answers. */
    private fun program(act: (Socket) -> Unit): ServerSocket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).also { program ->
        programs += program
        thread(isDaemon = true) {
            while (true) {
                val socket = runCatching { program.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    runCatching {
                        socket.use {
                            seen += it.getInputStream().head()
                            act(it)
                        }
                    }
                }
            }
        }
    }

    @Test fun `a WebSocket has no limit`() {
        val program = program {
            it.say("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n\r\n")
            it.getInputStream().copyTo(it.getOutputStream())
        }
        val server = open(ProxyServer { program.localPort })
        // No line breaks, and all kinds of bytes.
        val data = ByteArray(300_000) { (it % 251).toByte() }
        for (connect in bothWays(server)) connect().use {
            it.say("GET /live HTTP/1.1\r\nHost: phone\r\nConnection: keep-alive, Upgrade\r\nUpgrade: websocket\r\nX-Name: M\u00fcller\r\n\r\n")
            assertTrue(it.getInputStream().head().startsWith("HTTP/1.1 101 "))
            thread(isDaemon = true) { runCatching { it.getOutputStream().run { write(data); flush() } } }
            assertTrue(data.contentEquals(ByteArray(data.size).also { got -> DataInputStream(it.getInputStream()).readFully(got) }))
        }
        assertEquals(2, seen.size)
        for (head in seen) assertTrue(head, head.contains("Upgrade: websocket\r\n") && head.contains("Connection: Upgrade\r\n"))
    }

    @Test fun `only takes so many connections at the same time`() {
        val server = Counter(maxConnections = 3).also { servers += it; it.start(0, "127.0.0.1") }
        fun Socket.works() = runCatching { say("GET / HTTP/1.1\r\nHost: phone\r\n\r\n"); answer() }.getOrNull() == "200 / 0 0"
        val open = List(3) { plain(server).also { assertTrue(it.works()) } }
        plain(server).use { assertEquals("one too many", "", it.rest()) }
        assertTrue("the others go on", open.all { it.works() })
        open[0].close()
        // The server hears of it a moment later.
        val next = generateSequence { plain(server) }.take(100).firstOrNull { it.works().also { works -> if (!works) { it.close(); Thread.sleep(20) } } }
        assertTrue("there is room again", next != null)
        plain(server).use { assertEquals("but only for one", "", it.rest()) }
        (open + next!!).forEach { it.close() }
    }
}
