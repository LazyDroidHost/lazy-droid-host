package io.github.lazydroidhost.app.site

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SiteStoreTest {
    @get:Rule val temp = TemporaryFolder()
    private val store by lazy { SiteStore(temp.root, "main") }

    private fun install(tag: String, sha: String): SiteVersion {
        File(store.startInstall(), "index.html").writeText(tag)
        return store.finishInstall("me/site", tag, sha.repeat(64), now = 1)
    }

    @Test fun `serves the welcome page until a version is live`() {
        assertEquals(store.welcome, store.currentRoot())
        val version = install("v1", "a")
        assertNull(store.current())
        store.activate(version)
        assertEquals(version, store.current())
        assertEquals("v1", File(store.currentRoot(), "index.html").readText())
    }

    @Test fun `ignores a pointer to nothing, or out of the folder`() {
        store.home.mkdirs()
        File(temp.root, "index.html").writeText("no")
        listOf("v9", "", "..", "../..", "a/b", ".hidden").forEach {
            File(store.home, "current").writeText(it)
            assertEquals(it, store.welcome, store.currentRoot())
        }
    }

    @Test fun `ignores damaged records`() {
        val good = install("v1", "a")
        File(store.home, "broken.json").writeText("{")
        File(store.home, "evil.json").writeText("""{"folder":"../..","repo":"","tag":"","sha256":"","installedAt":9}""")
        assertEquals(listOf(good), store.versions())
    }
}
