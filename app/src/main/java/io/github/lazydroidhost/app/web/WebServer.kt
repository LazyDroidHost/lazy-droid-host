package io.github.lazydroidhost.app.web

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
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.request.queryString
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.util.cio.readChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.ByteWriteChannel
import io.ktor.utils.io.copyAndClose
import kotlinx.coroutines.Dispatchers
import java.io.File
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** Serves a folder over HTTP. [site] is asked on every request, so a new version is live at once. */
class WebServer(
    private val watch: Watch? = null,
    private val site: () -> SiteFiles,
) : HttpServer(watch?.meter ?: EmptyCoroutineContext) {
    private val reading: CoroutineContext = watch?.let { Dispatchers.IO + it.meter } ?: Dispatchers.IO

    /** Those of the folder that was served last. The files of a version never change, so they're read once. */
    @Volatile private var headers: Pair<File, HeaderRules>? = null

    private fun headersOf(root: File): HeaderRules =
        headers?.takeIf { it.first == root }?.second ?: HeaderRules.read(root).also { headers = root to it }

    override fun Application.module() {
        if (watch != null) count(watch)
        install(AutoHeadResponse)
        install(ConditionalHeaders)
        install(PartialContent)
        intercept(ApplicationCallPipeline.Call) { context.serve() }
    }

    private suspend fun ApplicationCall.serve() {
        val files = site()
        val found = files.resolve(request.path())
        val isFile = request.httpMethod == HttpMethod.Get && found is Resolved.Page && !found.standsIn
        headersOf(files.root).of(request.path(), isHttps, isFile).forEach { (name, value) -> response.header(name, value) }
        if (request.httpMethod != HttpMethod.Get) {
            response.header(HttpHeaders.Allow, "GET, HEAD")
            return respondText("Method not allowed", status = HttpStatusCode.MethodNotAllowed)
        }
        when (found) {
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
                else -> respond(MissingContent(page, reading))
            }
        }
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

    /**
     * The website's own page for what isn't there. Not a [FileContent]: PartialContent would answer 206 if only a part is asked for.
     * It also has no version, so it never becomes a 304.
     */
    private class MissingContent(private val file: File, private val context: CoroutineContext) : OutgoingContent.WriteChannelContent() {
        override val status = HttpStatusCode.NotFound
        override val contentLength: Long = file.length()
        override val contentType: ContentType = contentTypeOf(file.name)

        override suspend fun writeTo(channel: ByteWriteChannel) {
            file.readChannel(coroutineContext = context).copyAndClose(channel)
        }
    }
}
