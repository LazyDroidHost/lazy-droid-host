package io.github.lazydroidhost.app.deploy

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.net.URI

/** Plays GitHub, with answers copied from the real one in December 2026. */
class GitHubReleasesTest {
    @get:Rule val temp = TemporaryFolder()
    private val server = MockWebServer()
    private val answers = mutableMapOf<String, MockResponse>()
    private val repo = Repo("me", "site")
    private val hash = "ab".repeat(32)
    private lateinit var github: GitHubReleases

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = answers[request.path] ?: MockResponse().setResponseCode(404)
        }
        server.start()
        val base = server.url("/").toString().trimEnd('/')
        github = GitHubReleases("test", web = base, api = "$base/api", trusted = { true })
    }

    @After fun stop() = server.shutdown()

    private fun redirect(to: String, code: Int = 302) = MockResponse().setResponseCode(code).setHeader("Location", to)
    private fun api(tag: String, json: String) { answers["/api/repos/me/site/releases/tags/$tag"] = MockResponse().setBody(json) }

    @Test fun `reads the latest tag from the redirect, without the API`() {
        answers["/me/site/releases/latest"] = redirect("/me/site/releases/tag/v1.2.0")
        assertEquals(Latest("v1.2.0"), github.latest(repo))
        assertEquals(1, server.requestCount)
    }

    @Test fun `follows a renamed repository`() {
        answers["/me/site/releases/latest"] = redirect("/me/new/releases/latest", 301)
        answers["/me/new/releases/latest"] = redirect("/me/new/releases/tag/release%2F1%20a")
        assertEquals(Latest("release/1 a", movedTo = "me/new"), github.latest(repo))
        // Still without a release.
        answers["/me/new/releases/latest"] = redirect("/me/new/releases")
        assertEquals(Latest(null, movedTo = "me/new"), github.latest(repo))
        // Only capital letters aren't a new name, and other pages don't have one.
        answers["/me/site/releases/latest"] = redirect("/Me/Site/releases/tag/v1")
        assertEquals(Latest("v1"), github.latest(repo))
        answers["/me/site/releases/latest"] = redirect("/some/login")
        assertEquals(Latest(null), github.latest(repo))
    }

    @Test fun `tells no release, no repository and trouble apart`() {
        answers["/me/site/releases/latest"] = redirect("/me/site/releases")
        assertNull(github.latestTag(repo))
        answers.clear()
        assertThrows(NotNowException::class.java) { github.latestTag(repo) }
        answers["/me/site/releases/latest"] = MockResponse().setResponseCode(429)
        assertThrows(IOException::class.java) { github.latestTag(repo) }
        answers["/me/site/releases/latest"] = redirect("/me/site/releases/latest")
        assertThrows(IOException::class.java) { github.latestTag(repo) }
    }

    @Test fun `reads the feed, which has pre-releases too`() {
        answers["/me/site/releases.atom"] = MockResponse().setBody(
            """
            <feed><link type="text/html" rel="alternate" href="https://github.com/me/site/releases"/>
            <entry><link rel="alternate" type="text/html" href="https://github.com/me/site/releases/tag/v0.1.0-beta.9"/>
            <content type="html">&lt;a href=&quot;https://github.com/me/site/releases/tag/v9&quot;&gt;</content></entry>
            <entry><link rel="alternate" type="text/html" href="https://github.com/me/site/releases/tag/release%2F1%20a"/></entry></feed>
            """,
        )
        assertEquals(listOf("v0.1.0-beta.9", "release/1 a"), github.recentTags(repo))
        assertThrows(NotNowException::class.java) { github.recentTags(Repo("me", "nothing")) }
    }

    @Test fun `finds other files than the website`() {
        api("v1", """{"assets":[{"name":"site.zip","digest":"sha256:${"cd".repeat(32)}"},{"name":"app.apk","size":3,"digest":"sha256:$hash"}]}""")
        assertEquals(SiteAsset(hash, 3, "app.apk"), github.asset(repo, "v1", "app.apk"))
        answers["/me/site/releases/download/v2/SHA256SUMS.txt"] = MockResponse().setBody("${"cd".repeat(32)}  site.zip\n$hash  app.apk\n")
        assertEquals(SiteAsset(hash, null, "app.apk"), github.asset(repo, "v2", "app.apk"))
        assertThrows(NotNowException::class.java) { github.asset(repo, "v1", "other.apk") }
        answers["/me/site/releases/download/v1/app.apk"] = MockResponse().setBody("hello")
        val file = File(temp.root, "app.apk")
        github.download(repo, "v1", "app.apk", file) { _, _ -> }
        assertEquals("hello", file.readText())
    }

    @Test fun `takes the checksum from the API`() {
        api("v1", """{"tag_name":"v1","assets":[{"name":"other.zip"},{"name":"site.zip","size":7561,"digest":"sha256:$hash","state":"uploaded"}]}""")
        assertEquals(SiteAsset(hash, 7561), github.siteAsset(repo, "v1", File("unused")))
    }

    @Test fun `falls back to SHA256SUMS when the API refuses or has no digest`() {
        val sums = "${"cd".repeat(32)}  other.zip\n$hash *site.zip\n"
        answers["/me/site/releases/download/v1/SHA256SUMS.txt"] = MockResponse().setBody(sums)
        answers["/api/repos/me/site/releases/tags/v1"] = MockResponse().setResponseCode(403)
        assertEquals(SiteAsset(hash, null), github.siteAsset(repo, "v1", File("unused")))
        api("v1", """{"assets":[{"name":"site.zip","size":5,"digest":null}]}""")
        assertEquals(SiteAsset(hash, 5), github.siteAsset(repo, "v1", File("unused")))
    }

    @Test fun `waits for a file that isn't there yet`() {
        api("v1", """{"assets":[]}""")
        assertThrows(NotNowException::class.java) { github.siteAsset(repo, "v1", File("unused")) }
        api("v1", """{"assets":[{"name":"site.zip","state":"starter","digest":"sha256:$hash"}]}""")
        assertThrows(NotNowException::class.java) { github.siteAsset(repo, "v1", File("unused")) }
        assertThrows(NotNowException::class.java) { github.siteAsset(repo, "v2", File("unused")) }
        assertThrows(NotNowException::class.java) { github.download(repo, "v2", "site.zip", File(temp.root, "x")) { _, _ -> } }
    }

    @Test fun `downloads through the redirect and returns the checksum`() {
        answers["/me/site/releases/download/release%2F1/site.zip"] = redirect("/storage/abc?sig=1")
        answers["/storage/abc?sig=1"] = MockResponse().setBody("hello")
        val file = File(temp.root, "site.zip")
        var last: Pair<Long, Long?>? = null
        val sha = github.download(repo, "release/1", "site.zip", file) { bytes, total -> last = bytes to total }
        assertEquals("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824", sha)
        assertEquals("hello", file.readText())
        assertEquals(5L to 5L, last)
    }

    @Test fun `a cut-off or huge download fails`() {
        val path = "/me/site/releases/download/v1/site.zip"
        answers[path] = MockResponse().setBody("x".repeat(200_000)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
        assertThrows(IOException::class.java) { github.download(repo, "v1", "site.zip", File(temp.root, "x")) { _, _ -> } }
        answers[path] = MockResponse().setHeader("Content-Length", GitHubReleases.MAX_ZIP + 1)
        assertThrows(RefusedException::class.java) { github.download(repo, "v1", "site.zip", File(temp.root, "x")) { _, _ -> } }
    }

    @Test fun `only talks to GitHub, and only over HTTPS`() {
        listOf("https://github.com/a", "https://api.github.com/a", "https://release-assets.githubusercontent.com/a")
            .forEach { assertTrue(it, GitHubReleases.isGitHub(URI(it))) }
        listOf("http://github.com/a", "https://github.com.evil.com/a", "https://evilgithubusercontent.com/a", "https://localhost/a")
            .forEach { assertFalse(it, GitHubReleases.isGitHub(URI(it))) }
        val strict = GitHubReleases("test", web = server.url("/").toString().trimEnd('/'))
        assertThrows(IOException::class.java) { strict.latestTag(repo) }
        assertEquals(0, server.requestCount)
    }

    @Test fun `prefers a web app over plain files`() {
        api("v1", """{"assets":[{"name":"site.zip","digest":"sha256:${"cd".repeat(32)}"},{"name":"ldh-app.zip","size":3,"digest":"sha256:$hash"}]}""")
        assertEquals(SiteAsset(hash, 3, "ldh-app.zip"), github.siteAsset(repo, "v1", File("unused")))
        // Without the API.
        answers["/me/site/releases/download/v2/SHA256SUMS.txt"] = MockResponse().setBody("$hash  ldh-app.zip\n")
        assertEquals(SiteAsset(hash, null, "ldh-app.zip"), github.siteAsset(repo, "v2", File("unused")))
        assertNull(github.signature(repo, "v1"))
        answers["/me/site/releases/download/v1/ldh-app.zip.sig"] = MockResponse().setBody("signed")
        assertEquals("signed", github.signature(repo, "v1"))
    }
}
