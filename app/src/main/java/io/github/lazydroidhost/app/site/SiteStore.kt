package io.github.lazydroidhost.app.site

import io.github.lazydroidhost.app.program.ProgramPackage
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

/** An installed version of a site. [folder] is its name on disk, [tag] the release it came from, or what a commit message calls it. */
@Serializable
data class SiteVersion(
    val folder: String,
    val repo: String,
    val tag: String,
    val sha256: String,
    val installedAt: Long,
    /** The fingerprint of the key that signed it. Only web apps with a program have one, unless the user allows unsigned ones. */
    val signer: String? = null,
    /** Set for a web app without a [signer]. Versions up to beta 23 only knew signed ones. */
    val unsigned: Boolean = false,
    /** The start of the commit's number, if it came from a branch. */
    val commit: String? = null,
    /** What in it can't be used, although it works. In words, for the user. */
    val warning: String? = null,
) {
    /** What its source calls it. Two versions can have the same [tag] in a commit message, but not this. */
    val sourceTag get() = commit ?: tag

    /** Whether it's a web app with a program, not just files to show. */
    val isProgram get() = signer != null || unsigned
}

/**
 * A new version of a web app that has to prove itself. If it doesn't, the version before it comes back, with the data as it was.
 * On disk, because the phone can go off at any moment.
 */
@Serializable
data class Trial(
    /** Names the copy of the data. Never the same twice, so an old copy is never taken for a new one. */
    val copy: String,
    /** The folders of the version before, and of the new one. */
    val from: String,
    val to: String,
    /** What the new release consisted of, and what was installed last before it. */
    val identity: String,
    val installedBefore: String? = null,
    /** It didn't work: [from] is live again, and its data has to be put back before it starts. */
    val back: Boolean = false,
)

/**
 * Where a site's versions are kept:
 *
 * ```
 * sites/<id>/<folder>/       the files of one version, never changed after the install
 * sites/<id>/<folder>.json   its SiteVersion, written last: without it, the folder is a leftover
 * sites/<id>/current         the name of the live folder
 * sites/<id>/trial           the Trial of the live version, if there is one
 * ```
 *
 * Until a version is live, the welcome page is served.
 */
class SiteStore(filesDir: File, siteId: String) {
    val home = File(filesDir, "sites/$siteId")
    val welcome = File(filesDir, WELCOME)
    private val pointer = File(home, "current")
    private val incoming = File(home, ".incoming")
    private val trialFile = File(home, "trial")
    private val json = Json { ignoreUnknownKeys = true }

    /** The folder to serve. Asked on every request, so it only reads the pointer. A web app has its own way to answer. */
    fun currentRoot(): File = currentFolder()?.takeIf { File(it, "index.html").isFile } ?: welcome

    private fun currentFolder(): File? =
        runCatching { pointer.readText().trim() }.getOrNull()
            ?.takeIf(FOLDER_NAME::matches)
            ?.let { File(home, it) }
            ?.takeIf(::isWhole)

    fun current(): SiteVersion? = currentFolder()?.let { folder -> versions().firstOrNull { it.folder == folder.name } }

    /** The installed versions, newest first. */
    fun versions(): List<SiteVersion> =
        home.listFiles { file -> file.name.endsWith(".json") }.orEmpty()
            .mapNotNull { runCatching { json.decodeFromString<SiteVersion>(it.readText()) }.getOrNull() }
            .filter { FOLDER_NAME.matches(it.folder) && isWhole(File(home, it.folder)) }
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
    fun finishInstall(repo: String, tag: String, sha256: String, now: Long, signer: String? = null, unsigned: Boolean = false, commit: String? = null, warning: String? = null): SiteVersion {
        // The checksum in the name keeps a corrected file under the same tag apart from the first one.
        val readable = tag.replace(Regex("[^A-Za-z0-9._-]"), "_").trimStart('.', '_', '-').take(60).ifEmpty { "version" }
        val version = SiteVersion("$readable-${sha256.take(8)}", repo, tag, sha256, now, signer, unsigned, commit, warning)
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

    fun folderOf(version: SiteVersion) = File(home, version.folder)

    /** Makes a version live. Visitors get it from their next request on. With [trial], it has to prove itself first. */
    fun activate(version: SiteVersion, trial: Trial? = null) {
        check(isWhole(File(home, version.folder))) { "${version.tag} is gone" }
        // First the trial: without its version being live, it means nothing.
        if (trial != null) write(trialFile, json.encodeToString(trial))
        write(pointer, version.folder)
        if (trial == null) trialFile.delete()
    }

    /** The trial that goes on right now. */
    fun trial(): Trial? = runCatching { json.decodeFromString<Trial>(trialFile.readText()) }.getOrNull()
        ?.takeIf { (if (it.back) it.from else it.to) == currentFolder()?.name }

    fun endTrial() { trialFile.delete() }

    /** Deletes all but the newest [keep] versions. The live one always stays, and so does the one that may have to come back. */
    fun prune(keep: Int = 3) {
        val needed = setOf(currentFolder()?.name, trial()?.from)
        versions().drop(keep).filter { it.folder !in needed }.forEach(::delete)
    }

    fun delete(version: SiteVersion) {
        File(home, "${version.folder}.json").delete()
        File(home, version.folder).deleteRecursively()
    }

    /** The first page of a website, or the description of a web app. */
    private fun isWhole(folder: File) = File(folder, "index.html").isFile || File(folder, ProgramPackage.MANIFEST).isFile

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
