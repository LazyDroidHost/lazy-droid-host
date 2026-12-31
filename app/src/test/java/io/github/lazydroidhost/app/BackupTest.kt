package io.github.lazydroidhost.app

import io.github.lazydroidhost.app.deploy.GitPlace
import io.github.lazydroidhost.app.deploy.Repo
import io.github.lazydroidhost.app.git.GitLogin
import io.github.lazydroidhost.app.git.GitServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupTest {
    private val blog = SiteSettings("main", 8090, Repo("me", "blog"), localNetwork = true)
    private val shop = SiteSettings("a1b2c3d4", 9000, Repo("me", "shop"), UpdateMode.ASK, singlePageApp = true, temporary = true)
    private val draft = SiteSettings("x", 8092, typedRepo = "me/pa", https = true, httpsPort = 8492, certificate = "c0ffee", allowUnsigned = true)
    private val settings = HostSettings(listOf(blog, shop, draft), ownDomain = true, startWithPhone = false, appUpdates = UpdateMode.OFF, statistics = false, appLogDays = 90, siteLogDays = 0)

    private fun refused(text: String) = assertThrows(BackupException::class.java) { Backup.read(text) }.message.orEmpty()

    /** A backup with [sites] as written by hand. */
    private fun file(sites: String) = """{"app":"LazyDroidHost","format":1,"sites":$sites}"""

    @Test fun `brings everything back`() {
        assertEquals(settings, Backup.read(Backup.write(settings)))
        val empty = HostSettings(emptyList())
        assertEquals(empty, Backup.read(Backup.write(empty)))
    }

    @Test fun `leaves the token out`() {
        val text = Backup.write(settings.copy(tunnelToken = "secret"))
        assertFalse(text.contains("secret"))
        assertFalse(text.contains("oken"))
        assertEquals(null, Backup.read(text).tunnelToken)
    }

    @Test fun `brings git servers back, and older apps don't take them for GitHub`() {
        val server = GitServer("abc", "Home", "ssh", "git.example.com", 2222, "git", GitLogin.SSH_KEY, "ssh-ed25519 AAAA", "SHA256:abc")
        val from = settings.copy(sites = listOf(blog.copy(repo = Repo("group/part", "blog", GitPlace("abc", "git.example.com", "ldh")))), gitServers = listOf(server))
        assertEquals(from, Backup.read(Backup.write(from)))
        assertTrue("\"format\": 2" in Backup.write(from))
        assertTrue("\"format\": 1" in Backup.write(from.copy(sites = listOf(blog))))
    }

    @Test fun `reads this format forever`() {
        val stored = file("""[{"id":"main","port":8090,"repo":{"owner":"me","name":"blog"},"updates":"SOMETHING_NEW","later":1}]""")
        assertEquals(HostSettings(listOf(SiteSettings("main", 8090, Repo("me", "blog")))), Backup.read(stored))
    }

    @Test fun `keeps logs within bounds`() {
        val read = Backup.read("""{"app":"LazyDroidHost","format":1,"sites":[],"appLogDays":0,"siteLogDays":99999}""")
        assertEquals(1 to 365, read.appLogDays to read.siteLogDays)
    }

    @Test fun `refuses other files`() {
        listOf("", "hello", "[]", "{}", "null", """{"app":"Other","format":1,"sites":[]}""", """{"app":"LazyDroidHost","format":1}""", file("7"))
            .forEach { assertTrue(it, refused(it).startsWith("This isn't a backup")) }
        assertTrue(refused("""{"app":"LazyDroidHost","format":3,"everything":"different"}""").contains("newer version"))
    }

    @Test fun `refuses values that the app would never write`() {
        listOf(
            """[{"id":"../../shared_prefs","port":8090}]""",
            """[{"id":"","port":8090}]""",
            """[{"id":"a","port":80}]""",
            """[{"id":"a","port":8090},{"id":"a","port":8091}]""",
            """[{"id":"a","port":8090},{"id":"b","port":8090}]""",
            """[{"id":"a","port":8090,"repo":{"owner":"me","name":"../x"}}]""",
            """[{"id":"a","port":8090,"https":true}]""",
            """[{"id":"a","port":8090,"repo":{"owner":"../me","name":"x","git":{"server":"b","host":"git.example.com"}}}]""",
            """[{"id":"a","port":8090,"repo":{"owner":"me","name":"x","git":{"server":"b","host":"../x"}}}]""",
            """[{"id":"a","port":8090,"repo":{"owner":"me","name":"x","git":{"server":"b","host":"git.example.com","branch":"--x"}}}]""",
            """[],"gitServers":[{"id":"../x","name":"x","scheme":"https","host":"git.example.com"}]""",
            """[],"gitServers":[{"id":"x","name":"x","scheme":"file","host":"git.example.com"}]""",
            """[{"id":"a","port":8090,"https":true,"httpsPort":8091},{"id":"b","port":8091}]""",
            """[{"id":"a","port":8090,"certificate":"../x"}]""",
            """[{"id":"a","port":8090,"displayName":"${"x".repeat(61)}"}]""",
            """[{"id":"a","port":8090,"data":{"me/app":"../x"}}]""",
            """[{"id":"a","port":8090,"data":{"me/app":""}}]""",
        ).forEach { assertEquals(it, "This backup is damaged.", refused(file(it))) }
    }
}
