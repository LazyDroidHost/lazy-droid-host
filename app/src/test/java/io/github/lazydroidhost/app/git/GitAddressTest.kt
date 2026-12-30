package io.github.lazydroidhost.app.git

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GitAddressTest {
    private val host = "git.example.com"

    @Test fun `reads what people copy`() {
        mapOf(
            host to GitAddress(null, null, host, 0, ""),
            " Git.Example.com/ " to GitAddress(null, null, host, 0, ""),
            "$host/me/blog" to GitAddress(null, null, host, 0, "me/blog"),
            "$host:3000" to GitAddress(null, null, host, 3000, ""),
            "https://$host/me/blog.git" to GitAddress("https", null, host, 0, "me/blog"),
            "https://$host/me/blog.git/" to GitAddress("https", null, host, 0, "me/blog"),
            "http://192.0.2.7:3000/me/blog?tab=readme#top" to GitAddress("http", null, "192.0.2.7", 3000, "me/blog"),
            "https://me:secret@$host/me/blog.git" to GitAddress("https", "me", host, 0, "me/blog"),
            "https://gitlab.com/group/part/blog" to GitAddress("https", null, "gitlab.com", 0, "group/part/blog"),
            "git@$host:me/blog.git" to GitAddress("ssh", "git", host, 0, "me/blog"),
            "$host:me/blog.git" to GitAddress("ssh", null, host, 0, "me/blog"),
            "git@$host" to GitAddress("ssh", "git", host, 0, ""),
            "ssh://git@$host:2222/me/blog.git" to GitAddress("ssh", "git", host, 2222, "me/blog"),
        ).forEach { (text, address) -> assertEquals(text, address, GitAddress.parse(text)) }
    }

    @Test fun `refuses everything else`() {
        listOf("", "blog", "me/blog", "group/part/blog", "ftp://$host/a", "https://", "$host:99999", "two words.com", "-x.example.com", "a..b", "file:///etc/passwd")
            .forEach { assertNull(it, GitAddress.parse(it)) }
    }
}
