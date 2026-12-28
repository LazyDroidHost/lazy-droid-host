package io.github.lazydroidhost.app.logs

import io.github.lazydroidhost.app.stats.Hit
import kotlinx.serialization.Serializable

// How a log is stored, and also how the API answers it. Documented in docs/API.md. New fields need a default.

/** One line of a log. */
@Serializable
data class LogEntry(
    val time: Long,
    /** What it's about: request, output, website, app, server, tunnel, network, update, settings or admin. */
    val kind: String,
    /** A sentence for people. Empty for a request. */
    val text: String = "",
    /** Something went wrong, or a request was answered with a status from 400 on. */
    val error: Boolean = false,
    val request: LoggedRequest? = null,
    /** Its number in this log, counting up. Not stored: the place in the files says it. */
    val n: Long = 0,
)

/** One request to a website. Without anything that says who sent it. */
@Serializable
data class LoggedRequest(
    val method: String,
    /** Without what follows a "?", which can be personal. */
    val path: String,
    /** 0 if the visitor left before there was an answer. */
    val status: Int,
    val bytes: Long = 0,
    val ms: Double = 0.0,
    val country: String? = null,
    val bot: Boolean = false,
) {
    constructor(hit: Hit) : this(hit.method, hit.path, hit.status, hit.bytes, hit.micros / 100 / 10.0, hit.country, hit.bot)
}

/** Which part of a log somebody wants to see. [before] and [after] are numbers of entries. */
class LogQuery(
    val errors: Boolean = false,
    val bots: Boolean = true,
    val before: Long? = null,
    val after: Long = 0,
    val limit: Int = 100,
)

/** The [entries] from the newest to the oldest. With [more], there are older ones that fit too. */
@Serializable
data class LogPage(val entries: List<LogEntry>, val more: Boolean)
