package io.github.lazydroidhost.app.web

import io.github.lazydroidhost.app.stats.Sender
import io.ktor.server.application.ApplicationCall
import io.ktor.util.AttributeKey

/** Who sent a request, and how. */
class Caller(
    /** The address on the network that it came from. */
    val address: String,
    /** Whether the way to this phone was encrypted by the phone itself. */
    val https: Boolean,
) {
    /**
     * Whether it came through a tunnel: those programs run on this phone. Only then is what the headers of Cloudflare say true.
     * HTTPS also ends on this phone, but nobody needs it here, so what comes that way could be made up.
     */
    val isTunnel get() = !https && Sender.isLoopback(address)
}

internal val CALLER = AttributeKey<Caller>("Caller")

/** Set by [HttpServer] before anything else looks at the request. */
val ApplicationCall.caller: Caller get() = attributes[CALLER]
