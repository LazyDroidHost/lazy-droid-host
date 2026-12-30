package io.github.lazydroidhost.app.stats

/** One answer of a website, without anything that says who asked. */
class Hit(
    val method: String,
    /** Without what follows a "?", which can be personal. */
    val path: String,
    val status: Int,
    val bytes: Long,
    val micros: Long,
    /** Whether somebody opened a page, not one of its pictures or scripts. */
    val page: Boolean,
    val bot: Boolean,
    val visitor: Long?,
    val referrer: String?,
    val country: String?,
    /** A connection that stays open for news, such as a WebSocket. How long it took says nothing about the speed. */
    val live: Boolean = false,
)

/** Makes sense of what a request says about its sender. All of it is only a claim. */
object Sender {
    private const val MAX_PATH = 200
    private val HOST = Regex("[a-z0-9-]+(\\.[a-z0-9-]+)+")
    private val COUNTRY = Regex("[A-Z]{2}")

    /** Most bots say what they are. Those that pretend to be a browser count as people. Cubot makes phones. */
    private val BOT = Regex(
        "(?<!cu)bot|crawl|spider|slurp|scan|monitor|uptime|preview|headless|lighthouse|facebookexternalhit|" +
            "^(curl|wget|python|go-http|java|okhttp|libwww|axios|node|ruby|php|apache-httpclient|dart|ldh)",
        RegexOption.IGNORE_CASE,
    )

    fun isBot(userAgent: String?) = userAgent.isNullOrBlank() || BOT.containsMatchIn(userAgent)

    /** Only plain characters: this ends up on screens and in terminals. */
    fun path(raw: String): String = raw.take(MAX_PATH).map { if (it in '!'..'~') it else '?' }.joinToString("")

    /** The website that had the link. Null if it's this one, or if the browser doesn't say. */
    fun referrer(header: String?, ownHost: String?): String? {
        val host = header?.substringAfter("://", "")?.substringBefore('/')?.let(::hostOnly) ?: return null
        return host.takeIf { it.length <= 100 && HOST.matches(it) && it != ownHost?.let(::hostOnly) }
    }

    private fun hostOnly(host: String) = host.substringAfter('@').substringBefore(':').lowercase().removePrefix("www.")

    /**
     * Who asked. Everything from a tunnel comes from this phone, and Cloudflare says who it was. From anybody else, that
     * header could be made up.
     */
    fun address(remote: String, cloudflare: String?): String = cloudflare?.takeIf { isLoopback(remote) } ?: remote

    /** From Cloudflare, which knows it unless that's switched off there. */
    fun country(remote: String, cloudflare: String?): String? =
        cloudflare?.takeIf { isLoopback(remote) && COUNTRY.matches(it) && it != "XX" }

    fun isLoopback(address: String) = address.startsWith("127.") || address == "::1" || address == "0:0:0:0:0:0:0:1" || address == "localhost"
}
