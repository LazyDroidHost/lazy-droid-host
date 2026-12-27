package io.github.lazydroidhost.app.site

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SiteStoreTest {
    @get:Rule val temp = TemporaryFolder()
    private val store by lazy { SiteStore(temp.root) }
    private val home by lazy { File(temp.root, "sites/main").apply { mkdirs() } }

    @Test fun `serves the welcome page until a version is live`() {
        assertNull(store.currentVersion())
        assertEquals(store.welcome, store.currentRoot())
    }

    @Test fun `serves the version the pointer names`() {
        File(home, "v1.2.0").mkdir()
        File(home, "v1.2.0/index.html").writeText("hi")
        File(home, "current").writeText("v1.2.0\n")
        assertEquals("v1.2.0", store.currentVersion())
        assertEquals(File(home, "v1.2.0"), store.currentRoot())
    }

    @Test fun `ignores a pointer to nothing, or out of the folder`() {
        File(temp.root, "index.html").writeText("no")
        listOf("v9", "", "..", "../..", "a/b", ".hidden").forEach {
            File(home, "current").writeText(it)
            assertEquals(it, store.welcome, store.currentRoot())
        }
    }
}
