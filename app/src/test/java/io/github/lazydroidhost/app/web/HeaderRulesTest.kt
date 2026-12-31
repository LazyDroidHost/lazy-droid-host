package io.github.lazydroidhost.app.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class HeaderRulesTest {
    @get:Rule val temp = TemporaryFolder()

    private fun rules(text: String) = HeaderRules.parse(text.trimIndent())

    private fun HeaderRules.of(path: String, isFile: Boolean = true) = of(path, https = false, isFile = isFile)

    /** Without problems. */
    private fun good(text: String) = rules(text).also { assertEquals(emptyList<String>(), it.problems) }

    @Test fun `without a file, every website gets the same`() {
        val expected = mapOf(
            "Cache-Control" to "no-cache", "Referrer-Policy" to "strict-origin-when-cross-origin",
            "X-Content-Type-Options" to "nosniff", "X-Frame-Options" to "SAMEORIGIN",
        )
        assertEquals(expected, HeaderRules.read(temp.root).of("/"))
        assertNull(HeaderRules.read(temp.root).warning())
    }

    @Test fun `adds and replaces headers`() {
        val headers = good(
            """
            # For everything
            /*
              x-frame-options: DENY
              Content-Security-Policy: default-src 'self'; img-src 'self' data: https://pictures.example.com

            /_astro/*
            	Cache-Control: public, max-age=31536000, immutable
            """,
        )
        headers.of("/").let {
            assertEquals("DENY", it["X-Frame-Options"])
            assertEquals("default-src 'self'; img-src 'self' data: https://pictures.example.com", it["Content-Security-Policy"])
            assertEquals("no-cache", it["Cache-Control"])
            assertEquals("nosniff", it["X-Content-Type-Options"])
            assertEquals("no header twice", 5, it.size)
        }
        assertEquals("public, max-age=31536000, immutable", headers.of("/_astro/app.js")["Cache-Control"])
        assertEquals("no-cache", headers.of("/_astro/gone.js", isFile = false)["Cache-Control"])
        assertEquals("DENY", headers.of("/_astro/gone.js", isFile = false)["X-Frame-Options"])
    }

    @Test fun `asks for HTTPS only where there is HTTPS`() {
        fun policy(https: Boolean, file: String) = good(file).of("/", https)["Content-Security-Policy"]
        assertEquals("upgrade-insecure-requests", policy(true, ""))
        assertNull(policy(false, ""))
        assertEquals("upgrade-insecure-requests", policy(true, "/*\n  X-Test: 1"))
        assertNull(policy(false, "/*\n  X-Test: 1"))
        // Its own policy replaces that of the server, as with every other header.
        assertEquals("default-src 'self'", policy(true, "/*\n  Content-Security-Policy: default-src 'self'"))
        assertNull(policy(true, "/*\n  ! Content-Security-Policy"))
        listOf(
            "default-src 'self'; Upgrade-Insecure-Requests; img-src 'self' data:" to "default-src 'self'; img-src 'self' data:",
            "upgrade-insecure-requests;" to null,
            "upgrade-insecure-requests, script-src 'self'; upgrade-insecure-requests" to "script-src 'self'",
            "default-src  'self';img-src *;" to "default-src  'self';img-src *;",
            "report-uri /upgrade-insecure-requests" to "report-uri /upgrade-insecure-requests",
        ).forEach { (own, plain) ->
            assertEquals(own, policy(true, "/*\n  Content-Security-Policy: $own"))
            assertEquals(own, plain, policy(false, "/*\n  Content-Security-Policy: $own"))
        }
    }

    @Test fun `finds the paths that a rule is for`() {
        fun matches(pattern: String, path: String) = "X-Test" in good("$pattern\n  X-Test: 1").of(path)
        listOf(
            "/*" to "/", "/*" to "/a/b.html", "/blog/*" to "/blog/", "/blog/*" to "/blog/a/b", "/about" to "/about", "/*.jpg" to "/a/b.jpg",
            "/movies/:title" to "/movies/alien", "/movies/:title/cast" to "/movies/alien/cast", "/files/*" to "/files/caf%C3%A9.txt",
            "/files/café.txt" to "/files/caf%C3%A9.txt", "/files/caf%C3%A9.txt" to "/files/caf%c3%a9.txt",
            // Written another way, but the same file.
            "/admin/*" to "/%61dmin/",
            // Line breaks don't get around a rule either.
            "/*" to "/%0a", "/*" to "/%0d", "/*" to "/%E2%80%A8", "/*" to "/%E2%80%A9", "/admin/*" to "/admin/a%0Ab", "/*.jpg" to "/a%0d%0a.jpg",
        ).forEach { (pattern, path) -> assertTrue("$pattern $path", matches(pattern, path)) }
        listOf(
            "/blog/*" to "/blog", "/about" to "/about/", "/about" to "/About", "/*.jpg" to "/a.jpg.txt", "/a.b" to "/axb",
            "/movies/:title" to "/movies/", "/movies/:title" to "/movies/alien/cast",
        ).forEach { (pattern, path) -> assertFalse("$pattern $path", matches(pattern, path)) }
    }

    /** These are the rules of Cloudflare, so a file from there means the same here. */
    @Test fun `joins what several rules say, in alphabetical order`() {
        val headers = good(
            """
            /static/*
              X-Robots-Tag: nosnippet
              ! Referrer-Policy
            /static/plain.txt
              ! x-robots-tag
              Cache-Control: max-age=60
              ! Cache-Control
            /*
              X-Robots-Tag: noindex
              Cache-Control: max-age=10
            /static/*
              X-Robots-Tag: noarchive
            """,
        )
        assertEquals("noindex", headers.of("/")["X-Robots-Tag"])
        assertEquals("noindex, nosnippet, noarchive", headers.of("/static/a.txt")["X-Robots-Tag"])
        assertNull(headers.of("/static/a.txt")["Referrer-Policy"])
        assertNull(headers.of("/static/plain.txt")["X-Robots-Tag"])
        assertEquals("max-age=60", headers.of("/static/plain.txt")["Cache-Control"])
    }

    @Test fun `leaves out what can't be used, and keeps the rest`() {
        val rules = rules(
            """
              X-Early: 1
            /*
              X-Good: 1
              Content-Length: 5
              set-cookie: a=b
              ! Server
              X-Empty:
              no colon
              Bad Name: 1
              X-Smile: ☺
            https://example.com/*
              X-Elsewhere: 1
            /a/*/b/*
              X-Two: 1
            /50%
              X-Percent: 1
            /blog/*
              X-Path: :splat
              X-Also-Good: 2
            """,
        )
        assertEquals(
            listOf(
                "Line 1: There is no path above it, such as /*.",
                "Line 4: Content-Length can't be changed.",
                "Line 5: set-cookie can't be changed.",
                "Line 6: Server can't be changed.",
                "Line 7: X-Empty has no value.",
                "Line 8: It needs a name and a value, such as X-Frame-Options: DENY.",
                "Line 9: This isn't the name of a header.",
                "Line 10: The value of X-Smile has characters that aren't allowed in a header.",
                "Line 11: A path has to start with /, without the address of the website.",
                "Line 13: A path can have only one *.",
                "Line 15: This path has a % that doesn't belong there.",
                "Line 18: X-Path can't have a part of the path in it.",
            ),
            rules.problems,
        )
        assertEquals(HeaderRules.DEFAULTS.keys + setOf("X-Good", "X-Also-Good"), rules.of("/blog/a/b/c").keys)
        assertTrue(rules.warning()!!.endsWith("Line 5: set-cookie can't be changed. And 9 more."))
    }

    @Test fun `has limits`() {
        val many = rules((1..101).joinToString("\n") { "/$it\n  X-Test: $it" })
        assertEquals(listOf("Line 201: There are more than 100 paths."), many.problems)
        assertEquals("100", many.of("/100")["X-Test"])
        assertNull(many.of("/101")["X-Test"])
        assertEquals(listOf("Line 2: It's longer than 8000 characters."), rules("/*\n  X-Long: ${"a".repeat(8_000)}").problems)
        File(temp.root, "_headers").writeText("#".repeat(300_000))
        assertEquals("Not everything in the file _headers can be used. It's bigger than 256 KB.", HeaderRules.read(temp.root).warning())
    }

    @Test fun `reads files from Windows`() {
        File(temp.root, "_headers").writeText("\uFEFF/*\r\n  X-Test: 1\r\n")
        val rules = HeaderRules.read(temp.root)
        assertNull(rules.warning())
        assertEquals("1", rules.of("/")["X-Test"])
    }
}
