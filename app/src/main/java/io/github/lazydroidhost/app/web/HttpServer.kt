package io.github.lazydroidhost.app.web

import io.ktor.server.application.Application
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.application.serverConfig
import io.ktor.server.engine.connector
import io.ktor.server.engine.embeddedServer
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** A web server on one port. What it answers is up to [module]. All its work runs with [context]. */
abstract class HttpServer(private val context: CoroutineContext = EmptyCoroutineContext) {
    private var server: EmbeddedServer<*, *>? = null

    protected abstract fun Application.module()

    /** Throws if the port can't be opened, for example because another app has it. */
    open fun start(port: Int, host: String) {
        check(server == null) { "Already running" }
        val config = serverConfig {
            parentCoroutineContext = context
            module { module() }
        }
        val starting = embeddedServer(CIO, config) {
            connector {
                this.port = port
                this.host = host
            }
        }
        starting.start(wait = false)
        server = starting
    }

    open fun stop() {
        server?.stop(gracePeriodMillis = 200, timeoutMillis = 1_000)
        server = null
    }

    /** The port in use. Only differs from the one asked for when that was 0 (tests). */
    suspend fun port(): Int = server!!.engine.resolvedConnectors().first().port
}
