package io.github.lazydroidhost.app.admin

import io.github.lazydroidhost.app.web.HttpServer
import io.github.lazydroidhost.app.web.caller
import io.github.lazydroidhost.app.web.contentTypeOf
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.withCharset
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.request.header
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.header
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.readByteArray
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Serves the admin page and the API behind it, on a port of its own.
 *
 * Everything under `/api/` needs a key as `Authorization: Bearer <key>`: the main one, or the one that can only read.
 * There are no cookies: a browser sends those to every port of the same address, so also to the websites on this phone,
 * and lets their pages use them here.
 * The page itself has no secrets in it.
 */
class AdminServer(
    private val api: AdminApi,
    private val keyHash: () -> String?,
    /** Of the key that can only read. */
    private val readKeyHash: () -> String?,
    context: CoroutineContext = EmptyCoroutineContext,
    /** Somebody tried another key. Says whether that came through Cloudflare. */
    private val onWrongKey: (Boolean) -> Unit = {},
    /** The content of a file of the page, or null if there is none with that name. */
    private val page: (String) -> ByteArray?,
) : HttpServer(context) {
    override fun Application.module() {
        intercept(ApplicationCallPipeline.Call) { context.answer() }
    }

    private suspend fun ApplicationCall.answer() {
        response.header("X-Content-Type-Options", "nosniff")
        response.header("X-Frame-Options", "DENY")
        response.header("Referrer-Policy", "no-referrer")
        val path = request.path()
        if (path.startsWith(API)) return answerApi(path.removePrefix(API).split('/'))

        // Only what comes with the page may run on it, and it may only talk to this server.
        response.header(
            "Content-Security-Policy",
            "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self'; font-src 'self'; connect-src 'self'; " +
                "base-uri 'none'; form-action 'none'; frame-ancestors 'none'",
        )
        response.header(HttpHeaders.CacheControl, "no-cache")
        val name = path.removePrefix("/").ifEmpty { "index.html" }
        val file = if (request.httpMethod == HttpMethod.Get && FILE.matches(name)) withContext(Dispatchers.IO) { page(name) } else null
        if (file == null) respondText("Not found", status = HttpStatusCode.NotFound) else respondBytes(file, contentTypeOf(name))
    }

    private suspend fun ApplicationCall.answerApi(path: List<String>) {
        response.header(HttpHeaders.CacheControl, "no-store")
        val authorization = request.header(HttpHeaders.Authorization).orEmpty()
        val key = if (authorization.startsWith("Bearer ", ignoreCase = true)) authorization.drop(7) else ""
        // Only hints for the page. Any program on this phone could send these headers, so nothing is allowed because of them.
        val cloudflare = caller.isTunnel && request.header("Cf-Ray") != null
        val mayChange = AdminKey.matches(key, keyHash())
        val answer = if (!mayChange && !AdminKey.matches(key, readKeyHash())) {
            response.header(HttpHeaders.WWWAuthenticate, "Bearer")
            if (key.isNotEmpty()) onWrongKey(cloudflare)
            api.failure(401, "The key is missing or wrong.")
        } else {
            val body = receiveChannel().readRemaining(MAX_BODY + 1L).readByteArray()
            if (body.size > MAX_BODY) api.failure(413, "The request is too big.")
            else withContext(Dispatchers.IO) {
                val connection = ConnectionJson(cloudflare, cloudflare && request.header("Cf-Access-Jwt-Assertion") != null, readOnly = !mayChange)
                val query = request.queryParameters.entries().associate { (name, values) -> name to values.first() }
                api.handle(AdminRequest(request.httpMethod.value, path, body.decodeToString(), connection, query, https = caller.https))
            }
        }
        respondText(answer.json, ContentType.Application.Json.withCharset(Charsets.UTF_8), HttpStatusCode.fromValue(answer.status))
    }

    private companion object {
        const val API = "/api/v1/"
        const val MAX_BODY = 1024 * 1024

        /** One name without folders, so it can't lead anywhere else. */
        val FILE = Regex("[a-z]+\\.[a-z0-9]+")
    }
}
