package io.github.lazydroidhost.app.update

import io.github.lazydroidhost.app.deploy.GitHubReleases
import io.github.lazydroidhost.app.deploy.Repo
import io.github.lazydroidhost.app.deploy.SiteAsset
import java.io.File

/** Where new versions of this app come from. All calls block, and throw IOException when the network fails. */
interface AppReleases {
    /** Tags that may be newer than [current], in any order. */
    fun tags(current: AppVersion): List<String>

    fun apk(tag: String): SiteAsset

    /** Downloads the APK of [tag] to [target] and returns its SHA-256. */
    fun download(tag: String, target: File, onProgress: (bytes: Long, total: Long?) -> Unit): String
}

class GitHubAppReleases(private val github: GitHubReleases) : AppReleases {
    override fun tags(current: AppVersion): List<String> =
        if (current.isTest) github.recentTags(REPO) else listOfNotNull(github.latestTag(REPO))

    override fun apk(tag: String) = github.asset(REPO, tag, fileName(tag))

    override fun download(tag: String, target: File, onProgress: (Long, Long?) -> Unit) =
        github.download(REPO, tag, fileName(tag), target, onProgress)

    companion object {
        private val REPO = Repo("LazyDroidHost", "lazy-droid-hosting")

        /** The release workflow gives the file this name. */
        private fun fileName(tag: String) = "lazydroidhost-$tag.apk"

        fun page(tag: String) = "https://github.com/$REPO/releases/tag/$tag"
    }
}
