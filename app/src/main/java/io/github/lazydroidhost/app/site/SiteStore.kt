package io.github.lazydroidhost.app.site

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

/** An installed version of a site. [folder] is its name on disk, [tag] the release it came from. */
@Serializable
data class SiteVersion(
    val folder: String,
    val repo: String,
    val tag: String,
    val sha256: String,
    val installedAt: Long,
)

/**
 * Where a site's versions are kept:
 *
 * ```
 * sites/<id>/<folder>/       the files of one version, never changed after the install
 * sites/<id>/<folder>.json   its SiteVersion, written last: without it, the folder is a leftover
 * sites/<id>/current         the name of the live folder
 * ```
 *
 * Until a version is live, the welcome page is served.
 */
class SiteStore(filesDir: File, siteId: String) {
    val home = File(filesDir, "sites/$siteId")
    val welcome = File(filesDir, WELCOME)
    private val pointer = File(home, "current")
    private val incoming = File(home, ".incoming")
    private val json = Json { ignoreUnknownKeys = true }

    /** The folder to serve. Asked on every request, so it only reads the pointer. */
    fun currentRoot(): File = currentFolder() ?: welcome

    private fun currentFolder(): File? =
        runCatching { pointer.readText().trim() }.getOrNull()
            ?.takeIf(FOLDER_NAME::matches)
            ?.let { File(home, it) }
            ?.takeIf { File(it, "index.html").isFile }

    fun current(): SiteVersion? = currentFolder()?.let { folder -> versions().firstOrNull { it.folder == folder.name } }

    /** The installed versions, newest first. */
    fun versions(): List<SiteVersion> =
        home.listFiles { file -> file.name.endsWith(".json") }.orEmpty()
            .mapNotNull { runCatching { json.decodeFromString<SiteVersion>(it.readText()) }.getOrNull() }
            .filter { FOLDER_NAME.matches(it.folder) && File(home, "${it.folder}/index.html").isFile }
            .sortedByDescending { it.installedAt }

    /** An empty folder to unpack into, after clearing what an interrupted install left behind. */
    fun startInstall(): File {
        val known = versions().map { it.folder }.toSet()
        home.listFiles().orEmpty()
            .filter { it.isDirectory && it.name !in known && it != currentFolder() }
            .forEach { it.deleteRecursively() }
        if (!incoming.mkdirs()) throw IOException("Can't write to the app's storage")
        return incoming
    }

    /** Keeps what was unpacked into [startInstall]'s folder as a version. It isn't live yet. */
    fun finishInstall(repo: String, tag: String, sha256: String, now: Long): SiteVersion {
        // The checksum in the name keeps a corrected file under the same tag apart from the first one.
        val readable = tag.replace(Regex("[^A-Za-z0-9._-]"), "_").trimStart('.', '_', '-').take(60).ifEmpty { "version" }
        val version = SiteVersion("$readable-${sha256.take(8)}", repo, tag, sha256, now)
        val folder = File(home, version.folder)
        // Same name means same checksum, so the files are the same as well.
        if (folder.isDirectory) incoming.deleteRecursively()
        else if (!incoming.renameTo(folder)) throw IOException("Can't write to the app's storage")
        write(File(home, "${version.folder}.json"), json.encodeToString(version))
        return version
    }

    fun abandonInstall() {
        incoming.deleteRecursively()
    }

    /** Makes a version live. Visitors get it from their next request on. */
    fun activate(version: SiteVersion) {
        check(File(home, "${version.folder}/index.html").isFile) { "${version.tag} is gone" }
        write(pointer, version.folder)
    }

    /** Deletes all but the newest [keep] versions. The live one always stays. */
    fun prune(keep: Int = 3) {
        val live = currentFolder()?.name
        versions().drop(keep).filter { it.folder != live }.forEach {
            File(home, "${it.folder}.json").delete()
            File(home, it.folder).deleteRecursively()
        }
    }

    /** Replaces a file in one step, so a crash or a flat battery leaves either the old or the new one. */
    fun write(file: File, text: String) {
        val temp = File(file.parentFile, ".${file.name}.tmp")
        temp.outputStream().use {
            it.write(text.toByteArray())
            it.fd.sync()
        }
        if (!temp.renameTo(file)) throw IOException("Can't write to the app's storage")
    }

    companion object {
        /** The folder with the welcome page, shared by all websites. */
        const val WELCOME = "welcome"

        /** Starts with a letter or digit, so it can't be "..", a hidden folder or a path. */
        private val FOLDER_NAME = Regex("[A-Za-z0-9][A-Za-z0-9._-]*")
    }
}
