package io.github.lazydroidhost.app.web

import io.github.lazydroidhost.app.stats.CpuMeter
import io.github.lazydroidhost.app.stats.Hit
import io.github.lazydroidhost.app.stats.Sender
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
import io.ktor.server.plugins.autohead.AutoHeadResponse
import io.ktor.server.plugins.conditionalheaders.ConditionalHeaders
import io.ktor.server.plugins.partialcontent.PartialContent
import io.ktor.server.request.header
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.request.queryString
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.util.AttributeKey
import io.ktor.util.cio.readChannel
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.Dispatchers
import java.io.File
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** Counts and logs what a website does. */
interface Watch {
    val meter: CpuMeter
    /** Off: nobody needs to know anything about a request. */
    val counting: Boolean
    fun visitor(address: String): Long?
    fun add(hit: Hit)
}

/** Serves a folder over HTTP. [site] is asked on every request, so a new version is live at once. */
class WebServer(
    private val watch: Watch? = null,
    private val site: () -> SiteFiles,
) : HttpServer(watch?.meter ?: EmptyCoroutineContext) {
    private val reading: CoroutineContext = watch?.let { Dispatchers.IO + it.meter } ?: Dispatchers.IO

    override fun Application.module() {
        if (watch != null) intercept(ApplicationCallPipeline.Monitoring) {
            val start = System.nanoTime()
            try {
                proceed()
            } finally {
                // Also when the visitor left in the middle of it.
                // Whatever goes wrong here, the visitor has the answer and must not notice.
                if (watch.counting) runCatching { watch.add(context.hit(watch, (System.nanoTime() - start) / 1000)) }
            }
        }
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
            is Resolved.Page -> {
                if (found.file.extension == "html") attributes.put(PAGE, Unit)
                respond(FileContent(found.file, reading))
            }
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

    private fun ApplicationCall.hit(watch: Watch, micros: Long): Hit {
        val status = response.status()?.value ?: 0
        // As it arrived. AutoHeadResponse makes request.httpMethod a GET.
        val method = request.local.method
        // Without a name: looking that up could take seconds.
        val remote = request.local.remoteAddress
        // Browsers fetch some pages before anybody has opened them.
        val page = PAGE in attributes && method == HttpMethod.Get && request.header("Sec-Purpose")?.contains("prefetch") != true
        return Hit(
            method = Sender.path(method.value).take(10),
            path = Sender.path(request.path()),
            status = status,
            bytes = if (method == HttpMethod.Head) 0 else response.headers[HttpHeaders.ContentLength]?.toLongOrNull() ?: 0,
            micros = micros,
            page = page,
            bot = Sender.isBot(request.header(HttpHeaders.UserAgent)),
            visitor = if (page) watch.visitor(Sender.address(remote, request.header("CF-Connecting-IP"))) else null,
            referrer = Sender.referrer(request.header(HttpHeaders.Referrer), request.header(HttpHeaders.Host)),
            country = Sender.country(remote, request.header("CF-IPCountry")),
        )
    }

    private class FileContent(private val file: File, private val context: CoroutineContext) : OutgoingContent.ReadChannelContent() {
        override val contentLength: Long = file.length()
        override val contentType: ContentType = contentTypeOf(file.name)

        init {
            // Files of an installed version never change, so time and size are enough to tell them apart.
            versions += EntityTagVersion("${file.lastModified().toString(16)}-${contentLength.toString(16)}")
        }

        override fun readFrom(): ByteReadChannel = file.readChannel(coroutineContext = context)
        override fun readFrom(range: LongRange): ByteReadChannel = file.readChannel(range.first, range.last, context)
    }

    private companion object {
        val PAGE = AttributeKey<Unit>("Page")
    }
}
