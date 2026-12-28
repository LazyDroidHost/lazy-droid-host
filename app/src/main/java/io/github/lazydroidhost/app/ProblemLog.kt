package io.github.lazydroidhost.app

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

enum class ProblemSource { SERVER, TUNNEL, UPDATES, PROGRAM }

/**
 * Something that went wrong at [since]. [until] is null while it goes on. [site] is the ID of the website,
 * or null for the tunnel that all of them share.
 */
@Serializable
data class Problem(
    val source: ProblemSource,
    val message: String,
    val since: Long,
    val until: Long? = null,
    val site: String? = null,
)

/**
 * Remembers the last problems, also across restarts. Nobody watches a phone in a drawer, so by the time
 * somebody looks, most problems have solved themselves.
 */
class ProblemLog(
    private val file: File,
    /** Hears about each problem that is new, has another message, or is solved. Also about the short ones. */
    private val onChange: (Problem) -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _problems = MutableStateFlow(
        runCatching { json.decodeFromString<List<Problem>>(file.readText()) }.getOrDefault(emptyList()).map {
            // From before there could be several websites.
            if (it.site == null && it.source != ProblemSource.TUNNEL) it.copy(site = SiteSettings.FIRST) else it
        },
    )

    /** Newest first. */
    val problems: StateFlow<List<Problem>> = _problems.asStateFlow()

    /**
     * Says how [source] of [site] is doing. A null [message] means that all is well. With [vague], the message
     * doesn't replace a better one of the same problem.
     */
    @Synchronized
    fun report(source: ProblemSource, message: String?, vague: Boolean = false, site: String? = null) {
        val before = _problems.value
        val open = before.firstOrNull { it.source == source && it.site == site && it.until == null }
        val after = when {
            open == null && message == null -> return
            open == null -> listOf(Problem(source, message!!, now(), site = site).also(onChange)) + before
            message == null -> {
                val end = now()
                onChange(open.copy(until = end))
                // A phone that changes networks is offline for a moment. That's not worth remembering.
                if (end - open.since < WORTH_REMEMBERING_MS) before - open
                else before.map { if (it === open) it.copy(until = end) else it }
            }
            vague || message == open.message -> return
            else -> before.map { if (it === open) it.copy(message = message).also(onChange) else it }
        }.take(KEEP)
        save(after)
    }

    /** For a website that was removed. */
    @Synchronized
    fun forget(site: String) = save(_problems.value.filter { it.site != site })

    private fun save(after: List<Problem>) {
        _problems.value = after
        // Not worth stopping anything for, if this fails.
        runCatching {
            val temp = File(file.path + ".tmp")
            temp.writeText(json.encodeToString(after))
            temp.renameTo(file)
        }
    }

    private companion object {
        const val KEEP = 10
        const val WORTH_REMEMBERING_MS = 30_000L
    }
}
