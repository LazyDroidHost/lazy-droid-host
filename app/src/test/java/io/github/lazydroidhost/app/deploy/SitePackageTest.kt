package io.github.lazydroidhost.app.deploy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SitePackageTest {
    @get:Rule val temp = TemporaryFolder()
    private val target by lazy { temp.newFolder("a", "b", "site") }
    private val zip by lazy { File(temp.root, "site.zip") }

    private fun refusal(sitePackage: SitePackage = SitePackage()) =
        assertThrows(RefusedException::class.java) { sitePackage.unpack(zip, target) }.message!!

    @Test fun `unpacks a site`() {
        zipOf(zip, "guide/" to "", "guide/index.html" to "guide", "index.html" to "home", "files/café menu.txt" to "un café", "./a.txt" to "a")
        SitePackage().unpack(zip, target)
        assertEquals("home", File(target, "index.html").readText())
        assertEquals("guide", File(target, "guide/index.html").readText())
        assertEquals("un café", File(target, "files/café menu.txt").readText())
        assertEquals("a", File(target, "a.txt").readText())
    }

    @Test fun `needs index html at the top`() {
        zipOf(zip, "readme.txt" to "x")
        assertTrue(refusal().contains("no index.html"))
    }

    @Test fun `says which folder index html is in`() {
        zipOf(zip, "dist/index.html" to "x")
        assertTrue(refusal().contains("\"dist\""))
    }

    @Test fun `never writes outside the folder`() {
        listOf("../evil.txt", "a/../../evil.txt", "/evil.txt", "..\\evil.txt", "a//evil.txt").forEach { name ->
            zipOf(zip, "index.html" to "x", name to "evil")
            assertTrue(name, refusal().contains("unsafe path"))
            assertFalse(name, temp.root.walk().any { it.name.contains("evil") })
            target.deleteRecursively(); target.mkdirs()
        }
    }

    @Test fun `refuses symbolic links`() {
        zipOf(zip, "index.html" to "x", "link" to "/etc/hosts").patchEntry("link") { bytes, at ->
            bytes[at + 5] = 3 // made on Unix
            bytes[at + 41] = 0xA1.toByte() // file type: link
        }
        assertTrue(refusal().contains("symbolic links"))
    }

    @Test fun `accepts ordinary files from Unix`() {
        zipOf(zip, "index.html" to "x").patchEntry("index.html") { bytes, at ->
            bytes[at + 5] = 3
            bytes[at + 41] = 0x81.toByte() // file type: regular
        }
        SitePackage().unpack(zip, target)
    }

    @Test fun `refuses encryption`() {
        zipOf(zip, "index.html" to "x").patchEntry("index.html") { bytes, at -> bytes[at + 8] = (bytes[at + 8].toInt() or 1).toByte() }
        assertTrue(refusal().contains("encrypted"))
    }

    @Test fun `refuses the same path twice`() {
        zipOf(zip, "index.html" to "x", "a" to "file", "a/b.txt" to "needs a folder named a")
        assertTrue(refusal().contains("twice"))
    }

    @Test fun `keeps to the limits, whatever the zip claims`() {
        zipOf(zip, "index.html" to "x", "zeros.bin" to "0".repeat(3_000_000))
        assertTrue(refusal(SitePackage(maxFiles = 1)).contains("more than 1 files"))
        assertTrue(refusal(SitePackage(maxBytes = 2_000_000)).contains("unpacks to more"))
        // Now the zip says that the big file has 5 bytes.
        zip.patchEntry("zeros.bin") { bytes, at -> bytes[at + 24] = 5; (25..27).forEach { bytes[at + it] = 0 } }
        target.deleteRecursively(); target.mkdirs()
        assertThrows(Exception::class.java) { SitePackage(maxBytes = 2_000_000).unpack(zip, target) }
        assertTrue(target.walk().sumOf { if (it.isFile) it.length() else 0 } <= 2_100_000)
    }

    @Test fun `counts folders like files, also those that only a path names`() {
        // 3 files and 4 folders.
        zipOf(zip, "index.html" to "x", "a/b/c/one.txt" to "1", "a/b/c/two.txt" to "2", "a/" to "", "d/" to "")
        assertEquals("It has more than 6 files.", refusal(SitePackage(maxFiles = 6)))
        assertTrue(target.walk().drop(1).count() <= 6)
        target.deleteRecursively(); target.mkdirs()
        SitePackage(maxFiles = 7).unpack(zip, target)
        assertEquals("2", File(target, "a/b/c/two.txt").readText())
    }

    @Test fun `refuses folders that are nested too deep`() {
        fun path(folders: Int) = "f/".repeat(folders)
        zipOf(zip, "index.html" to "x", "${path(49)}a.txt" to "a", path(50) to "")
        SitePackage().unpack(zip, target)
        assertEquals("a", File(target, "${path(49)}a.txt").readText())
        for (name in listOf("${path(50)}a.txt", path(51))) {
            target.deleteRecursively(); target.mkdirs()
            zipOf(zip, "index.html" to "x", name to "")
            assertEquals(name, "It has folders nested more than 50 levels deep.", refusal())
            assertFalse(name, File(target, "f").exists())
        }
        zipOf(zip, "index.html" to "x", "a/b/c.txt" to "c")
        target.deleteRecursively(); target.mkdirs()
        assertEquals("It has folders nested more than 2 levels deep.", refusal(SitePackage(maxDepth = 2)))
    }

    @Test fun `refuses what isn't a zip`() {
        listOf("", "PK", "<html>Not a zip</html>", "x".repeat(100_000)).forEach {
            zip.writeText(it)
            assertTrue(refusal().contains("valid zip"))
        }
        zipOf(zip, "index.html" to "x".repeat(10_000))
        zip.writeBytes(zip.readBytes().copyOf(60))
        assertTrue(refusal().contains("valid zip"))
    }
}
