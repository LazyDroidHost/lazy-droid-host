package io.github.lazydroidhost.app.web

import java.io.File
import java.util.TreeMap

/**
 * The headers of a website: the [DEFAULTS], and what its own file `_headers` changes about them. The rules are in
 * docs/SITE-PACKAGE.md ("Headers of your own"), and work like those of Cloudflare and Netlify, so a file made for them does too.
 *
 * A line that can't be used never stops a website. It's left out, and [problems] says why.
 */
class HeaderRules private constructor(private val rules: List<Rule>, val problems: List<String>) {

    /** [remove] and the keys of [set] are in lower case. */
    private class Rule(val path: Regex) {
        val remove = mutableSetOf<String>()
        val set = linkedMapOf<String, Pair<String, String>>()
    }

    /**
     * The headers for a request path as sent by the client. The names don't care about upper and lower case.
     *
     * Without [https], browsers are never told to use it: they would look for pictures and styles where nobody answers.
     *
     * Unless it [isFile], browsers always ask again: what isn't there now can be there in the next version. With a rule for
     * long caching, they would remember for a year that it's missing.
     */
    fun of(rawPath: String, https: Boolean, isFile: Boolean = true): Map<String, String> {
        val defaults = if (https) HTTPS_DEFAULTS else DEFAULTS
        if (rules.isEmpty()) return defaults
        // Decoded, as for finding the file. Otherwise "/%61dmin/" would get around a rule for "/admin/".
        val path = SiteFiles.percentDecode(rawPath) ?: rawPath
        val headers = TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER).apply { putAll(defaults) }
        val own = mutableSetOf<String>()
        for (rule in rules) {
            if (!rule.path.matches(path)) continue
            rule.remove.forEach { headers.remove(it) }
            rule.set.forEach { (key, header) ->
                val before = headers[key].takeIf { key in own }
                headers[header.first] = if (before == null) header.second else "$before, ${header.second}"
                own += key
            }
        }
        if (!isFile) headers[CACHE] = DEFAULTS.getValue(CACHE)
        if (!https) headers.remove(POLICY)?.let(::withoutUpgrade)?.let { headers[POLICY] = it }
        return headers
    }

    /** All [problems] in one text for people, or null if there are none. */
    fun warning(): String? {
        if (problems.isEmpty()) return null
        val more = problems.size - SHOWN
        return "Not everything in the file $FILE can be used. " + problems.take(SHOWN).joinToString(" ") + if (more > 0) " And $more more." else ""
    }

    companion object {
        /** At the top of the website. Visitors can't open it. */
        const val FILE = "_headers"

        /** What every website gets if it doesn't say otherwise. Nothing in here should keep an ordinary website from working. */
        val DEFAULTS: Map<String, String> = TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER).apply {
            // Browsers ask every time whether their copy is still current.
            put(CACHE, "no-cache")
            put("X-Content-Type-Options", "nosniff")
            put("X-Frame-Options", "SAMEORIGIN")
            put("Referrer-Policy", "strict-origin-when-cross-origin")
        }

        /** Over HTTPS, browsers also get the rest of the page that way, whatever its links say. Without that, they block most of it. */
        private val HTTPS_DEFAULTS: Map<String, String> =
            TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER).apply { putAll(DEFAULTS); put(POLICY, UPGRADE) }

        private const val CACHE = "Cache-Control"
        private const val POLICY = "Content-Security-Policy"
        private const val UPGRADE = "upgrade-insecure-requests"
        private const val MAX_BYTES = 256 * 1024L
        private const val MAX_LINE = 8_000
        private const val MAX_RULES = 100
        private const val SHOWN = 3

        /** The server sets these itself, and an answer would be broken with other ones. A cookie would be the same for everybody. */
        private val RESERVED = setOf(
            "accept-ranges", "age", "allow", "alt-svc", "connection", "content-encoding", "content-length", "content-range", "content-type",
            "date", "etag", "keep-alive", "last-modified", "location", "proxy-connection", "server", "set-cookie", "te", "trailer",
            "transfer-encoding", "upgrade",
        )
        private const val NAME_SIGNS = "!#$%&'*+-.^_`|~"
        private val ADDRESS = Regex("[A-Za-z][A-Za-z0-9+.-]*://.*")
        private val WILD = Regex("""\*|:[A-Za-z][A-Za-z0-9_]*""")

        val NONE = HeaderRules(emptyList(), emptyList())

        /** The same policy without [UPGRADE], or null if nothing else is in it. A comma separates whole policies. */
        private fun withoutUpgrade(policies: String): String? {
            if (!policies.contains(UPGRADE, ignoreCase = true)) return policies
            return policies.split(',').map { policy ->
                policy.split(';').map { it.trim() }.filter { it.isNotEmpty() && !it.substringBefore(' ').equals(UPGRADE, ignoreCase = true) }.joinToString("; ")
            }.filter { it.isNotEmpty() }.joinToString(", ").ifEmpty { null }
        }

        /** Those of the website in the folder [root]. */
        fun read(root: File): HeaderRules {
            val file = File(root, FILE)
            if (!file.isFile) return NONE
            if (file.length() > MAX_BYTES) return HeaderRules(emptyList(), listOf("It's bigger than ${MAX_BYTES / 1024} KB."))
            return try {
                parse(file.readText())
            } catch (e: Exception) {
                HeaderRules(emptyList(), listOf("It can't be read (${e.message})."))
            }
        }

        fun parse(text: String): HeaderRules {
            val problems = mutableListOf<String>()
            // In alphabetical order, as on Cloudflare. So "/*" comes before "/blog/*", wherever they are in the file.
            val rules = TreeMap<String, Rule>()
            var pattern = ""
            var rule: Rule? = null
            // The lines below a path that can't be used belong to it. One problem for all of them is enough.
            var skipping = false
            text.removePrefix("\uFEFF").lineSequence().forEachIndexed { index, whole ->
                val line = whole.trim()
                fun problem(text: String) { problems += "Line ${index + 1}: $text" }
                when {
                    line.isEmpty() || line.startsWith("#") -> {}
                    line.length > MAX_LINE -> problem("It's longer than $MAX_LINE characters.")
                    line.startsWith("/") || ADDRESS.matches(line) -> {
                        pattern = line
                        val why = whyNot(line) ?: "There are more than $MAX_RULES paths.".takeIf { line !in rules && rules.size >= MAX_RULES }
                        why?.let(::problem)
                        skipping = why != null
                        rule = if (skipping) null else rules.getOrPut(line) { Rule(regex(line)) }
                    }
                    skipping -> {}
                    else -> {
                        val why = rule?.let { add(it, pattern, line) } ?: "There is no path above it, such as /*.".takeIf { rule == null }
                        why?.let(::problem)
                    }
                }
            }
            return HeaderRules(rules.values.toList(), problems)
        }

        /** Returns what is wrong with the path of a rule, or null. */
        private fun whyNot(pattern: String): String? = when {
            !pattern.startsWith("/") -> "A path has to start with /, without the address of the website."
            pattern.count { it == '*' } > 1 -> "A path can have only one *."
            SiteFiles.percentDecode(pattern) == null -> "This path has a % that doesn't belong there."
            else -> null
        }

        private fun regex(pattern: String): Regex {
            val whole = StringBuilder()
            var at = 0
            fun plain(end: Int) { if (end > at) whole.append(Regex.escape(SiteFiles.percentDecode(pattern.substring(at, end))!!)) }
            for (wild in WILD.findAll(pattern)) {
                plain(wild.range.first)
                whole.append(if (wild.value == "*") ".*" else "[^/]+")
                at = wild.range.last + 1
            }
            plain(pattern.length)
            // A path can have a line break in it, as %0A. Without this, it would get around the rule.
            return Regex(whole.toString(), RegexOption.DOT_MATCHES_ALL)
        }

        /** Takes the header in [line] into [rule]. Returns what is wrong with it, or null. */
        private fun add(rule: Rule, pattern: String, line: String): String? {
            val removes = line.startsWith("! ")
            val name = (if (removes) line.drop(2) else line.substringBefore(':')).trim()
            val value = if (removes) "" else line.substringAfter(':', "").trim()
            val key = name.lowercase()
            return when {
                !removes && ':' !in line -> "It needs a name and a value, such as X-Frame-Options: DENY."
                name.isEmpty() || !name.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in NAME_SIGNS } -> "This isn't the name of a header."
                key in RESERVED -> "$name can't be changed."
                removes -> null.also { rule.remove += key }
                value.isEmpty() -> "$name has no value."
                value.any { it !in ' '..'~' } -> "The value of $name has characters that aren't allowed in a header."
                WILD.findAll(pattern).any { (if (it.value == "*") ":splat" else it.value) in value } -> "$name can't have a part of the path in it."
                else -> null.also { rule.set[key] = name to (rule.set[key]?.let { "${it.second}, $value" } ?: value) }
            }
        }
    }
}
