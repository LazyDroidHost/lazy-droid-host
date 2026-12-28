package io.github.lazydroidhost.app.logs

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * One log, as a few files with one entry in each line:
 *
 * ```
 * 1.log       entries 1 to 1840
 * 1841.log    entries from 1841 on
 * ```
 *
 * The names are the numbers of the first entries, so nothing has to be counted again. A file covers a day at most. Whole
 * files are deleted once all of it is older than [days], or when the log gets bigger than [maxBytes].
 *
 * Adding never waits for the storage. New entries are only in memory until [flush].
 */
class Journal(
    private val dir: File,
    /** How long to keep entries. With 0, there is no log. */
    private val days: () -> Int,
    private val maxBytes: Long = 2_000_000,
    /** What most of the entries are. */
    private val what: String = "requests",
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    // What is new. Requests come here, so nothing slow may happen while this is locked.
    private val pending = ArrayList<LogEntry>()
    private var minute = 0L
    private var inMinute = 0
    private var left = 0

    /** For the files, and everything below about them. Whoever holds it may lock [pending] too, but not the other way around. */
    private val disk = Any()
    private var closed = false
    private var opened = false
    /** The number of the next entry. */
    private var next = 1L
    private var current: File? = null
    private var currentSince = 0L

    val on get() = days() > 0

    fun add(kind: String, text: String, error: Boolean = false, time: Long = now()) {
        if (on) synchronized(pending) { pending += LogEntry(time, kind, plain(text), error) }
    }

    fun add(request: LoggedRequest) = addSome { LogEntry(it, REQUEST, error = request.status >= 400, request = request) }

    /** Something that a web app has printed. */
    fun addOutput(line: String) = addSome { LogEntry(it, OUTPUT, plain(line)) }

    /** Only so many in a minute: a flood of requests must not wear out the storage, or push everything else out of the log. */
    private inline fun addSome(entry: (Long) -> LogEntry) {
        if (!on) return
        val time = now()
        synchronized(pending) {
            mentionLeft(time)
            if (inMinute < PER_MINUTE) {
                inMinute++
                pending += entry(time)
            } else {
                left++
            }
        }
    }

    /** Once the minute is over, says how many requests aren't in the log. */
    private fun mentionLeft(time: Long) {
        if (time / 60_000 == minute) return
        if (left > 0) pending += LogEntry((minute + 1) * 60_000 - 1, WEBSITE, "$left more $what in this minute, which aren't listed.")
        minute = time / 60_000
        inMinute = 0
        left = 0
    }

    /** Writes what is new to the phone. */
    fun flush() {
        synchronized(disk) {
            val entries = synchronized(pending) {
                mentionLeft(now())
                pending.toList().also { pending.clear() }
            }
            if (entries.isEmpty() || closed || !on) return
            // A log isn't worth stopping anything for, if this fails, for example because the phone is full.
            runCatching {
                open()
                val text = entries.joinToString("") { json.encodeToString(it) + "\n" }
                val file = fileFor(text.length)
                file.appendText(text)
                file.setLastModified(now())
                next += entries.size
            }.onFailure {
                // Maybe some of it was written. Then the numbers are wrong.
                opened = false
            }
        }
    }

    fun read(query: LogQuery): LogPage {
        synchronized(disk) {
            flush()
            val oldest = now() - days() * DAY_MS
            val found = ArrayList<LogEntry>()
            if (closed || !on) return LogPage(found, more = false)
            runCatching(::open)
            // What somebody who follows the log asks most of the time.
            if (query.after == next - 1) return LogPage(found, more = false)
            for ((first, file) in files().asReversed()) {
                if (query.before != null && first >= query.before) continue
                val lines = runCatching { file.readLines() }.getOrDefault(emptyList())
                for (i in lines.indices.reversed()) {
                    val n = first + i
                    if (query.before != null && n >= query.before) continue
                    if (n <= query.after) return LogPage(found, more = false)
                    // Much faster than reading all of it, if there are few.
                    if (query.errors && ERROR !in lines[i]) continue
                    val entry = runCatching { json.decodeFromString<LogEntry>(lines[i]) }.getOrNull() ?: continue
                    if (entry.time < oldest || (query.errors && !entry.error) || (!query.bots && entry.request?.bot == true)) continue
                    if (found.size >= query.limit) return LogPage(found, more = true)
                    found += entry.copy(n = n)
                }
            }
            return LogPage(found, more = false)
        }
    }

    /** Deletes what is too old, also if nothing new comes in. */
    fun tidy() {
        synchronized(disk) {
            if (closed) return
            if (!on) return clear()
            runCatching {
                open()
                val oldest = now() - days() * DAY_MS
                val files = files()
                var size = files.sumOf { it.second.length() }
                for ((_, file) in files) {
                    val length = file.length()
                    val last = file == files.last().second
                    if (length == 0L || (file.lastModified() >= oldest && (last || size <= maxBytes - maxBytes / FILES))) continue
                    file.delete()
                    size -= length
                    if (last) startOver()
                }
            }
        }
    }

    /** Deletes all of it. The numbers go on, so whoever follows the log doesn't miss what comes next. */
    fun clear() {
        synchronized(disk) {
            synchronized(pending) { pending.clear() }
            runCatching {
                if (closed || !dir.exists()) return
                open()
                files().forEach { it.second.delete() }
                startOver()
            }
        }
    }

    /** Deletes all of it for good. */
    fun close() {
        synchronized(disk) {
            closed = true
            dir.deleteRecursively()
        }
    }

    /** An empty file, whose name keeps the number. */
    private fun startOver() {
        current = null
        File(dir, "$next$SUFFIX").createNewFile()
    }

    private fun open() {
        if (opened) return
        dir.mkdirs()
        // With a line that was cut off when the app ended. The next entry goes into a new file.
        next = files().lastOrNull()?.let { (first, file) -> first + file.readLines().size } ?: 1
        current = null
        opened = true
    }

    private fun fileFor(more: Int): File {
        val time = now()
        current?.let { if (it.length() + more <= maxBytes / FILES && time - currentSince in 0 until DAY_MS) return it }
        return File(dir, "$next$SUFFIX").also {
            current = it
            currentSince = time
            it.createNewFile()
            tidy()
        }
    }

    /** With the numbers of their first entries, from the oldest to the newest. */
    private fun files(): List<Pair<Long, File>> = dir.listFiles().orEmpty()
        .mapNotNull { file -> file.name.removeSuffix(SUFFIX).toLongOrNull()?.let { it to file } }.sortedBy { it.first }

    /** Some of it comes from outside, such as the name of a release, and may end up in a terminal. */
    private fun plain(text: String) = text.take(MAX_TEXT).filter { it == '\n' || !it.isISOControl() }

    companion object {
        const val REQUEST = "request"
        const val WEBSITE = "website"
        const val OUTPUT = "output"
        const val PER_MINUTE = 600
        private const val SUFFIX = ".log"
        private const val FILES = 8
        private const val MAX_TEXT = 4_000
        private const val DAY_MS = 24 * 60 * 60 * 1000L

        /** Only stored if it's true. Inside of a text, the quotes would look different. */
        private const val ERROR = "\"error\":true"
    }
}
