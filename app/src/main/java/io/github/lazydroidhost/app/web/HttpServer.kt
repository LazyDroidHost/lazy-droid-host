package io.github.lazydroidhost.app.web

import io.ktor.server.application.Application
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer

/** A web server on one port. What it answers is up to [module]. */
abstract class HttpServer {
    private var server: EmbeddedServer<*, *>? = null

    protected abstract fun Application.module()

    /** Throws if the port can't be opened, for example because another app has it. */
    fun start(port: Int, host: String) {
        check(server == null) { "Already running" }
        val starting = embeddedServer(CIO, port = port, host = host) { module() }
        starting.start(wait = false)
        server = starting
    }

    fun stop() {
        server?.stop(gracePeriodMillis = 200, timeoutMillis = 1_000)
        server = null
    }

    /** The port in use. Only differs from the one asked for when that was 0 (tests). */
    suspend fun port(): Int = server!!.engine.resolvedConnectors().first().port
}
