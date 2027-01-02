package io.github.lazydroidhost.app.web

import io.github.lazydroidhost.app.stats.CpuMeter
import io.github.lazydroidhost.app.stats.Hit
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Real requests, byte by byte, through the real server to a program that does what each test says. */
class ProxyServerTest {
    private val program = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val hits = CopyOnWriteArrayList<Hit>()
    private val got = CopyOnWriteArrayList<String>()
    @Volatile private var target: Int? = program.localPort
    /** Gets the head of the request, and the connection. */
    @Volatile private var act: (String, Socket) -> Unit = { _, socket -> socket.say("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: 5\r\n\r\nhello") }
    private lateinit var server: ProxyServer
    private var port = 0

    private val watch = object : Watch {
        override val meter = CpuMeter { 0 }
        override val counting = true
        override fun visitor(address: String) = address.hashCode().toLong()
        override fun add(hit: Hit) { hits += hit }
    }

    @Before fun start() {
        thread(isDaemon = true) {
            while (true) {
                val socket = runCatching { program.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { socket.use { runCatching { val head = it.getInputStream().head(); got += head; act(head, it) } } }
            }
        }
        server = ProxyServer(watch) { target }
        server.start(0, "127.0.0.1")
        port = runBlocking { server.port() }
    }

    @After fun stop() {
        server.stop()
        program.close()
    }

    /** The last of [count] requests. Each is counted right after the visitor has the answer, so wait for one before the next. */
    private fun hit(count: Int = 1): Hit {
        val end = System.nanoTime() + 5_000_000_000
        while (hits.size < count && System.nanoTime() < end) Thread.sleep(10)
        assertEquals(count, hits.size)
        return hits.last()
    }

    private fun Socket.say(text: String) = getOutputStream().run { write(text.toByteArray(Charsets.ISO_8859_1)); flush() }

    private fun InputStream.head(): String {
        val text = StringBuilder()
        while (!text.endsWith("\r\n\r\n")) text.append(read().also { check(it >= 0) { "cut off after $text" } }.toChar())
        return text.toString()
    }

    /** Sends [request] as it is, and returns everything that comes back. */
    private fun ask(request: String): String = Socket("127.0.0.1", port).use { socket ->
        socket.soTimeout = 10_000
        socket.say(request)
        socket.getInputStream().readBytes().toString(Charsets.ISO_8859_1)
    }

    private fun get(path: String, vararg headers: String) = ask("GET $path HTTP/1.1\r\nHost: app.example.com\r\nConnection: close\r\n${headers.joinToString("") { "$it\r\n" }}\r\n")

    @Test fun `hands on a request as it is`() {
        val answer = get("/a%2Fb/%7Ec?q=1+2&empty&x=%C3%A4&", "Cookie: a=b", "X-Own: 1", "Accept-Encoding: br")
        assertTrue(answer, answer.startsWith("HTTP/1.1 200") && answer.endsWith("hello"))
        val head = got.single()
        assertTrue(head, head.startsWith("GET /a%2Fb/%7Ec?q=1+2&empty&x=%C3%A4& HTTP/1.1\r\n"))
        for (line in listOf("Host: app.example.com", "Cookie: a=b", "X-Own: 1", "Accept-Encoding: br")) assertTrue(line, "$line\r\n" in head)
        assertEquals(1, Regex("(?i)connection:").findAll(head).count())
    }

    @Test fun `doesn't hand on what a visitor could make up, not even from the tunnel`() {
        get(
            "/", "Forwarded: for=192.0.2.66;host=evil.example.com", "X-Real-IP: 192.0.2.66", "true-client-ip: 192.0.2.66", "X-Forwarded-Host: evil.example.com",
            "CF-Connecting-IP: 192.0.2.7", "X-Forwarded-For: 192.0.2.7", "X-Forwarded-Proto: https",
        )
        val head = got.single()
        assertFalse(head, "192.0.2.66" in head || "evil" in head)
        assertFalse(head, Regex("(?im)^(forwarded|x-real-ip|true-client-ip):").containsMatchIn(head))
        for (line in listOf("X-Forwarded-Host: app.example.com", "CF-Connecting-IP: 192.0.2.7", "X-Forwarded-For: 192.0.2.7", "X-Forwarded-Proto: https")) {
            assertEquals("$line in $head", 1, Regex("(?i)\r\n${Regex.escape(line)}\r\n").findAll(head).count())
        }
        assertEquals(head, 1, Regex("(?i)x-forwarded-host:").findAll(head).count())
    }

    @Test fun `hands on the answer with all of its headers`() {
        act = { _, socket ->
            socket.say("HTTP/1.1 201 Created\r\nSet-Cookie: a=1\r\nSet-Cookie: b=2\r\nContent-Type: application/json\r\nKeep-Alive: 5\r\nX-Hop: 1\r\nConnection: X-Hop\r\nContent-Length: 2\r\n\r\n{}")
        }
        val answer = get("/")
        assertTrue(answer, answer.startsWith("HTTP/1.1 201 Created"))
        for (line in listOf("Set-Cookie: a=1", "Set-Cookie: b=2", "Content-Type: application/json", "Content-Length: 2")) assertEquals(line, 1, Regex("(?i)$line\r\n").findAll(answer).count())
        assertFalse("Keep-Alive" in answer || "X-Hop: 1" in answer)
    }

    @Test fun `hands on what is sent, with a length or without`() {
        val bodies = CopyOnWriteArrayList<String>()
        act = { head, socket ->
            val input = socket.getInputStream()
            bodies += if ("chunked" in head) buildString { while (!endsWith("0\r\n\r\n")) append(input.read().toChar()) } else String(CharArray(100_000) { input.read().toChar() })
            socket.say("HTTP/1.1 204 No Content\r\n\r\n")
        }
        val long = "x".repeat(100_000)
        assertTrue(ask("POST /up HTTP/1.1\r\nHost: a\r\nConnection: close\r\nContent-Length: 100000\r\n\r\n$long").startsWith("HTTP/1.1 204"))
        assertTrue(ask("PUT /up HTTP/1.1\r\nHost: a\r\nConnection: close\r\nTransfer-Encoding: chunked\r\n\r\n3\r\nabc\r\n2\r\nde\r\n0\r\n\r\n").startsWith("HTTP/1.1 204"))
        assertEquals(long, bodies[0])
        assertEquals("abcde", bodies[1].split("\r\n").filterIndexed { i, _ -> i % 2 == 1 }.joinToString(""))
        assertTrue("Content-Length: 100000" in got[0])
        assertFalse("Content-Length" in got[1])
    }

    /** Like the servers of Go and Node: only if the connection may stay open, they still read what they don't need. */
    @Test fun `a program can answer before it has read everything`() {
        act = { head, socket ->
            if ("connection: close" !in head.lowercase()) repeat(100_000) { socket.getInputStream().read() }
            socket.say("HTTP/1.1 403 Forbidden\r\nContent-Length: 2\r\n\r\nno")
        }
        repeat(20) {
            val answer = ask("POST /up HTTP/1.1\r\nHost: a\r\nConnection: close\r\nContent-Length: 100000\r\n\r\n${"x".repeat(100_000)}")
            assertTrue(answer, answer.startsWith("HTTP/1.1 403") && answer.endsWith("no"))
        }
    }

    /** It may leave the connection open, so the visitor must not have to wait until it closes. */
    @Test fun `an answer ends where it says, not with the connection`() {
        val done = CountDownLatch(1)
        for (rest in listOf("200 OK\r\nContent-Length: 2\r\n\r\nok", "200 OK\r\nTransfer-Encoding: chunked\r\n\r\n2\r\nok\r\n0\r\n\r\n", "204 No Content\r\n\r\n", "304 Not Modified\r\n\r\n")) {
            act = { _, socket -> socket.say("HTTP/1.1 $rest"); done.await(20, TimeUnit.SECONDS) }
            val answer = get("/") // It gives up after 10 seconds.
            assertTrue(answer, answer.startsWith("HTTP/1.1 ${rest.take(3)}"))
        }
        done.countDown()
    }

    @Test fun `passes on a stream of news at once`() {
        val seen = CountDownLatch(1)
        act = { _, socket ->
            socket.say("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nTransfer-Encoding: chunked\r\n\r\n7\r\ndata: 1\r\n")
            // The second one only follows once the first has arrived.
            assertTrue(seen.await(10, TimeUnit.SECONDS))
            socket.say("7\r\ndata: 2\r\n0\r\n\r\n")
        }
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 5_000
            socket.say("GET /news HTTP/1.1\r\nHost: a\r\nConnection: close\r\n\r\n")
            val input = socket.getInputStream()
            val text = StringBuilder()
            while (!text.contains("data: 1")) text.append(input.read().also { check(it >= 0) }.toChar())
            seen.countDown()
            assertTrue("data: 2" in input.readBytes().decodeToString())
        }
        assertTrue(hit().live)
    }

    /** The same server, but with less patience. */
    private fun impatient(responseHeadMs: Long) {
        server.stop()
        server = ProxyServer(watch, responseHeadMs) { target }
        server.start(0, "127.0.0.1")
        port = runBlocking { server.port() }
    }

    @Test fun `the program hears at once when a visitor leaves`() {
        val left = CountDownLatch(2)
        act = { head, socket ->
            // One has begun its answer and then has no news for a long time, the other is still thinking.
            if ("/news" in head) socket.say("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nTransfer-Encoding: chunked\r\n\r\n4\r\n: p\n\r\n")
            if (socket.getInputStream().read() < 0) left.countDown()
        }
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 5_000
            socket.say("GET /news HTTP/1.1\r\nHost: app.example.com\r\n\r\n")
            assertTrue(socket.getInputStream().head().startsWith("HTTP/1.1 200"))
        }
        Socket("127.0.0.1", port).use { socket ->
            socket.say("GET /slow HTTP/1.1\r\nHost: app.example.com\r\n\r\n")
            val end = System.nanoTime() + 5_000_000_000
            while (got.size < 2 && System.nanoTime() < end) Thread.sleep(10)
        }
        assertTrue(left.await(5, TimeUnit.SECONDS))
    }

    @Test fun `a program that hangs doesn't keep the visitor waiting forever`() {
        impatient(300)
        val closed = CountDownLatch(1)
        act = { _, socket ->
            // It never answers, and only sees that the connection ends.
            runCatching { socket.getInputStream().read() }
            closed.countDown()
        }
        val start = System.nanoTime()
        val answer = get("/")
        val millis = (System.nanoTime() - start) / 1_000_000
        assertTrue(answer, answer.startsWith("HTTP/1.1 504") && answer.endsWith("The web app took too long to answer this request."))
        assertTrue("$millis ms", millis in 300..5_000)
        assertTrue("the connection to the program should be closed", closed.await(5, TimeUnit.SECONDS))
        assertEquals(504, hit().status)
    }

    @Test fun `an answer that has begun can take as long as it likes`() {
        impatient(300)
        act = { _, socket ->
            socket.say("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nTransfer-Encoding: chunked\r\n\r\n7\r\ndata: 1\r\n")
            Thread.sleep(900)
            socket.say("7\r\ndata: 2\r\n0\r\n\r\n")
        }
        val answer = get("/news")
        assertTrue(answer, answer.startsWith("HTTP/1.1 200") && "data: 1" in answer && "data: 2" in answer && answer.endsWith("0\r\n\r\n"))
    }

    @Test fun `a slow upload can take longer than the program may`() {
        impatient(1_000)
        act = { _, socket ->
            val input = socket.getInputStream()
            repeat(6) { check(input.read() >= 0) }
            socket.say("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok")
        }
        val answer = Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 10_000
            socket.say("POST /up HTTP/1.1\r\nHost: a\r\nConnection: close\r\nContent-Length: 6\r\n\r\n")
            repeat(6) { Thread.sleep(250); socket.say("x") }
            socket.getInputStream().readBytes().toString(Charsets.ISO_8859_1)
        }
        assertTrue(answer, answer.startsWith("HTTP/1.1 200") && answer.endsWith("ok"))
    }

    @Test fun `an upload that stops halfway doesn't wait forever`() {
        impatient(300)
        val closed = CountDownLatch(1)
        act = { _, socket ->
            runCatching { while (socket.getInputStream().read() >= 0) Unit }
            closed.countDown()
        }
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 5_000
            socket.say("POST /up HTTP/1.1\r\nHost: a\r\nConnection: close\r\nContent-Length: 6\r\n\r\nabc")
            // Only the head: Ktor keeps this connection for a while, in case the rest of the upload still comes.
            val head = socket.getInputStream().head()
            assertTrue(head, head.startsWith("HTTP/1.1 504"))
            assertTrue("the connection to the program should be closed", closed.await(5, TimeUnit.SECONDS))
        }
    }

    @Test fun `only news is a live connection`() {
        get("/")
        assertFalse(hit().live)
    }

    @Test fun `answers without a length end with the connection`() {
        act = { _, socket -> socket.say("HTTP/1.0 200 OK\r\nContent-Type: text/plain\r\n\r\nold style") }
        assertTrue("old style" in get("/"))
    }

    @Test fun `answers to HEAD and 304 have no body`() {
        act = { head, socket ->
            socket.say(if (head.startsWith("HEAD")) "HTTP/1.1 200 OK\r\nContent-Length: 500\r\n\r\n" else "HTTP/1.1 304 Not Modified\r\nETag: \"a\"\r\n\r\n")
        }
        val answer = ask("HEAD / HTTP/1.1\r\nHost: a\r\nConnection: close\r\n\r\n")
        assertTrue(answer, "Content-Length: 500" in answer && answer.endsWith("\r\n\r\n"))
        assertTrue(got.last().startsWith("HEAD / "))
        val same = get("/", "If-None-Match: \"a\"")
        assertTrue(same, same.startsWith("HTTP/1.1 304") && same.endsWith("\r\n\r\n"))
    }

    @Test fun `counts pages and bytes`() {
        get("/start?secret=1", "User-Agent: Mozilla/5.0", "CF-Connecting-IP: 192.0.2.7", "CF-IPCountry: DE")
        val page = hit()
        act = { _, socket -> socket.say("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nTransfer-Encoding: chunked\r\n\r\n3\r\nabc\r\n0\r\n\r\n") }
        get("/data", "User-Agent: Mozilla/5.0")
        val data = hit(2)
        assertEquals(listOf("/start", 200, 5L, true, "DE"), listOf(page.path, page.status, page.bytes, page.page, page.country))
        assertEquals("192.0.2.7".hashCode().toLong(), page.visitor)
        assertEquals(listOf(3L, false), listOf(data.bytes, data.page))
    }

    @Test fun `says so while there is no program`() {
        target = null
        val answer = get("/", "Accept: text/html,*/*")
        assertTrue(answer, answer.startsWith("HTTP/1.1 503") && "One moment" in answer && "Retry-After: 5" in answer)
        assertFalse("<html" in get("/api", "Accept: application/json"))
        // It has just ended.
        target = ServerSocket(0).use { it.localPort }
        assertTrue(get("/").startsWith("HTTP/1.1 503"))
    }

    @Test fun `a program that says nothing or nonsense doesn't break anything`() {
        act = { _, _ -> }
        assertTrue(get("/").startsWith("HTTP/1.1 502"))
        act = { _, socket -> socket.say("nonsense\r\n\r\n") }
        assertTrue(get("/").startsWith("HTTP/1.1 502"))
        act = { _, socket -> socket.say("HTTP/1.1 200 OK\r\nContent-Length: 10\r\n\r\nhalf") }
        get("/")
        act = { _, socket -> socket.say("HTTP/1.1 103 Early Hints\r\nLink: a\r\n\r\nHTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\nok") }
        assertTrue(get("/").endsWith("ok"))
    }

    private val upgrade = "GET /live?a=1 HTTP/1.1\r\nHost: app.example.com\r\nConnection: keep-alive, Upgrade\r\nUpgrade: websocket\r\nSec-WebSocket-Key: abc\r\nSec-WebSocket-Protocol: chat\r\n\r\n"

    @Test fun `lets a WebSocket through, in both directions`() {
        val closed = CountDownLatch(1)
        act = { _, socket ->
            // The first bytes come together with the head.
            socket.say("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: xyz\r\n\r\nwelcome")
            val input = socket.getInputStream()
            while (true) {
                val byte = input.read()
                if (byte < 0) break
                socket.getOutputStream().run { write(byte + 1); flush() }
            }
            closed.countDown()
        }
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 5_000
            socket.say(upgrade)
            val input = socket.getInputStream()
            val head = input.head()
            assertTrue(head, head.startsWith("HTTP/1.1 101"))
            for (line in listOf("Upgrade: websocket", "Connection: Upgrade", "Sec-WebSocket-Accept: xyz")) assertEquals(head, 1, Regex("(?i)$line\r\n").findAll(head).count())
            assertEquals("welcome", String(ByteArray(7).also { java.io.DataInputStream(input).readFully(it) }))
            for (byte in listOf(0, 65, 254, 128)) {
                socket.getOutputStream().run { write(byte); flush() }
                assertEquals(byte + 1, input.read())
            }
        }
        assertTrue("the program should notice that the visitor left", closed.await(5, TimeUnit.SECONDS))
        val asked = got.single()
        for (line in listOf("Upgrade: websocket", "Connection: Upgrade", "Sec-WebSocket-Key: abc", "Sec-WebSocket-Protocol: chat")) assertEquals(asked, 1, Regex("(?i)$line\r\n").findAll(asked).count())
        assertEquals(listOf("/live", 101, true), hit().let { listOf(it.path, it.status, it.live) })
    }

    @Test fun `the visitor notices when the program closes a WebSocket or refuses it`() {
        act = { _, socket -> socket.say("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n\r\nbye") }
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 5_000
            socket.say(upgrade)
            assertTrue(socket.getInputStream().readBytes().decodeToString().endsWith("bye"))
        }
        act = { _, socket -> socket.say("HTTP/1.1 403 Forbidden\r\nContent-Length: 2\r\n\r\nno") }
        val answer = ask(upgrade.replace("keep-alive, Upgrade", "Upgrade, close"))
        assertTrue(answer, answer.startsWith("HTTP/1.1 403") && answer.endsWith("no"))
    }

    @Test fun `a WebSocket ends with the server`() {
        act = { _, socket ->
            socket.say("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n\r\n")
            socket.getInputStream().read()
        }
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 5_000
            socket.say(upgrade)
            val input = socket.getInputStream()
            input.head()
            server.stop()
            assertEquals(-1, runCatching { input.read() }.getOrElse { if (it is java.net.SocketTimeoutException) 0 else -1 })
        }
    }
}
