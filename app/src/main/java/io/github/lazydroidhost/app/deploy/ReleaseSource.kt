package io.github.lazydroidhost.app.deploy

import java.io.File

/** A file of a release, usually its `site.zip`. */
data class SiteAsset(val sha256: String, val size: Long?, val name: String = SITE_ZIP) {
    /** Whether it's a web app with a program, not just files to show. */
    val isProgram get() = name == PROGRAM_ZIP

    companion object {
        const val SITE_ZIP = "site.zip"
        const val PROGRAM_ZIP = "ldh-app.zip"
    }
}

/** Something is wrong with the package itself, so trying the same file again is pointless. */
class RefusedException(message: String) : Exception(message)

/** Can't go on for now, for a reason worth showing. The next check may succeed. */
open class NotNowException(message: String) : Exception(message)

/** The web app [tag] isn't signed. Its makers may still do that, or the user allows it. */
class UnsignedException(val tag: String) :
    NotNowException("$tag has no signature yet. To run it anyway, allow unsigned releases under Settings.")

/** Where releases come from. All calls block, and throw IOException when the network fails. */
interface ReleaseSource {
    /** The tag of the latest full release, or null if there is none. */
    fun latestTag(repo: Repo): String?

    /** The `site.zip` of [tag], or its `ldh-app.zip`. */
    fun siteAsset(repo: Repo, tag: String): SiteAsset

    /** What the `ldh-app.zip.sig` of [tag] says, or null if there is none. */
    fun signature(repo: Repo, tag: String): String?

    /** Downloads the file [name] of [tag] to [target] and returns its SHA-256. */
    fun download(repo: Repo, tag: String, name: String, target: File, onProgress: (bytes: Long, total: Long?) -> Unit): String
}
