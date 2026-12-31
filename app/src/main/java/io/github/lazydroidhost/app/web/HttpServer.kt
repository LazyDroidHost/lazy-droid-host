package io.github.lazydroidhost.app.web

import io.github.lazydroidhost.app.tls.TlsFrontend
import io.github.lazydroidhost.app.tls.TlsMaterial
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.serverConfig
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.connector
import io.ktor.server.engine.embeddedServer
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * A web server on one port, and with [startHttps] on a second one. What it answers is up to [module]. All its work runs with [context].
 *
 * The server itself only listens on this phone. What others can reach is [PlainFrontend] and [TlsFrontend], which have limits.
 */
abstract class HttpServer(
    private val context: CoroutineContext = EmptyCoroutineContext,
    /** How many connections without encryption there can be at the same time. */
    private val maxConnections: Int = 128,
    /** For all headers of one request together. */
    private val maxHeaderBytes: Int = RequestGuard.MAX_HEADER_BYTES,
) {
    private var server: EmbeddedServer<*, *>? = null
    private var plainFrontend: PlainFrontend? = null
    private var frontend: TlsFrontend? = null

    /** What comes without encryption arrives here. */
    @Volatile private var plainInnerPort = 0

    /** What comes over HTTPS arrives here, and nothing else does. So nobody can pass for a tunnel that way. */
    @Volatile private var innerPort = 0

    /** Who is behind each connection that comes over HTTPS, by the port on this phone that it goes on from. */
    private val callers = ConcurrentHashMap<Int, String>()

    /** The same for those without encryption. */
    private val plainCallers = ConcurrentHashMap<Int, String>()

    protected abstract fun Application.module()

    /** Throws if the port can't be opened, for example because another app has it. With [inner], it's ready for [startHttps]. */
    open fun start(port: Int, host: String, inner: Boolean = false) {
        check(server == null) { "Already running" }
        val free = freePorts(2)
        plainInnerPort = free[0]
        innerPort = if (inner) free[1] else 0
        val config = serverConfig {
            parentCoroutineContext = context
            module {
                intercept(ApplicationCallPipeline.Setup) { this.context.attributes.put(CALLER, this.context.findCaller()) }
                module()
            }
        }
        val starting = embeddedServer(CIO, config) {
            connector {
                this.port = plainInnerPort
                this.host = HERE
            }
            if (inner) connector {
                this.port = innerPort
                this.host = HERE
            }
        }
        starting.start(wait = false)
        server = starting
        try {
            val outside = PlainFrontend(port, plainInnerPort, noteIn(plainCallers), maxConnections, maxHeaderBytes)
            outside.start(host)
            plainFrontend = outside
        } catch (e: Exception) {
            // So that it can be started again.
            stop()
            throw e
        }
    }

    /** Also answers over HTTPS, on [port] of every network. Throws like [start], and then all else goes on. */
    fun startHttps(port: Int, material: TlsMaterial) {
        check(innerPort != 0) { "Not started for this" }
        val starting = TlsFrontend(material.sslContext(), port, innerPort, noteIn(callers), maxHeaderBytes = maxHeaderBytes)
        starting.start()
        frontend = starting
    }

    val servesHttps get() = frontend != null

    open fun stop() {
        frontend?.stop()
        frontend = null
        server?.stop(gracePeriodMillis = 200, timeoutMillis = 1_000)
        server = null
        // After the server, which gives answers that are on their way a moment.
        plainFrontend?.stop()
        plainFrontend = null
        callers.clear()
        plainCallers.clear()
    }

    private fun ApplicationCall.findCaller(): Caller = request.local.run {
        // Without a name: looking that up could take seconds.
        if (innerPort != 0 && localPort == innerPort) Caller(callers[remotePort] ?: UNKNOWN, https = true) else Caller(plainCallers[remotePort] ?: UNKNOWN, https = false)
    }

    /** The port in use. Only differs from the one asked for when that was 0 (tests). */
    suspend fun port(): Int = plainFrontend!!.localPort

    internal val httpsPort get() = frontend?.localPort ?: -1

    private companion object {
        const val HERE = "127.0.0.1"

        /** The visitor left before the server looked at the request. */
        const val UNKNOWN = "0.0.0.0"

        /** All are open at the same time, so they're different. */
        fun freePorts(count: Int): List<Int> {
            val sockets = List(count) { ServerSocket(0, 1, InetAddress.getByName(HERE)) }
            return sockets.map { socket -> socket.use { it.localPort } }
        }

        fun noteIn(callers: ConcurrentHashMap<Int, String>): (Int, InetAddress?) -> Unit = { from, address ->
            if (address == null) callers.remove(from) else callers[from] = address.hostAddress.orEmpty()
        }
    }
}
