package io.github.lazydroidhost.app.git

import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.deploy.GitPlace
import io.github.lazydroidhost.app.deploy.NotNowException
import io.github.lazydroidhost.app.deploy.RefusedException
import io.github.lazydroidhost.app.deploy.Repo
import io.github.lazydroidhost.app.program.ValueStorage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** What the git program does for real is tested in the folder `git/`. */
class GitSourceTest {
    @get:Rule val temp = TemporaryFolder()
    private val commit = "0123456789abcdef0123456789abcdef01234567"
    private val repo = Repo("me", "blog", GitPlace("a1", "git.example.com", "pages"))
    private val home = GitServer("a1", "Home", "ssh", "git.example.com", 2222, "git", GitLogin.SSH_KEY, "ssh-ed25519 AAAA", "SHA256:abc")
    private val orders = mutableListOf<GitOrder>()
    private var answer = GitAnswer(commit = commit)
    private var secret: String? = "private key"
    private var servers = listOf(home)
    private val program = GitProgram { order ->
        orders += order
        if (order.target.isNotEmpty() && answer.error == null) File(order.target).writeText("files")
        answer
    }
    private val source = GitSource(program, { id -> servers.firstOrNull { it.id == id } }, { secret })

    private fun problem() = assertThrows(NotNowException::class.java) { source.latestTag(repo) }.message.orEmpty()

    @Test fun `asks with the login of the server`() {
        assertEquals("0123456789", source.latestTag(repo))
        val order = orders.single()
        assertEquals(listOf("look", "ssh", "git.example.com", 2222, "me/blog", "pages", "git"), order.run { listOf(`do`, scheme, host, port, path, branch, user) })
        assertEquals(listOf("private key", "", "SHA256:abc"), order.run { listOf(key, password, fingerprint) })
        servers = listOf(home.copy(scheme = "https", login = GitLogin.PASSWORD))
        source.latestTag(repo)
        assertEquals("" to "private key", orders.last().run { key to password })
    }

    @Test fun `hands over what came with the branch`() {
        answer = GitAnswer(commit = commit, version = "v1.2.0", name = "ldh-app.zip", signature = "signed")
        val asset = source.siteAsset(repo, "0123456789", temp.root)
        assertTrue(asset.isProgram)
        assertEquals("v1.2.0" to "signed", asset.fetched!!.run { version to signature })
        assertEquals("files", asset.fetched!!.file.readText())
        // Only the package is left.
        assertEquals(listOf("branch.zip"), temp.root.list()!!.toList())
        // Somebody has pushed again in the meantime.
        assertThrows(NotNowException::class.java) { source.siteAsset(repo, "9999999999", temp.root) }
    }

    @Test fun `says what is wrong`() {
        mapOf(
            "login" to "doesn't know the SSH key", "no-repository" to "Home has no repository me/blog", "no-branch" to "no branch \"pages\"",
            "unreachable" to "Can't reach git.example.com", "unknown-server" to "Tap Test for \"Home\"", "changed-server" to "Ask who runs it", "other" to "Something went wrong",
        ).forEach { (error, text) ->
            answer = GitAnswer(error)
            assertTrue(error + problem(), text in problem())
        }
        answer = GitAnswer("content", "There is no index.html.")
        assertEquals("There is no index.html.", assertThrows(RefusedException::class.java) { source.siteAsset(repo, "0123456789", temp.root) }.message)
        secret = null
        assertTrue(problem(), "needs its login again" in problem())
        servers = emptyList()
        assertTrue(problem(), "isn't on this phone" in problem())
    }

    // The list of servers

    private val stored = mutableMapOf<String, String>()
    private val secrets = GitSecrets(object : ValueStorage {
        override fun read(key: String) = stored[key]
        override fun write(key: String, text: String?) { if (text == null) stored -= key else stored[key] = text }
        override fun keys() = stored.keys.toSet()
    })
    private var settings = HostSettings()
    private val list = GitServers({ settings = it(settings) }, secrets, program, "Test")

    @Test fun `keeps the secret apart from the server`() {
        val id = list.add(home, "private key")
        val other = list.add(home, "second")
        assertEquals(listOf("Home", "Home 2"), settings.gitServers.map { it.name })
        assertFalse("private key" in "$settings" + settings.gitServers)
        assertEquals(setOf(id, other), list.known.value)
        list.replace(home.copy(id = id, name = "ignored", host = "evil.example.com", scheme = "https", user = "me", login = GitLogin.PASSWORD), "password")
        assertEquals(Triple("Home", "git.example.com", "me"), settings.gitServers.first().run { Triple(name, host, user) })
        assertEquals("password", secrets[id])
        list.remove(id)
        assertEquals(listOf(other), settings.gitServers.map { it.id })
        assertEquals(setOf(other), stored.keys)
    }

    @Test fun `asks the user about a server that nobody knows`() {
        val id = list.add(home, "private key")
        val server = settings.gitServers.single()
        answer = GitAnswer("unknown-server", fingerprint = "SHA256:new")
        assertEquals(GitCheck.Compare("SHA256:new", changed = false), list.check(server))
        list.trust(id, "SHA256:new")
        assertEquals("SHA256:new", settings.gitServers.single().fingerprint)
        answer = GitAnswer("login")
        assertTrue(list.check(server) is GitCheck.UnknownKey)
        answer = GitAnswer()
        assertEquals(GitCheck.Good, list.check(server))
        stored.clear()
        assertTrue(list.check(server) is GitCheck.Failed)
        answer = GitAnswer("key", "passphrase")
        assertTrue("passphrase" in assertThrows(IllegalArgumentException::class.java) { list.readKey("key", "") }.message!!)
    }
}
