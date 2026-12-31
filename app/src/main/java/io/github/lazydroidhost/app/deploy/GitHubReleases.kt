package io.github.lazydroidhost.app.deploy

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * Reads releases of public repositories.
 *
 * GitHub's API allows 60 requests an hour per IP address, and on mobile data many phones share one.
 * So the regular check only looks at where github.com/<repo>/releases/latest redirects to, and the API
 * is asked once per new release, for the checksum.
 */
class GitHubReleases(
    private val userAgent: String,
    private val web: String = "https://github.com",
    private val api: String = "https://api.github.com",
    private val trusted: (URI) -> Boolean = ::isGitHub,
) : ReleaseSource {
    private val json = Json { ignoreUnknownKeys = true }

    override fun latestTag(repo: Repo): String? = latest(repo).tag

    override fun latest(repo: Repo): Latest {
        var url = "$web/$repo/releases/latest"
        repeat(MAX_REDIRECTS) {
            val connection = open(url)
            val (code, location) = try {
                connection.responseCode to connection.getHeaderField("Location")
            } finally {
                connection.disconnect()
            }
            when {
                code == 404 -> throw NotNowException("GitHub has no public repository named $repo.")
                code !in REDIRECTS || location == null -> throw IOException("GitHub answered HTTP $code")
            }
            val next = URI(url).resolve(location)
            val path = next.path
            val name = Repo.parse(path.substringBefore("/releases").trim('/'))
            val movedTo = name?.toString()?.takeIf { !it.equals("$repo", ignoreCase = true) }
            when {
                TAG_PATH in path -> return Latest(path.substringAfter(TAG_PATH), movedTo)
                // A renamed repository redirects to the same page of its new name.
                path.endsWith("/releases/latest") -> url = next.toString()
                else -> return Latest(null, movedTo.takeIf { "/releases" in path })
            }
        }
        throw IOException("GitHub redirected too often")
    }

    /**
     * The tags of the last ten releases, with pre-releases, which "latest" leaves out. From the feed for news
     * readers, which doesn't count against the API's limit either.
     */
    fun recentTags(repo: Repo): List<String> {
        val feed = get("$web/$repo/releases.atom") { it.readText(MAX_JSON) }
            ?: throw NotNowException("GitHub has no public repository named $repo.")
        // Quotes in the release notes are escaped, so this only finds the links of the feed itself.
        return FEED_TAG.findAll(feed).map { URI(it.groupValues[1]).path.substringAfter(TAG_PATH) }.toList()
    }

    override fun siteAsset(repo: Repo, tag: String, work: File): SiteAsset {
        val release = releaseFromApi(repo, tag)
        val names = release?.assets?.map { it.name } ?: checksums(repo, tag).keys
        return asset(repo, tag, if (SiteAsset.PROGRAM_ZIP in names) SiteAsset.PROGRAM_ZIP else SiteAsset.SITE_ZIP, release)
    }

    override fun signature(repo: Repo, tag: String) = get(assetUrl(repo, tag, "${SiteAsset.PROGRAM_ZIP}.sig")) { it.readText(MAX_SIGNATURE) }

    /** The file called [name] in the release [tag]. */
    fun asset(repo: Repo, tag: String, name: String): SiteAsset = asset(repo, tag, name, releaseFromApi(repo, tag))

    private fun asset(repo: Repo, tag: String, name: String, release: Release?): SiteAsset {
        val asset = release?.assets?.firstOrNull { it.name == name && it.state == "uploaded" }
        if (release != null && asset == null) throw NotNowException("$tag has no $name yet.")
        val sha256 = asset?.digest?.removePrefix("sha256:")?.takeIf(SHA256::matches)
            ?: checksums(repo, tag)[name]
            ?: throw NotNowException("$tag has no checksum for $name yet.")
        return SiteAsset(sha256.lowercase(), asset?.size, name)
    }

    /** Null if the API doesn't answer, most likely because of its limit. SHA256SUMS.txt is the way around it. */
    private fun releaseFromApi(repo: Repo, tag: String): Release? = try {
        get("$api/repos/$repo/releases/tags/${encode(tag)}") { json.decodeFromString<Release>(it.readText(MAX_JSON)) }
    } catch (_: IOException) {
        null
    } catch (_: SerializationException) {
        null
    }

    /** The checksums in the release's SHA256SUMS.txt by the names of the files. Its lines look like `<hash>  <file name>`. */
    private fun checksums(repo: Repo, tag: String): Map<String, String> {
        val text = get(assetUrl(repo, tag, "SHA256SUMS.txt")) { it.readText(MAX_JSON) } ?: return emptyMap()
        return text.lineSequence().map { it.trim().split(Regex("\\s+\\*?"), limit = 2) }
            .filter { it.size == 2 && SHA256.matches(it[0]) }.associate { (sha256, name) -> name to sha256 }
    }

    override fun download(repo: Repo, tag: String, name: String, target: File, onProgress: (Long, Long?) -> Unit): String {
        val connection = follow(assetUrl(repo, tag, name))
        try {
            if (connection.responseCode == 404) throw NotNowException("$tag has no $name yet.")
            if (connection.responseCode != 200) throw IOException("GitHub answered HTTP ${connection.responseCode}")
            val total = connection.contentLengthLong.takeIf { it >= 0 }
            if (total != null && total > MAX_ZIP) throw RefusedException("$name is larger than 500 MB.")
            val digest = MessageDigest.getInstance("SHA-256")
            var bytes = 0L
            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        bytes += read
                        if (bytes > MAX_ZIP) throw RefusedException("$name is larger than 500 MB.")
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        onProgress(bytes, total)
                    }
                }
            }
            // A cut-off download is a network problem, not a bad package.
            if (total != null && bytes != total) throw IOException("The download stopped early")
            return digest.digest().joinToString("") { "%02x".format(it) }
        } finally {
            connection.disconnect()
        }
    }

    /** Null on 404. */
    private fun <T> get(url: String, read: (InputStream) -> T): T? {
        val connection = follow(url)
        return try {
            when (val code = connection.responseCode) {
                200 -> connection.inputStream.use(read)
                404 -> null
                else -> throw IOException("GitHub answered HTTP $code")
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun follow(start: String): HttpURLConnection {
        var url = start
        repeat(MAX_REDIRECTS) {
            val connection = open(url)
            val location = connection.getHeaderField("Location")
            if (connection.responseCode !in REDIRECTS || location == null) return connection
            connection.disconnect()
            url = URI(url).resolve(location).toString()
        }
        throw IOException("GitHub redirected too often")
    }

    private fun open(url: String): HttpURLConnection {
        val uri = URI(url)
        if (!trusted(uri)) throw IOException("Refusing to leave GitHub for ${uri.host}")
        return (uri.toURL().openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("User-Agent", userAgent)
        }
    }

    private fun assetUrl(repo: Repo, tag: String, name: String) = "$web/$repo/releases/download/${encode(tag)}/$name"

    private fun encode(tag: String) = URLEncoder.encode(tag, "UTF-8").replace("+", "%20")

    private fun InputStream.readText(limit: Int): String {
        val bytes = readUpTo(limit + 1)
        if (bytes.size > limit) throw IOException("GitHub's answer is too long")
        return bytes.decodeToString()
    }

    /** InputStream.readNBytes, which Android has only since version 13. */
    private fun InputStream.readUpTo(count: Int): ByteArray {
        val buffer = ByteArray(count)
        var filled = 0
        while (filled < count) {
            val read = read(buffer, filled, count - filled)
            if (read < 0) break
            filled += read
        }
        return buffer.copyOf(filled)
    }

    @Serializable
    private data class Release(val assets: List<Asset> = emptyList())

    @Serializable
    private data class Asset(val name: String, val size: Long? = null, val digest: String? = null, val state: String = "uploaded")

    companion object {
        const val MAX_ZIP = 500L * 1024 * 1024
        private const val TAG_PATH = "/releases/tag/"
        private val FEED_TAG = Regex("""href="([^"]*/releases/tag/[^"]+)"""")
        private const val MAX_REDIRECTS = 5
        private const val MAX_JSON = 4 * 1024 * 1024
        private const val MAX_SIGNATURE = 64 * 1024
        private val REDIRECTS = setOf(301, 302, 303, 307, 308)
        private val SHA256 = Regex("[0-9a-fA-F]{64}")

        internal fun isGitHub(uri: URI): Boolean {
            val host = uri.host?.lowercase() ?: return false
            return uri.scheme == "https" &&
                (host == "github.com" || host == "api.github.com" || host.endsWith(".githubusercontent.com"))
        }
    }
}
