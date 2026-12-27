package io.github.lazydroidhost.app.web

import io.ktor.http.CacheControl
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.EntityTagVersion
import io.ktor.http.content.OutgoingContent
import io.ktor.http.content.versions
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.autohead.AutoHeadResponse
import io.ktor.server.plugins.conditionalheaders.ConditionalHeaders
import io.ktor.server.plugins.partialcontent.PartialContent
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.request.queryString
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.util.cio.readChannel
import io.ktor.utils.io.ByteReadChannel
import java.io.File

/** Serves a folder over HTTP. [site] is asked on every request, so a new version is live at once. */
class WebServer(private val site: () -> SiteFiles) {
    private var server: EmbeddedServer<*, *>? = null

    val isRunning: Boolean get() = server != null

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

    private fun Application.module() {
        install(AutoHeadResponse)
        install(ConditionalHeaders)
        install(PartialContent)
        intercept(ApplicationCallPipeline.Call) { context.serve() }
    }

    private suspend fun ApplicationCall.serve() {
        response.header("X-Content-Type-Options", "nosniff")
        if (request.httpMethod != HttpMethod.Get) {
            response.header(HttpHeaders.Allow, "GET, HEAD")
            return respondText("Method not allowed", status = HttpStatusCode.MethodNotAllowed)
        }
        // Browsers may keep a copy, but ask every time whether it's still current.
        response.header(HttpHeaders.CacheControl, CacheControl.NoCache(null).toString())
        when (val found = site().resolve(request.path())) {
            is Resolved.Page -> respond(FileContent(found.file))
            is Resolved.Redirect -> {
                val query = request.queryString().let { if (it.isEmpty()) "" else "?$it" }
                response.header(HttpHeaders.Location, found.path + query)
                // Temporary: the next version of the site may put a file here.
                respond(HttpStatusCode.TemporaryRedirect)
            }
            is Resolved.Missing -> when (val page = found.page) {
                null -> respondText("Not found", status = HttpStatusCode.NotFound)
                else -> respondBytes(page.readBytes(), contentTypeOf(page.name), HttpStatusCode.NotFound)
            }
        }
    }

    private class FileContent(private val file: File) : OutgoingContent.ReadChannelContent() {
        override val contentLength: Long = file.length()
        override val contentType: ContentType = contentTypeOf(file.name)

        init {
            // Files of an installed version never change, so time and size are enough to tell them apart.
            versions += EntityTagVersion("${file.lastModified().toString(16)}-${contentLength.toString(16)}")
        }

        override fun readFrom(): ByteReadChannel = file.readChannel()
        override fun readFrom(range: LongRange): ByteReadChannel = file.readChannel(range.first, range.last)
    }
}
