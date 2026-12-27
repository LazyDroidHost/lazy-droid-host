package io.github.lazydroidhost.app.web

import io.ktor.http.ContentType
import io.ktor.http.defaultForFileExtension
import io.ktor.http.withCharset

/** Types that websites depend on. Browsers refuse modules, fonts and wasm with the wrong type. */
private val webTypes = mapOf(
    "html" to "text/html", "htm" to "text/html", "css" to "text/css", "txt" to "text/plain", "md" to "text/markdown",
    "js" to "text/javascript", "mjs" to "text/javascript", "json" to "application/json", "map" to "application/json",
    "webmanifest" to "application/manifest+json", "xml" to "application/xml", "wasm" to "application/wasm",
    "svg" to "image/svg+xml", "png" to "image/png", "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "gif" to "image/gif",
    "webp" to "image/webp", "avif" to "image/avif", "ico" to "image/x-icon",
    "woff" to "font/woff", "woff2" to "font/woff2", "ttf" to "font/ttf", "otf" to "font/otf",
    "mp4" to "video/mp4", "webm" to "video/webm", "mp3" to "audio/mpeg", "pdf" to "application/pdf", "zip" to "application/zip",
)

fun contentTypeOf(fileName: String): ContentType {
    val extension = fileName.substringAfterLast('.', "").lowercase()
    val type = webTypes[extension]?.let(ContentType::parse) ?: ContentType.defaultForFileExtension(extension)
    return if (type.contentType == "text") type.withCharset(Charsets.UTF_8) else type
}
