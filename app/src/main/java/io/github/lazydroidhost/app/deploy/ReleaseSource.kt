package io.github.lazydroidhost.app.deploy

import java.io.File

/** What came with a branch, all at once. [version] is what the commit message calls it, and [signature] the content of `ldh-app.zip.sig`. */
data class Fetched(val file: File, val version: String?, val signature: String?)

/** A file of a release, usually its `site.zip`. Only from a branch, it's already [fetched]. */
data class SiteAsset(val sha256: String, val size: Long?, val name: String = SITE_ZIP, val fetched: Fetched? = null) {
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

/** What a repository has to offer: the [tag] as in [ReleaseSource.latestTag], and its new name if it was renamed. */
data class Latest(val tag: String?, val movedTo: String? = null)

/** Where releases come from: from GitHub, or from a branch on any git server. All calls block, and throw IOException when the network fails. */
interface ReleaseSource {
    /** The tag of the latest full release, or null if there is none. For a branch, it's the start of its newest commit's number. */
    fun latestTag(repo: Repo): String?

    /** The same, and whether the repository has another name by now. Only GitHub says so. */
    fun latest(repo: Repo): Latest = Latest(latestTag(repo))

    /** The `site.zip` of [tag], or its `ldh-app.zip`. If it has to be fetched for that, it's in the folder [work] afterwards. */
    fun siteAsset(repo: Repo, tag: String, work: File): SiteAsset

    /** What the `ldh-app.zip.sig` of [tag] says, or null if there is none. */
    fun signature(repo: Repo, tag: String): String?

    /** Downloads the file [name] of [tag] to [target] and returns its SHA-256. */
    fun download(repo: Repo, tag: String, name: String, target: File, onProgress: (bytes: Long, total: Long?) -> Unit): String
}

/** Asks [github] for releases, and [git] for everything that comes from a branch. */
class BothSources(private val github: ReleaseSource, private val git: ReleaseSource) : ReleaseSource {
    private fun of(repo: Repo) = if (repo.git == null) github else git

    override fun latestTag(repo: Repo) = of(repo).latestTag(repo)
    override fun latest(repo: Repo) = of(repo).latest(repo)
    override fun siteAsset(repo: Repo, tag: String, work: File) = of(repo).siteAsset(repo, tag, work)
    override fun signature(repo: Repo, tag: String) = of(repo).signature(repo, tag)
    override fun download(repo: Repo, tag: String, name: String, target: File, onProgress: (Long, Long?) -> Unit) = of(repo).download(repo, tag, name, target, onProgress)
}
