package io.github.lazydroidhost.app.tunnel

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URI

/** What a line of cloudflared's log tells us. */
sealed interface LogEvent {
    data class Registered(val connection: Int) : LogEvent
    data class Dropped(val connection: Int?) : LogEvent
    data class TemporaryUrl(val url: String) : LogEvent
    data class Routes(val routes: List<Route>) : LogEvent
    data class Error(val message: String) : LogEvent
}

/** Where Cloudflare sends the visitors of a hostname. Set up in the Cloudflare dashboard. */
@Serializable
data class Route(val hostname: String = "", val path: String = "", val service: String = "") {
    /** The port on this phone that it leads to, over plain HTTP. Null if it leads anywhere else. */
    val port: Int? get() {
        val uri = runCatching { URI(service) }.getOrNull() ?: return null
        return if (uri.scheme == "http" && uri.host in LOCAL) (if (uri.port == -1) 80 else uri.port) else null
    }

    fun leadsTo(port: Int): Boolean = this.port == port

    private companion object {
        val LOCAL = setOf("localhost", "127.0.0.1")
    }
}

/**
 * Reads cloudflared's log, for example
 * `2026-11-10T03:00:00Z INF Registered tunnel connection connIndex=0 location=sin01 protocol=quic`.
 *
 * Another version may say it differently. When scripts/cloudflared-version.txt changes, check TunnelLogTest against real lines
 * from the new version.
 */
object TunnelLog {
    @Serializable
    private data class Config(val ingress: List<Route> = emptyList())

    const val TEMPORARY_BLOCKED = "This network blocks temporary addresses, probably with an ad or malware blocklist. " +
        "Allow trycloudflare.com there, use another network, or use your own domain."

    const val TOKEN_REJECTED = "Cloudflare doesn't accept the token. Check that the tunnel still exists, and copy its token again."
    private val REJECTIONS = listOf("Failed to get tunnel", "Unauthorized", "Tunnel not found")

    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    private val connIndex = Regex("""\bconnIndex=(\d+)""")
    private val temporaryUrl = Regex("""https://[a-z0-9-]+\.trycloudflare\.com""")
    private val config = Regex("""\bconfig=("(?:[^"\\]|\\.)*")""")
    private val errorField = Regex("""\berror=("(?:[^"\\]|\\.)*"|\S+)""")
    private val levelAndMessage = Regex("""^\S+\s+(INF|WRN|ERR|DBG|FTL)\s+(.*)$""")

    fun parse(line: String): LogEvent? {
        val index = connIndex.find(line)?.groupValues?.get(1)?.toIntOrNull()
        return when {
            "Unregistered tunnel connection" in line || "Connection terminated" in line ||
                "Retrying connection in" in line -> LogEvent.Dropped(index)
            "Registered tunnel connection" in line -> index?.let(LogEvent::Registered)
            "Updated to new configuration" in line -> routes(line)
            else -> temporaryUrl.find(line)?.value?.takeIf { it != "https://api.trycloudflare.com" }
                ?.let(LogEvent::TemporaryUrl) ?: error(line)
        }
    }

    private fun routes(line: String): LogEvent? = runCatching {
        val text = json.decodeFromString<String>(config.find(line)!!.groupValues[1])
        // The last route is always a catch-all without a hostname.
        LogEvent.Routes(json.decodeFromString<Config>(text).ingress.filter { it.hostname.isNotEmpty() })
    }.getOrNull()

    /** Some errors have their text in the message, others in the "error" field, some in both. */
    private fun error(line: String): LogEvent? {
        // Why cloudflared gives up comes last, as a plain line without a time or level.
        val quick = line.substringAfter("failed to request quick Tunnel: ", "")
        if (quick.isNotEmpty()) {
            return LogEvent.Error(
                // Ad and malware blocklists often have trycloudflare.com, and answer with this address.
                if ("dial tcp 0.0.0.0:" in quick || "[::]:" in quick || "no such host" in quick) TEMPORARY_BLOCKED else quick,
            )
        }
        val (level, rest) = levelAndMessage.find(line)?.destructured ?: return null
        if (level != "ERR" && level != "FTL") return null
        // Optional extras. The tunnel works without them.
        if ("Failed to fetch features" in rest) return null
        val field = errorField.find(rest)
        val message = (field?.let { rest.substring(0, it.range.first) } ?: rest).trim()
        val detail = field?.groupValues?.get(1)?.let { runCatching { json.decodeFromString<String>(it) }.getOrDefault(it) }
        if (message.startsWith("Register tunnel error") && detail != null && REJECTIONS.any { it in detail }) {
            return LogEvent.Error(TOKEN_REJECTED)
        }
        return LogEvent.Error(listOfNotNull(message.ifEmpty { null }, detail).joinToString(": "))
    }
}

/** Waits between restarts after cloudflared stops by itself: 2s, 4s, 8s, ... up to a minute. */
fun restartDelayMillis(failures: Int): Long = (2_000L shl (failures - 1).coerceIn(0, 5)).coerceAtMost(60_000L)
