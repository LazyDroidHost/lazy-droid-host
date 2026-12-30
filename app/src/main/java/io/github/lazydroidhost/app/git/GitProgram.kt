package io.github.lazydroidhost.app.git

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** What the git program should do. The same as `order` in `git/main.go`, which says more about it. */
@Serializable
internal class GitOrder(
    val `do`: String,
    val scheme: String = "", val host: String = "", val port: Int = 0, val path: String = "", val branch: String = "",
    val user: String = "", val password: String = "", val key: String = "", val passphrase: String = "", val fingerprint: String = "",
    val comment: String = "", val work: String = "", val target: String = "",
)

/** What it said. The same as `answer` in `git/main.go`. */
@Serializable
internal class GitAnswer(
    val error: String? = null, val detail: String = "", val fingerprint: String = "",
    val commit: String = "", val version: String = "", val name: String = "", val signature: String = "",
    val private: String = "", val public: String = "",
)

/** Does what an order says, and blocks until then. Throws IOException if that isn't possible at all. */
internal fun interface GitProgram {
    fun run(order: GitOrder): GitAnswer
}

/** The program from the folder `git/`, which is in the app as a "native library". It runs once for each order. */
internal class BundledGit(private val binary: File, private val home: File) : GitProgram {
    private val json = Json { ignoreUnknownKeys = true }

    override fun run(order: GitOrder): GitAnswer {
        if (!binary.exists()) throw IOException("this phone's processor isn't supported")
        home.mkdirs()
        val process = ProcessBuilder(binary.path).directory(home).redirectError(ProcessBuilder.Redirect.to(File("/dev/null"))).apply {
            environment().putAll(mapOf(
                "HOME" to home.path, "TMPDIR" to home.path,
                // The second one is from the time when only a new Android brought new certificates.
                "SSL_CERT_DIR" to "/apex/com.android.conscrypt/cacerts:/system/etc/security/cacerts",
                // An old phone has little memory, and this is a guest there.
                "GOMEMLIMIT" to "150MiB",
            ))
        }.start()
        try {
            // On its input, not as arguments, which would show up in the list of processes.
            process.outputStream.use { it.write(json.encodeToString(order).toByteArray()) }
            if (!process.waitFor(if (order.`do` == "fetch") FETCH_MINUTES else OTHER_MINUTES, TimeUnit.MINUTES)) throw IOException("the server is too slow")
            return json.decodeFromString<GitAnswer>(process.inputStream.reader().readText())
        } catch (e: IllegalArgumentException) {
            throw IOException("the git program ended with ${process.exitValue()}", e)
        } finally {
            process.destroyForcibly()
        }
    }

    private companion object {
        const val FETCH_MINUTES = 20L
        const val OTHER_MINUTES = 2L
    }
}
