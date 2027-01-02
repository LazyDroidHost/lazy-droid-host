package io.github.lazydroidhost.app.web

import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.cio.Response
import io.ktor.http.cio.decodeChunked
import io.ktor.http.cio.parseResponse
import io.ktor.http.content.OutgoingContent
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.Socket
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.install
import io.ktor.server.http.HttpRequestLifecycle
import io.ktor.server.request.header
import io.ktor.server.request.httpMethod
import io.ktor.server.request.receiveChannel
import io.ktor.server.request.uri
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.close
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.writeFully
import io.ktor.utils.io.writeStringUtf8
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** Hands every request on to the program of a web app, which listens on the port [target] on this phone. Null while it doesn't. */
class ProxyServer(
    private val watch: Watch? = null,
    /** How long the program may take until its answer begins, from the last piece of the request on. What follows can take as long as it likes. */
    private val responseHeadMs: Long = RESPONSE_HEAD_MS,
    private val target: () -> Int?,
) : HttpServer(watch?.meter ?: EmptyCoroutineContext) {
    private var selector: SelectorManager? = null

    override fun Application.module() {
        if (watch != null) count(watch)
        // Otherwise an answer that is a stream never learns that the visitor has left. Ktor (3.6.3) then keeps the broken connection,
        // and on Android its selector spins on it, with more than one whole core.
        install(HttpRequestLifecycle) { cancelCallOnClose = true }
        intercept(ApplicationCallPipeline.Call) { context.serve() }
    }

    override fun start(port: Int, host: String, inner: Boolean) {
        selector = SelectorManager(Dispatchers.IO)
        super.start(port, host, inner)
    }

    override fun stop() {
        super.stop()
        selector?.close()
    }

    private suspend fun ApplicationCall.serve() {
        val port = target() ?: return notYet()
        val socket = try {
            withTimeout(CONNECT_MS) { aSocket(selector!!).tcp().connect("127.0.0.1", port) }
        } catch (_: IOException) {
            // It has just ended.
            return notYet()
        } catch (_: TimeoutCancellationException) {
            return notYet()
        }
        // A WebSocket goes on after this, and then closes it.
        var handedOn = false
        try {
            val output = socket.openWriteChannel()
            val input = socket.openReadChannel()
            coroutineScope {
                val lastSent = AtomicLong(System.nanoTime())
                // An answer can come before the program has read everything, for example that it's too much.
                val sending = launch {
                    try {
                        send(output, lastSent)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: IOException) {
                        // Then the answer says why, or there is none.
                    }
                }
                try {
                    val reading = async { head(input) }
                    val timedOut = AtomicBoolean()
                    // A slow upload isn't the program's fault, so every piece of it starts the time again.
                    val watcher = launch {
                        while (true) {
                            val left = responseHeadMs - (System.nanoTime() - lastSent.get()) / 1_000_000
                            if (left <= 0) break
                            delay(left)
                        }
                        timedOut.set(true)
                        reading.cancel()
                    }
                    val answer = try {
                        reading.await()
                    } catch (e: CancellationException) {
                        // The server can also stop, or the visitor leave.
                        if (!timedOut.get()) throw e
                        ensureActive()
                        return@coroutineScope respondText("The web app took too long to answer this request.", status = HttpStatusCode.GatewayTimeout)
                    } finally {
                        watcher.cancel()
                    }
                    when {
                        answer == null -> respondText("The web app didn't answer this request.", status = HttpStatusCode.BadGateway)
                        answer.status == HttpStatusCode.SwitchingProtocols.value && upgrade() != null -> {
                            sending.join()
                            handedOn = true
                            respond(Tunnel(answer.headersOf(keep = setOf("upgrade")), socket, input, output))
                        }
                        else -> answer(answer, input)
                    }
                } finally {
                    sending.cancel()
                }
            }
        } finally {
            if (!handedOn) socket.close()
        }
    }

    /** What the visitor wants to switch to on this connection, most likely "websocket". */
    private fun ApplicationCall.upgrade(): String? = request.header(HttpHeaders.Upgrade)
        ?.takeIf { request.headers.getAll(HttpHeaders.Connection).orEmpty().any { "upgrade" in it.lowercase() } && request.httpMethod == HttpMethod.Get }

    /** From here on, both sides send whatever they like, until one of them closes. */
    private class Tunnel(
        override val headers: Headers,
        private val socket: Socket,
        private val fromProgram: ByteReadChannel,
        private val toProgram: ByteWriteChannel,
    ) : OutgoingContent.ProtocolUpgrade() {
        override suspend fun upgrade(input: ByteReadChannel, output: ByteWriteChannel, engineContext: CoroutineContext, userContext: CoroutineContext): Job =
            CoroutineScope(engineContext).launch {
                try {
                    coroutineScope {
                        val directions = listOf(launch { pass(input, toProgram) }, launch { pass(fromProgram, output) })
                        // Whoever goes first: the other side can't do anything with half a connection.
                        select { directions.forEach { it.onJoin {} } }
                        directions.forEach { it.cancel() }
                    }
                } finally {
                    socket.close()
                }
            }

        private suspend fun pass(from: ByteReadChannel, to: ByteWriteChannel) {
            val buffer = ByteArray(BUFFER)
            try {
                while (true) {
                    val read = from.readAvailable(buffer)
                    if (read < 0) break
                    to.writeFully(buffer, 0, read)
                    to.flush()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                // One side is gone.
            }
        }
    }

    // The request

    /** Keeps in [lastSent] when the program last got a piece of it. */
    private suspend fun ApplicationCall.send(output: ByteWriteChannel, lastSent: AtomicLong) {
        val chunked = request.header(HttpHeaders.TransferEncoding) != null
        val length = request.header(HttpHeaders.ContentLength)?.toLongOrNull()
        output.writeStringUtf8(head(chunked))
        output.flush()
        lastSent.set(System.nanoTime())
        if (length == null && !chunked) return
        val body = receiveChannel()
        val buffer = ByteArray(BUFFER)
        while (true) {
            val read = body.readAvailable(buffer)
            if (read < 0) break
            if (read == 0) continue
            if (chunked) output.writeStringUtf8("${read.toString(16)}\r\n")
            output.writeFully(buffer, 0, read)
            if (chunked) output.writeStringUtf8("\r\n")
            output.flush()
            lastSent.set(System.nanoTime())
        }
        if (chunked) output.writeStringUtf8("0\r\n\r\n")
        output.flush()
        lastSent.set(System.nanoTime())
    }

    private fun ApplicationCall.head(chunked: Boolean) = buildString {
        // From anybody else, these headers could be made up.
        val tunnel = caller.isTunnel
        val dropped = connectionHeaders(request.headers)
        append(request.httpMethod.value).append(' ').append(request.uri).append(" HTTP/1.1\r\n")
        request.headers.forEach { name, values ->
            val lower = name.lowercase()
            if (lower in dropped || lower in FORGEABLE || (chunked && lower == "content-length") || (!tunnel && (lower.startsWith("cf-") || lower.startsWith("x-forwarded-")))) return@forEach
            for (value in values) append(name).append(": ").append(value).append("\r\n")
        }
        if (!tunnel) {
            append("X-Forwarded-For: ${caller.address}\r\nX-Forwarded-Proto: ${if (caller.https) "https" else "http"}\r\n")
        }
        request.header(HttpHeaders.Host)?.let { append("X-Forwarded-Host: $it\r\n") }
        if (chunked) append("Transfer-Encoding: chunked\r\n")
        val upgrade = upgrade()
        // Each connection is only for one request. But after "close", many programs end it before they have read everything, for example when
        // they refuse an upload. Then the system throws away their answer, too.
        append(if (upgrade == null) "Connection: keep-alive\r\n\r\n" else "Upgrade: $upgrade\r\nConnection: Upgrade\r\n\r\n")
    }

    // The answer

    /** Status and headers. Null if the program says nothing, or nonsense. */
    private suspend fun head(input: ByteReadChannel): Response? = try {
        // Some programs first say that they're listening.
        var found = parseResponse(input)
        while (found != null && found.status in 100..199 && found.status != HttpStatusCode.SwitchingProtocols.value) found = parseResponse(input)
        found
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private suspend fun ApplicationCall.answer(answer: Response, input: ByteReadChannel) {
        val status = HttpStatusCode(answer.status, answer.statusText.toString())
        val type = answer.headers[HttpHeaders.ContentType]?.toString()
        if (request.httpMethod == HttpMethod.Get && status == HttpStatusCode.OK && type?.startsWith("text/html", ignoreCase = true) == true) {
            attributes.put(PAGE, Unit)
        }
        val length = answer.headers[HttpHeaders.ContentLength]?.toString()?.trim()?.toLongOrNull()
        val bare = request.httpMethod == HttpMethod.Head || answer.status == 204 || answer.status == 304
        val headers = answer.headersOf()
        respond(if (bare) Bare(status, length, headers) else Body(status, length, headers, answer, input) { attributes.put(SENT, it) })
    }

    private fun Response.headersOf(keep: Set<String> = emptySet()) = Headers.build {
        val all = Headers.build { for (i in 0 until headers.size) append(headers.nameAt(i).toString(), headers.valueAt(i).toString()) }
        val dropped = connectionHeaders(all) - keep
        if (keep.isNotEmpty()) append(HttpHeaders.Connection, "Upgrade")
        all.forEach { name, values -> if (name.lowercase() !in dropped && !name.equals(HttpHeaders.ContentLength, ignoreCase = true)) appendAll(name, values) }
    }

    /** An answer without a body, which may still say how long it would be. */
    private class Bare(override val status: HttpStatusCode, override val contentLength: Long?, override val headers: Headers) : OutgoingContent.NoContent()

    private inner class Body(
        override val status: HttpStatusCode,
        override val contentLength: Long?,
        override val headers: Headers,
        private val answer: Response,
        private val input: ByteReadChannel,
        private val sent: (Long) -> Unit,
    ) : OutgoingContent.WriteChannelContent() {
        override suspend fun writeTo(channel: ByteWriteChannel) {
            val chunked = answer.headers[HttpHeaders.TransferEncoding]?.toString()?.contains("chunked", ignoreCase = true) == true
            if (!chunked) return copy(input, channel, contentLength ?: Long.MAX_VALUE, sent)
            coroutineScope {
                val plain = ByteChannel()
                launch { try { decodeChunked(input, plain); plain.flushAndClose() } catch (e: Throwable) { plain.close(e) } }
                copy(plain, channel, Long.MAX_VALUE, sent)
            }
        }
    }

    /** Hands on what is there at once: some answers are a stream of news. */
    private suspend fun copy(from: ByteReadChannel, to: ByteWriteChannel, length: Long, sent: (Long) -> Unit) {
        val buffer = ByteArray(BUFFER)
        var left = length
        try {
            while (left > 0) {
                val read = from.readAvailable(buffer, 0, minOf(left, BUFFER.toLong()).toInt())
                if (read < 0) break
                to.writeFully(buffer, 0, read)
                to.flush()
                left -= read
            }
        } finally {
            sent(length - left)
        }
    }

    /** What the visitor sees while the program starts. */
    private suspend fun ApplicationCall.notYet() {
        response.header(HttpHeaders.RetryAfter, "5")
        response.header(HttpHeaders.CacheControl, "no-store")
        val page = request.header(HttpHeaders.Accept)?.contains("text/html") == true
        if (page) respondText(STARTING, ContentType.Text.Html, HttpStatusCode.ServiceUnavailable)
        else respondText("The web app isn't running right now.", status = HttpStatusCode.ServiceUnavailable)
    }

    private companion object {
        const val CONNECT_MS = 5_000L
        const val RESPONSE_HEAD_MS = 60_000L
        const val BUFFER = 16 * 1024

        /** They're only about one connection, and there are two of them here. */
        val CONNECTION = setOf("connection", "keep-alive", "proxy-connection", "te", "trailer", "transfer-encoding", "upgrade", "expect")

        /** Programs may believe them, but Cloudflare hands them on as the visitor sent them. So not even the tunnel makes them true. */
        val FORGEABLE = setOf("forwarded", "x-real-ip", "true-client-ip", "x-forwarded-host")

        fun connectionHeaders(headers: Headers): Set<String> =
            CONNECTION + headers.getAll(HttpHeaders.Connection).orEmpty().flatMap { it.split(',') }.map { it.trim().lowercase() }

        val STARTING = """
            <!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
            <meta http-equiv="refresh" content="5"><title>One moment</title>
            <style>body{font:18px/1.5 system-ui,sans-serif;display:grid;place-items:center;min-height:100vh;margin:0;padding:16px;box-sizing:border-box;text-align:center;color-scheme:light dark}</style>
            <main><h1>One moment</h1><p>This web app is starting or being updated. The page tries again by itself.</p></main></html>
        """.trimIndent()
    }
}
