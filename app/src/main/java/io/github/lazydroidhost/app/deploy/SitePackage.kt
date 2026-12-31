package io.github.lazydroidhost.app.deploy

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipException
import java.util.zip.ZipFile

/** Unpacks a `site.zip` or `ldh-app.zip` by the rules in docs/SITE-PACKAGE.md. */
class SitePackage(
    private val maxFiles: Int = 20_000,
    private val maxBytes: Long = 1024L * 1024 * 1024,
    private val maxDepth: Int = 50,
) {
    /** Unpacks [zip] into the empty folder [target]. Throws [RefusedException] if it breaks a rule, or has no file [first] at the top. */
    fun unpack(zip: File, target: File, first: String = "index.html") {
        try {
            refuseLinksAndEncryption(zip)
            ZipFile(zip).use { unpack(it, target) }
        } catch (e: ZipException) {
            // Android itself also refuses some names here, such as those with "..".
            throw RefusedException("It isn't a valid zip file (${e.message}).")
        } catch (_: IllegalArgumentException) {
            throw RefusedException("It has a file name that isn't UTF-8.")
        }
        if (!File(target, first).isFile) {
            val folder = target.listFiles()?.singleOrNull()?.takeIf { File(it, first).isFile }
            throw RefusedException(
                if (folder == null) "There is no $first at the top of the zip."
                else "$first is inside the folder \"${folder.name}\". Zip the folder's contents instead.",
            )
        }
    }

    private fun unpack(zip: ZipFile, target: File) {
        if (zip.size() > maxFiles) throw tooMany()
        val entries = zip.entries().toList()
        // Only an early hint, because a zip can lie about sizes. The real limit is below.
        val claimed = entries.sumOf { it.size.coerceAtLeast(0) }
        if (claimed > maxBytes) throw tooBig()
        if (claimed + SPARE_BYTES > target.usableSpace) throw NotNowException("There isn't enough free space on this phone.")

        var written = 0L
        // Folders count too: a zip can have a long path for each file, and so make many more of them than it has entries.
        var created = 0
        fun count() { if (++created > maxFiles) throw tooMany() }
        val buffer = ByteArray(64 * 1024)
        for (entry in entries) {
            val parts = entry.name.removeSuffix("/").split('/').filter { it != "." }
            if (parts.any { it.isEmpty() || it == ".." || it.any { c -> c == '\\' || c.isISOControl() } }) {
                throw RefusedException("It has a file with an unsafe path: ${entry.name.take(100)}")
            }
            if (parts.size > maxDepth) throw RefusedException("It has folders nested more than $maxDepth levels deep.")
            val folders = if (entry.isDirectory) parts else parts.dropLast(1)
            val folder = folders.fold(target) { parent, name ->
                File(parent, name).also {
                    if (!it.isDirectory) {
                        count()
                        if (!it.mkdir()) throw clash(entry.name)
                    }
                }
            }
            if (entry.isDirectory) continue
            // Without a name, such as ".", it would be the folder itself.
            val file = File(folder, parts.lastOrNull() ?: throw clash(entry.name))
            count()
            if (!file.createNewFile()) throw clash(entry.name)
            zip.getInputStream(entry).use { input ->
                file.outputStream().use { output ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        written += read
                        if (written > maxBytes) throw tooBig()
                        output.write(buffer, 0, read)
                    }
                }
            }
        }
    }

    private fun clash(name: String) = RefusedException("It has the same path twice: ${name.take(100)}")
    private fun tooMany() = RefusedException("It has more than $maxFiles files.")
    private fun tooBig() = RefusedException("It unpacks to more than ${maxBytes / (1024 * 1024)} MB.")

    /**
     * Java's ZipFile doesn't tell which entries are symbolic links, so this reads the zip's list of files
     * itself. A link would only become a small text file, but a site that needs links would be broken.
     */
    private fun refuseLinksAndEncryption(zip: File) = RandomAccessFile(zip, "r").use { file ->
        val tail = ByteArray(minOf(file.length(), END_SIZE + 65_535L).toInt())
        file.seek(file.length() - tail.size)
        file.readFully(tail)
        val end = little(tail)
        val at = (tail.size - END_SIZE downTo 0).firstOrNull { end.getInt(it) == END_SIGNATURE }
            ?: throw ZipException("no end record")
        val size = end.getInt(at + 12).toLong() and 0xFFFFFFFFL
        val offset = end.getInt(at + 16).toLong() and 0xFFFFFFFFL
        if (offset + size > file.length() || size > MAX_LIST) throw ZipException("bad list of files")

        val bytes = ByteArray(size.toInt())
        file.seek(offset)
        file.readFully(bytes)
        val list = little(bytes)
        var pos = 0
        while (pos + ENTRY_SIZE <= bytes.size && list.getInt(pos) == ENTRY_SIGNATURE) {
            val madeOnUnix = bytes[pos + 5].toInt() == 3
            val fileType = (list.getInt(pos + 38) ushr 16) and 0xF000
            if (madeOnUnix && fileType == 0xA000) throw RefusedException("It has symbolic links.")
            if (list.getShort(pos + 8).toInt() and 1 != 0) throw RefusedException("It is encrypted.")
            pos += ENTRY_SIZE + ushort(list, pos + 28) + ushort(list, pos + 30) + ushort(list, pos + 32)
        }
    }

    private fun little(bytes: ByteArray) = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    private fun ushort(buffer: ByteBuffer, at: Int) = buffer.getShort(at).toInt() and 0xFFFF

    private companion object {
        const val SPARE_BYTES = 50L * 1024 * 1024
        const val MAX_LIST = 64L * 1024 * 1024
        const val END_SIZE = 22
        const val END_SIGNATURE = 0x06054b50
        const val ENTRY_SIZE = 46
        const val ENTRY_SIGNATURE = 0x02014b50
    }
}
