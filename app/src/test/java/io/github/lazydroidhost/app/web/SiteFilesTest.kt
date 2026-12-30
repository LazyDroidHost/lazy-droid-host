package io.github.lazydroidhost.app.web

import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class SiteFilesTest {
    @get:Rule val temp = TemporaryFolder()
    private lateinit var root: File

    @Before fun site() {
        root = temp.newFolder("site")
        listOf(
            "index.html", "404.html", "about.html", "guide/index.html", "guide/intro.html", "files/café menu.txt",
            "files/a+b.txt", "empty/note.txt", ".env", ".git/config", "guide/.secret", ".well-known/security.txt",
        ).forEach { File(root, it).apply { parentFile!!.mkdirs(); writeText(it) } }
        File(temp.root, "outside.txt").writeText("outside")
    }

    private fun resolve(path: String, spa: Boolean = false) = SiteFiles(root, spa).resolve(path)
    private fun page(path: String) = Resolved.Page(File(root, path))
    private val missing get() = Resolved.Missing(File(root, "404.html"))

    @Test fun `serves files and folder pages`() {
        assertEquals(page("index.html"), resolve("/"))
        assertEquals(page("index.html"), resolve("/index.html"))
        assertEquals(page("guide/index.html"), resolve("/guide/"))
        assertEquals(page("guide/intro.html"), resolve("/guide/intro.html"))
    }

    @Test fun `sends a folder address without a slash to the one with it`() {
        assertEquals(Resolved.Redirect("/guide/"), resolve("/guide"))
    }

    @Test fun `finds html pages without their extension`() {
        assertEquals(page("about.html"), resolve("/about"))
        assertEquals(page("guide/intro.html"), resolve("/guide/intro"))
        assertEquals(missing, resolve("/about/"))
    }

    @Test fun `decodes file names as UTF-8 and leaves a plus alone`() {
        assertEquals(page("files/café menu.txt"), resolve("/files/caf%C3%A9%20menu.txt"))
        assertEquals(page("files/a+b.txt"), resolve("/files/a+b.txt"))
    }

    @Test fun `answers 404 for what isn't there`() {
        listOf("/nope", "/nope/", "/empty", "/empty/", "/index.html/", "/guide/index.html/x").forEach {
            assertEquals(it, missing, resolve(it))
        }
        File(root, "404.html").delete()
        assertEquals(Resolved.Missing(null), resolve("/nope"))
    }

    @Test fun `never leaves the site's folder`() {
        listOf(
            "/../outside.txt", "/guide/../../outside.txt", "/%2e%2e/outside.txt", "/..%2foutside.txt",
            "/guide/..%2f..%2foutside.txt", "/..%5coutside.txt", "//outside.txt", "/guide//index.html", "//",
            "/index.html%00", "/%", "/%2", "/%zz", "/%ff", "", "outside.txt", "http://x/index.html",
        ).forEach { assertEquals(it, missing, resolve(it)) }
    }

    @Test fun `doesn't follow links out of the folder`() {
        Files.createSymbolicLink(File(root, "link.txt").toPath(), File(temp.root, "outside.txt").toPath())
        assertEquals(missing, resolve("/link.txt"))
    }

    @Test fun `hides hidden files, except well-known ones`() {
        listOf("/.env", "/.git/config", "/guide/.secret", "/%2eenv").forEach { assertEquals(it, missing, resolve(it)) }
        assertEquals(page(".well-known/security.txt"), resolve("/.well-known/security.txt"))
    }

    @Test fun `keeps the file with the headers to itself`() {
        File(root, "_headers").writeText("/*")
        File(root, "guide/_headers").writeText("a page about it")
        for (spa in listOf(false, true)) listOf("/_headers", "/_headers/", "/%5fheaders").forEach { assertEquals(it, missing, resolve(it, spa)) }
        assertEquals(page("guide/_headers"), resolve("/guide/_headers"))
    }

    @Test fun `single-page app mode shows the start page for unknown addresses only`() {
        assertEquals(page("index.html").copy(standsIn = true), resolve("/user/42", spa = true))
        assertEquals(page("guide/index.html"), resolve("/guide/", spa = true))
        listOf("/.env", "/../outside.txt").forEach { assertEquals(it, missing, resolve(it, spa = true)) }
    }
}
