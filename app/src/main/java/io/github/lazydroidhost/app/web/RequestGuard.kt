package io.github.lazydroidhost.app.web

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Hands the requests of one connection on to a web server on this phone, but only as long as their headers have a normal size.
 *
 * Ktor's CIO engine keeps all headers of a request in memory, however many there are. One visitor could fill it up that way.
 */
object RequestGuard {
    /** For the first line and all headers of a request together. */
    const val MAX_HEADER_BYTES = 64 * 1024

    private const val MAX_CHUNK_LINE_BYTES = 8 * 1024
    private const val BUFFER_BYTES = 16 * 1024
    private const val LF = '\n'.code
    private val TOO_LARGE = "HTTP/1.1 431 Request Header Fields Too Large\r\nConnection: close\r\nContent-Length: 0\r\n\r\n".toByteArray(Charsets.ISO_8859_1)

    /**
     * Copies from [input] to [backend] until the visitor has said everything, or sends something that can't go on.
     * [client] is only for the answer to a first request with too many headers: later, the web server may be writing there.
     */
    fun forwardRequests(input: InputStream, backend: OutputStream, client: OutputStream, maxHeaderBytes: Int = MAX_HEADER_BYTES) {
        try {
            val source = BufferedInputStream(input, BUFFER_BYTES)
            var requestsForwarded = 0
            while (true) {
                val head = when (val block = source.readBlock(maxHeaderBytes)) {
                    is Block.Complete -> block.bytes
                    Block.Ended -> return
                    Block.TooLarge -> {
                        if (requestsForwarded == 0) {
                            client.write(TOO_LARGE)
                            client.flush()
                        }
                        return
                    }
                }
                val headers = Head(head)
                val upgrade = headers.asksForUpgrade()
                backend.write(if (upgrade) headers.withoutKeepAlive() else head)
                backend.flush()
                requestsForwarded++
                // What follows isn't HTTP anymore. If the web server refuses, it ends the connection, and nothing gets past the limit.
                if (upgrade) return source.copyAll(backend)

                val lengths = headers.values("Content-Length")
                when {
                    headers.values("Transfer-Encoding").any { it.contains("chunked", ignoreCase = true) } ->
                        if (!source.copyChunks(backend, maxHeaderBytes)) return
                    lengths.isNotEmpty() -> {
                        val length = lengths.flatMap { it.split(',') }.map { it.trim().toLongOrNull() }.distinct().singleOrNull()
                        if (length == null || length < 0 || !source.copy(length, backend)) return
                    }
                }
            }
        } catch (_: IOException) {
            // One side is gone.
        }
    }

    private sealed interface Block {
        class Complete(val bytes: ByteArray) : Block
        data object Ended : Block
        data object TooLarge : Block
    }

    /** Reads up to and with the next empty line. */
    private fun InputStream.readBlock(maxBytes: Int): Block {
        val block = ByteArrayOutputStream()
        while (true) {
            val before = block.size()
            if (!readLine(block, maxBytes)) return if (block.size() > maxBytes) Block.TooLarge else Block.Ended
            val length = block.size() - before
            if (length == 1) return Block.Complete(block.toByteArray())
            if (length == 2) {
                val bytes = block.toByteArray()
                if (bytes[before] == '\r'.code.toByte()) return Block.Complete(bytes)
            }
        }
    }

    /** Appends a line with its end to [to]. False if the visitor left, or if [to] now has more than [maxBytes]. */
    private fun InputStream.readLine(to: ByteArrayOutputStream, maxBytes: Int): Boolean {
        while (true) {
            val byte = read()
            if (byte < 0) return false
            to.write(byte)
            if (to.size() > maxBytes) return false
            if (byte == LF) return true
        }
    }

    /** The first line and the headers of a request, to find out where it ends. */
    private class Head(bytes: ByteArray) {
        private val first: String
        private val headers: List<String>

        init {
            // This character set keeps every byte as it is.
            val lines = String(bytes, Charsets.ISO_8859_1).split('\n')
            first = lines.first()
            headers = lines.drop(1)
        }

        fun values(name: String): List<String> = headers.filter { it.isHeader(name) }.map { it.substring(name.length + 1).trim() }

        /** Whether the visitor wants to go on with something else than HTTP on this connection, for example a WebSocket. */
        fun asksForUpgrade() = first.startsWith("GET ") && values("Upgrade").any { it.isNotEmpty() } &&
            values("Connection").any { value -> value.split(',').any { it.trim().equals("upgrade", ignoreCase = true) } }

        /** The same request, but if the web server refuses the upgrade, it ends the connection instead of waiting for the next request. */
        fun withoutKeepAlive(): ByteArray =
            (listOf(first, "Connection: Upgrade, close\r") + headers.filterNot { it.isHeader("Connection") }).joinToString("\n").toByteArray(Charsets.ISO_8859_1)

        private fun String.isHeader(name: String) = length > name.length && this[name.length] == ':' && startsWith(name, ignoreCase = true)
    }

    /** False if that was the end of the connection. */
    private fun InputStream.copyChunks(backend: OutputStream, maxTrailerBytes: Int): Boolean {
        while (true) {
            val line = ByteArrayOutputStream()
            if (!readLine(line, MAX_CHUNK_LINE_BYTES)) return false
            val text = String(line.toByteArray(), Charsets.ISO_8859_1)
            // Between quotes, a line break doesn't end the line for Ktor. Then the two would disagree on where the next request begins.
            if ('"' in text) return false
            val size = text.substringBefore(';').trim().toLongOrNull(16)
            if (size == null || size < 0) return false
            backend.write(line.toByteArray())
            if (size == 0L) break
            if (!copy(size, backend)) return false
            val end = ByteArrayOutputStream()
            if (!readLine(end, 2)) return false
            backend.write(end.toByteArray())
            backend.flush()
        }
        val trailers = readBlock(maxTrailerBytes) as? Block.Complete ?: return false
        backend.write(trailers.bytes)
        backend.flush()
        return true
    }

    /** Copies exactly [length] bytes. False if the visitor left before that. */
    private fun InputStream.copy(length: Long, backend: OutputStream): Boolean {
        val buffer = ByteArray(BUFFER_BYTES)
        var left = length
        while (left > 0) {
            val read = read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            if (read < 0) return false
            backend.write(buffer, 0, read)
            backend.flush()
            left -= read
        }
        return true
    }

    private fun InputStream.copyAll(backend: OutputStream) {
        val buffer = ByteArray(BUFFER_BYTES)
        while (true) {
            val read = read(buffer)
            if (read < 0) return
            backend.write(buffer, 0, read)
            backend.flush()
        }
    }
}
