package io.github.lazydroidhost.app.web

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

/** What a request path leads to. */
sealed interface Resolved {
    /** With [standsIn], it isn't the file of this address: the single-page app decides what the address means. */
    data class Page(val file: File, val standsIn: Boolean = false) : Resolved

    /** The folder exists, but its address has to end in a slash or the page's relative links break. */
    data class Redirect(val path: String) : Resolved

    /** Nothing there. [page] is the site's own 404 page, if it has one. */
    data class Missing(val page: File?) : Resolved
}

/**
 * Finds the file for a request path, by the rules in docs/SITE-PACKAGE.md ("How files are served").
 * Free of Android and HTTP types, so the rules can be unit tested.
 */
class SiteFiles(val root: File, private val singlePageApp: Boolean = false) {

    /** [rawPath] is the path as sent by the client: percent-encoded, starting with "/", no query. */
    fun resolve(rawPath: String): Resolved {
        val segments = segments(rawPath) ?: return missing()
        // .well-known holds files that are meant to be public, such as security.txt.
        if (segments.firstOrNull() != WELL_KNOWN && segments.any { it.startsWith(".") }) return missing()
        // Meant for the server, not for visitors.
        if (segments == listOf(HeaderRules.FILE)) return missing()

        val target = segments.fold(root) { dir, name -> File(dir, name) }
        val wantsFolder = rawPath.endsWith("/")
        val index = File(target, INDEX)
        return when {
            wantsFolder -> if (servable(index)) Resolved.Page(index) else missingPage()
            servable(target) -> Resolved.Page(target)
            servable(index) -> Resolved.Redirect(rawPath.trimEnd('/') + "/")
            else -> {
                val html = File(target.parentFile, target.name + ".html")
                if (servable(html)) Resolved.Page(html) else missingPage()
            }
        }
    }

    /** In single-page app mode, the app itself decides what an unknown address means. */
    private fun missingPage(): Resolved {
        val index = File(root, INDEX)
        return if (singlePageApp && servable(index)) Resolved.Page(index, standsIn = true) else missing()
    }

    private fun missing() = Resolved.Missing(File(root, NOT_FOUND).takeIf(::servable))

    /** Packages with links are refused on install. This is the second lock on the same door. */
    private fun servable(file: File) =
        file.isFile && file.canonicalPath.startsWith(root.canonicalPath + File.separator)

    companion object {
        private const val INDEX = "index.html"
        private const val NOT_FOUND = "404.html"
        private const val WELL_KNOWN = ".well-known"

        /** The decoded parts of a path, or null if it's malformed or tries to leave the site's folder. */
        internal fun segments(rawPath: String): List<String>? {
            if (!rawPath.startsWith("/")) return null
            val trimmed = rawPath.removePrefix("/").removeSuffix("/")
            if (trimmed.isEmpty()) return if (rawPath == "/") emptyList() else null
            // Decoded one part at a time, so an encoded slash can't turn into a separator.
            return trimmed.split('/').map { part ->
                val name = percentDecode(part) ?: return null
                if (name.isEmpty() || name == "." || name == "..") return null
                if (name.any { it == '/' || it == '\\' || it.isISOControl() }) return null
                name
            }
        }

        /** Percent-decoding as UTF-8. Unlike URLDecoder, a "+" stays a "+". Null if malformed. */
        internal fun percentDecode(text: String): String? {
            if ('%' !in text) return text
            val bytes = ByteArrayOutputStream()
            var i = 0
            while (i < text.length) {
                if (text[i] == '%') {
                    val hex = text.substring(i + 1, minOf(i + 3, text.length))
                    if (hex.length != 2 || !hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
                    bytes.write(hex.toInt(16))
                    i += 3
                } else {
                    val end = text.indexOf('%', i).let { if (it < 0) text.length else it }
                    bytes.write(text.substring(i, end).toByteArray())
                    i = end
                }
            }
            return try {
                Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray())).toString()
            } catch (_: CharacterCodingException) {
                null
            }
        }
    }
}
