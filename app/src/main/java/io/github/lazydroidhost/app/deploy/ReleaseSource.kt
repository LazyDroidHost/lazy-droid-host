package io.github.lazydroidhost.app.deploy

import java.io.File

/** A file of a release, usually its `site.zip`. */
data class SiteAsset(val sha256: String, val size: Long?)

/** Something is wrong with the package itself, so trying the same file again is pointless. */
class RefusedException(message: String) : Exception(message)

/** Can't go on for now, for a reason worth showing. The next check may succeed. */
class NotNowException(message: String) : Exception(message)

/** Where releases come from. All calls block, and throw IOException when the network fails. */
interface ReleaseSource {
    /** The tag of the latest full release, or null if there is none. */
    fun latestTag(repo: Repo): String?

    fun siteAsset(repo: Repo, tag: String): SiteAsset

    /** Downloads the `site.zip` of [tag] to [target] and returns its SHA-256. */
    fun download(repo: Repo, tag: String, target: File, onProgress: (bytes: Long, total: Long?) -> Unit): String
}
