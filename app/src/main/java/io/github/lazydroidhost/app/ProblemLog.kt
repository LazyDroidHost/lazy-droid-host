package io.github.lazydroidhost.app

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

enum class ProblemSource { SERVER, TUNNEL, UPDATES }

/** Something that went wrong at [since]. [until] is null while it goes on. */
@Serializable
data class Problem(val source: ProblemSource, val message: String, val since: Long, val until: Long? = null)

/**
 * Remembers the last problems, also across restarts. Nobody watches a phone in a drawer, so by the time
 * somebody looks, most problems have solved themselves.
 */
class ProblemLog(private val file: File, private val now: () -> Long = System::currentTimeMillis) {
    private val json = Json { ignoreUnknownKeys = true }
    private val _problems = MutableStateFlow(
        runCatching { json.decodeFromString<List<Problem>>(file.readText()) }.getOrDefault(emptyList()),
    )

    /** Newest first. */
    val problems: StateFlow<List<Problem>> = _problems.asStateFlow()

    /**
     * Says how [source] is doing. A null [message] means that all is well. With [vague], the message
     * doesn't replace a better one of the same problem.
     */
    @Synchronized
    fun report(source: ProblemSource, message: String?, vague: Boolean = false) {
        val before = _problems.value
        val open = before.firstOrNull { it.source == source && it.until == null }
        val after = when {
            open == null && message == null -> return
            open == null -> listOf(Problem(source, message!!, now())) + before
            message == null -> {
                val end = now()
                // A phone that changes networks is offline for a moment. That's not worth remembering.
                if (end - open.since < WORTH_REMEMBERING_MS) before - open
                else before.map { if (it === open) it.copy(until = end) else it }
            }
            vague || message == open.message -> return
            else -> before.map { if (it === open) it.copy(message = message) else it }
        }.take(KEEP)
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
