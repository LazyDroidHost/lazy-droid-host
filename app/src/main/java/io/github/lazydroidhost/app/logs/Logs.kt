package io.github.lazydroidhost.app.logs

import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.Problem
import io.github.lazydroidhost.app.ProblemSource
import io.github.lazydroidhost.app.stats.Hit
import io.github.lazydroidhost.app.tunnel.TunnelState
import io.github.lazydroidhost.app.web.Watch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * The log of the app, and one for each website. What happens to a website is in both: many requests can push it out of its
 * own log.
 *
 * Nothing in them says who visited, and no token or key may ever get into them.
 */
class Logs(
    private val dir: File,
    private val settings: () -> HostSettings,
    /** Writes to the phone happen in here. */
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** What to compare with at the next start. */
    @Serializable
    private data class Last(val version: String? = null, val boot: Int = 0, val ending: Long = 0)

    private val json = Json { ignoreUnknownKeys = true }
    private val app = Journal(File(dir, "app"), { settings().appLogDays }, now = now)
    private val sites = mutableMapOf<String, Journal>()
    private val lastFile = File(dir, "last.json")

    /** Its time of change says when the server was last seen running. Gone after a proper stop. */
    private val aliveFile = File(dir, "alive")
    private val sender = ThreadLocal<String?>()

    private fun site(id: String): Journal = synchronized(sites) {
        // No ID of a website has a dash.
        sites.getOrPut(id) { Journal(File(dir, "site-$id"), { settings().siteLogDays }, now = now) }
    }

    /** What the program of a web app prints. Apart from the log of the website, which one of them could otherwise push out. */
    private fun output(id: String): Journal = synchronized(sites) {
        sites.getOrPut("output-$id") { Journal(File(dir, "output-$id"), { settings().siteLogDays }, now = now, what = "lines") }
    }

    /** One line of a web app. What is in it is up to the web app. */
    fun printed(id: String, line: String) {
        val journal = output(id)
        journal.addOutput(line)
        // Soon, because the last lines matter most if something ends. But not for each line.
        if (writing.add(id)) scope.launch(Dispatchers.IO) {
            delay(WRITE_AFTER_MS)
            writing.remove(id)
            journal.flush()
        }
    }

    private val writing = ConcurrentHashMap.newKeySet<String>()

    /** Whether requests to websites are logged. */
    val requests get() = settings().siteLogDays > 0

    fun tell(kind: String, text: String, error: Boolean = false) {
        app.add(kind, text + from(), error)
        write(app)
    }

    /** For something that happened to one website. */
    fun tellSite(id: String, text: String, error: Boolean = false) {
        val name = settings().site(id)?.name ?: return
        val whole = text + from()
        site(id).add(Journal.WEBSITE, whole, error)
        app.add(Journal.WEBSITE, "$name: $whole", error)
        write(site(id))
        write(app)
    }

    private fun write(journal: Journal) { scope.launch(Dispatchers.IO) { journal.flush() } }

    /** Everything that [work] tells right away came from [sender]. */
    fun <T> from(sender: String, work: () -> T): T {
        this.sender.set(sender)
        try {
            return work()
        } finally {
            this.sender.remove()
        }
    }

    private fun from() = sender.get()?.let { " (From $it.)" }.orEmpty()

    fun changed(before: HostSettings, after: HostSettings) = changes(before, after).forEach { (site, text) ->
        if (site == null) tell("settings", text) else tellSite(site, text)
    }

    fun problem(problem: Problem) {
        val what = when (problem.source) {
            ProblemSource.SERVER -> "Web server"
            ProblemSource.TUNNEL -> if (problem.site == null) "Your own domain" else "Temporary address"
            ProblemSource.UPDATES -> "New releases"
            ProblemSource.PROGRAM -> "Program"
        }
        val text = problem.until?.let { "$what: works again, after ${lasted(it - problem.since)}." } ?: "$what: ${problem.message}"
        val error = problem.until == null
        if (problem.site == null) tell("tunnel", text, error) else tellSite(problem.site, text, error)
    }

    /** What [tunnel] has reached. What goes wrong comes through [problem]. */
    fun tunnel(site: String?, before: TunnelState.Connected?, tunnel: TunnelState): TunnelState.Connected? {
        fun say(text: String) = if (site == null) tell("tunnel", "Your own domain: $text") else tellSite(site, "Temporary address: $text")
        return when (tunnel) {
            is TunnelState.Connected -> {
                if (before == null) say("connected to Cloudflare.")
                if (tunnel.url != null && tunnel.url != before?.url) say("${tunnel.url}")
                if (tunnel.routes != before?.routes && tunnel.routes.isNotEmpty()) {
                    say(tunnel.routes.joinToString(prefix = "Cloudflare sends ", postfix = ".") { "${it.hostname}${it.path} to ${it.service}" })
                }
                // An address that was there before a short interruption isn't news.
                tunnel.copy(url = tunnel.url ?: before?.url, routes = tunnel.routes.ifEmpty { before?.routes.orEmpty() })
            }
            TunnelState.Off -> null.also { if (before != null) say("disconnected.") }
            else -> before
        }
    }

    private var lastWrongKey = mutableMapOf<Boolean, Long>()

    /** Somebody guesses, or a browser still has the old key. Once in ten minutes is enough. */
    @Synchronized
    fun wrongKey(cloudflare: Boolean) {
        val before = lastWrongKey[cloudflare]
        if (before != null && now() - before in 0 until 600_000) return
        lastWrongKey[cloudflare] = now()
        tell("admin", "Somebody used a wrong key for the admin page, ${if (cloudflare) "through Cloudflare" else "from this phone or its local network"}.", error = true)
    }

    /** Counts for the [statistics], and writes requests into the log of the website. */
    fun watch(id: String, statistics: Watch): Watch = object : Watch by statistics {
        // Kept, so the last requests to a website that was just removed don't bring its log back.
        private val journal = site(id)
        override val counting get() = statistics.counting || journal.on
        override fun visitor(address: String) = if (statistics.counting) statistics.visitor(address) else null
        override fun add(hit: Hit) {
            journal.add(LoggedRequest(hit))
            if (statistics.counting) statistics.add(hit)
        }
    }

    // How the app itself is doing

    /** The app was just started. [endings] gives the times it ended since the last one we know. */
    fun started(version: String, boot: Int, endings: (Long) -> List<Ending>) {
        val last = runCatching { json.decodeFromString<Last>(lastFile.readText()) }.getOrNull()
        val ended = runCatching { endings(last?.ending ?: 0) }.getOrDefault(emptyList())
            // The first time, there are some from before there was a log.
            .let { if (last == null) it.takeLast(1) else it }
        ended.forEach { app.add("app", it.text, it.error, it.time) }
        if (last != null && last.boot != boot) tell("app", "The phone was restarted.")
        tell("app", if (last?.version != null && last.version != version) "The app was updated from ${last.version} to $version." else "The app was started. Version $version.")
        runCatching {
            dir.mkdirs()
            lastFile.writeText(json.encodeToString(Last(version, boot, ended.lastOrNull()?.time ?: last?.ending ?: 0)))
        }
    }

    /** Called right before the app ends, so it doesn't leave the work to somebody else. */
    fun crashed(e: Throwable) {
        app.add("app", "The app crashed: ${e.stackTraceToString().lines().filter { it.isNotBlank() }.take(20).joinToString("\n") { it.trim() }}", error = true)
        app.flush()
    }

    /** [why] says who or what did that, for example "by hand". */
    fun serverStarted(why: String) {
        val seen = aliveFile.lastModified()
        val gone = now() - seen
        if (seen > 0 && gone > OFFLINE_MS) tell("server", "The websites were offline for about ${lasted(gone)}.", error = true)
        tell("server", "The server was started $why.")
        alive()
    }

    /** Somebody wanted that, so the time until the next start isn't an outage. */
    fun fellAsleep(why: String) {
        aliveFile.delete()
        tell("server", "The websites were put to sleep $why. The admin page stays open.")
    }

    /** The server was started, but only for the admin page. */
    fun adminOpened(why: String) = tell("server", "The admin page was opened $why. The websites are asleep.")

    /** With [byUser], somebody wanted that. If the websites weren't awake, it was only about the admin page. */
    fun serverStopped(byUser: Boolean, wasAwake: Boolean = true) {
        if (byUser) aliveFile.delete()
        val what = if (wasAwake) "server" else "admin page"
        tell("server", if (byUser) "The $what was ${if (wasAwake) "stopped" else "closed"}." else "Android stopped the $what.", error = !byUser)
        flush()
    }

    /** The server still runs. Called every minute. */
    fun alive() {
        runCatching {
            dir.mkdirs()
            if (!aliveFile.exists()) aliveFile.createNewFile()
            aliveFile.setLastModified(now())
        }
    }

    // Reading and keeping

    /** The log of one website, or that of the app if [site] is null. With [output], what the web app has printed. */
    fun read(site: String?, query: LogQuery, output: Boolean = false): LogPage = journal(site, output).read(query)

    fun clear(site: String?, output: Boolean = false) {
        journal(site, output).clear()
        val name = settings().site(site.orEmpty())?.name
        tell("settings", if (site == null) "This log was deleted." else if (output) "What $name has printed was deleted." else "The log of $name was deleted.")
    }

    private fun journal(site: String?, output: Boolean) = if (site == null) app else if (output) output(site) else site(site)

    fun flush() = all().forEach { it.flush() }

    /** Deletes what is too old. */
    fun tidy() = all().forEach { it.tidy() }

    private fun all() = listOf(app) + settings().sites.flatMap { listOf(site(it.id), output(it.id)) }

    /** For a website that was removed. */
    fun forget(id: String) {
        site(id).close()
        output(id).close()
        synchronized(sites) { sites.remove(id); sites.remove("output-$id") }
    }

    private companion object {
        /** An update or a restart of the app takes less. */
        const val OFFLINE_MS = 2 * 60_000L
        const val WRITE_AFTER_MS = 5_000L
    }
}

/** "12 seconds", "3 hours". Only as exact as it matters. */
internal fun lasted(millis: Long): String {
    val seconds = (millis / 1000).coerceAtLeast(1)
    val (count, unit) = when {
        seconds < 120 -> seconds to "second"
        seconds < 120 * 60 -> seconds / 60 to "minute"
        seconds < 48 * 3600 -> seconds / 3600 to "hour"
        else -> seconds / (24 * 3600) to "day"
    }
    return "$count $unit" + if (count == 1L) "" else "s"
}
