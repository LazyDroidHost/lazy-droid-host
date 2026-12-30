package io.github.lazydroidhost.app.web

import io.github.lazydroidhost.app.stats.CpuMeter
import io.github.lazydroidhost.app.stats.Hit
import io.github.lazydroidhost.app.stats.Sender
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.request.header
import io.ktor.server.request.path
import io.ktor.util.AttributeKey

/** Counts and logs what a website does. */
interface Watch {
    val meter: CpuMeter
    /** Off: nobody needs to know anything about a request. */
    val counting: Boolean
    fun visitor(address: String): Long?
    fun add(hit: Hit)
}

/** Set on a request that was answered with a page, not with one of its pictures or scripts. */
internal val PAGE = AttributeKey<Unit>("Page")

/** How much was sent, if the answer doesn't say so itself. */
internal val SENT = AttributeKey<Long>("Sent")

/** Tells [watch] about each request once it's answered. */
internal fun Application.count(watch: Watch) = intercept(ApplicationCallPipeline.Monitoring) {
    val start = System.nanoTime()
    try {
        proceed()
    } finally {
        // Also when the visitor left in the middle of it.
        // Whatever goes wrong here, the visitor has the answer and must not notice.
        if (watch.counting) runCatching { watch.add(context.hit(watch, (System.nanoTime() - start) / 1000)) }
    }
}

private fun ApplicationCall.hit(watch: Watch, micros: Long): Hit {
    val status = response.status()?.value ?: 0
    // As it arrived. AutoHeadResponse makes request.httpMethod a GET.
    val method = request.local.method
    val remote = caller.address
    fun cloudflare(name: String) = if (caller.isTunnel) request.header(name) else null
    // Browsers fetch some pages before anybody has opened them.
    val page = PAGE in attributes && method == HttpMethod.Get && request.header("Sec-Purpose")?.contains("prefetch") != true
    return Hit(
        method = Sender.path(method.value).take(10),
        path = Sender.path(request.path()),
        status = status,
        bytes = if (method == HttpMethod.Head) 0 else attributes.getOrNull(SENT) ?: response.headers[HttpHeaders.ContentLength]?.toLongOrNull() ?: 0,
        micros = micros,
        page = page,
        bot = Sender.isBot(request.header(HttpHeaders.UserAgent)),
        visitor = if (page) watch.visitor(Sender.address(remote, cloudflare("CF-Connecting-IP"))) else null,
        referrer = Sender.referrer(request.header(HttpHeaders.Referrer), request.header(HttpHeaders.Host)),
        country = Sender.country(remote, cloudflare("CF-IPCountry")),
        live = status == HttpStatusCode.SwitchingProtocols.value || response.headers[HttpHeaders.ContentType]?.startsWith("text/event-stream", ignoreCase = true) == true,
    )
}
