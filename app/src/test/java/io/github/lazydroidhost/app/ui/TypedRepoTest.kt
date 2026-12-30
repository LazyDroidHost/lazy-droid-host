package io.github.lazydroidhost.app.ui

import io.github.lazydroidhost.app.git.GitServer
import org.junit.Assert.assertEquals
import org.junit.Test

class TypedRepoTest {
    private val servers = listOf(GitServer("home", "Home", "ssh", "git.example.com"), GitServer("lab", "Lab", "https", "gitlab.com"), GitServer("hub", "Private", "ssh", "github.com"))

    private fun check(text: String, server: String, expected: String, rest: String = text) =
        assertEquals("$text on $server", TypedRepo(expected, rest), TypedRepo.of(text, server, servers))

    @Test fun `finds the server in an address`() {
        check("git@git.example.com:me/blog.git", "", "home", "me/blog")
        check("https://gitlab.com/group/part/blog", "home", "lab", "group/part/blog")
        // Public repositories on GitHub stay the usual case, unless somebody has chosen a login for it.
        check("https://github.com/me/blog", "home", "")
        check("https://github.com/me/blog", "hub", "hub", "me/blog")
    }

    @Test fun `leaves everything else alone`() {
        for (server in listOf("", "home")) for (text in listOf("", "me", "me/blog", "group/part/blog", "https://", "https://other.example.com/me/blog", "git.example.com")) check(text, server, server)
    }
}
