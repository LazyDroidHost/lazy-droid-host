package io.github.lazydroidhost.app.deploy

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

fun zipOf(target: File, vararg files: Pair<String, String>): File {
    ZipOutputStream(target.outputStream()).use { zip ->
        for ((name, content) in files) {
            zip.putNextEntry(ZipEntry(name))
            if (!name.endsWith("/")) zip.write(content.toByteArray())
            zip.closeEntry()
        }
    }
    return target
}

/** Changes the entry of [name] in the zip's list of files, for what Java's writer can't produce. */
fun File.patchEntry(name: String, change: (bytes: ByteArray, entryStart: Int) -> Unit) = apply {
    val bytes = readBytes()
    val wanted = name.toByteArray()
    val start = (0..bytes.size - 46 - wanted.size).first { i ->
        bytes[i] == 'P'.code.toByte() && bytes[i + 1] == 'K'.code.toByte() && bytes[i + 2].toInt() == 1 && bytes[i + 3].toInt() == 2 &&
            wanted.indices.all { bytes[i + 46 + it] == wanted[it] }
    }
    change(bytes, start)
    writeBytes(bytes)
}
