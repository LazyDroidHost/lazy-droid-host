package io.github.lazydroidhost.app.program

import io.github.lazydroidhost.app.deploy.RefusedException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The `ldh.json` of a web app. Fields that this version doesn't know are ignored, unless the web app can't run without them. */
@Serializable
data class ProgramManifest(
    /** The path of the program in the package. `{abi}` stands for the kind of processor, such as arm64-v8a. */
    val program: String,
    val name: String? = null,
    /** What the user should fill in. Not possible yet. */
    val settings: List<JsonElement> = emptyList(),
)

/** Checks an unpacked `ldh-app.zip` by the rules in docs/WEB-APPS.md. */
class ProgramPackage(
    /** The kinds of processors this phone can work with, the best one first. */
    private val abis: List<String>,
) {
    /** The path of the program for this phone. Throws [RefusedException] if there is none that can run. */
    fun program(folder: File): String {
        val manifest = try {
            json.decodeFromString<ProgramManifest>(File(folder, MANIFEST).readText())
        } catch (e: IllegalArgumentException) {
            throw RefusedException("$MANIFEST can't be read: ${e.message?.lineSequence()?.first()?.take(200)}")
        }
        if (manifest.settings.isNotEmpty()) throw RefusedException("It has settings to fill in, which this version of LazyDroidHost doesn't know yet.")
        val path = manifest.program
        if (path.split('/').any { it.isEmpty() || it == ".." || it == "." } || '\\' in path) {
            throw RefusedException("\"program\" in $MANIFEST has to be a path in the package, like bin/server.")
        }
        // For each kind of processor, or only for one.
        val paths = abis.map { path.replace(ABI, it) }.distinct()
        val found = paths.filter { File(folder, it).isFile }
        if (found.isEmpty()) throw RefusedException("It has no program at ${paths.first()}.")
        val problems = found.associateWith { problem(File(folder, it)) }
        return problems.entries.firstOrNull { it.value == null }?.key ?: throw RefusedException(problems.values.first()!!)
    }

    /** Why this phone can't start [file], or null if it can. */
    private fun problem(file: File): String? {
        val head = ByteArray(HEAD).also { bytes -> file.inputStream().use { if (it.read(bytes) < HEAD) return NOT_ANDROID } }
        if (!head.copyOf(4).contentEquals(byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte()))) return NOT_ANDROID
        val numbers = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
        val abi = MACHINES[numbers.getShort(18).toInt() and 0xFFFF]
        return when {
            abi !in abis -> "Its program is for another kind of processor (${abi ?: "unknown"}). This phone needs ${abis.first()}."
            // Android's linker doesn't start any other type.
            numbers.getShort(16).toInt() != SHARED -> NOT_ANDROID
            else -> null
        }
    }

    companion object {
        const val MANIFEST = "ldh.json"
        private const val ABI = "{abi}"
        private const val HEAD = 20
        private const val SHARED = 3
        private const val NOT_ANDROID = "Its program isn't built for Android. The guide to web apps says how."
        private val MACHINES = mapOf(183 to "arm64-v8a", 40 to "armeabi-v7a", 62 to "x86_64", 3 to "x86")
        private val json = Json { ignoreUnknownKeys = true }
    }
}
