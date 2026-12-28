package io.github.lazydroidhost.app.update

import io.github.lazydroidhost.app.deploy.NotNowException
import io.github.lazydroidhost.app.deploy.SiteAsset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.security.MessageDigest

class AppUpdaterTest {
    @get:Rule val temp = TemporaryFolder()
    private val github = FakeReleases()
    private lateinit var updater: AppUpdater
    private var clock = 1_000_000_000L

    /** What Android was given: the content of the file, and whether somebody was watching. */
    private val installs = mutableListOf<Pair<String, Boolean>>()
    private var androidFails = false

    private inner class FakeReleases : AppReleases {
        var tags = listOf<String>()
        val missing = mutableSetOf<String>()
        var wrongChecksum = false
        var offline = false
        var downloads = 0

        override fun tags(current: AppVersion) = if (offline) throw IOException("offline") else tags

        override fun apk(tag: String): SiteAsset {
            if (tag in missing) throw NotNowException("$tag has no file yet.")
            return SiteAsset(if (wrongChecksum) "0".repeat(64) else sha(tag), tag.length.toLong())
        }

        override fun download(tag: String, target: File, onProgress: (Long, Long?) -> Unit): String {
            downloads++
            target.writeText(tag)
            onProgress(tag.length.toLong(), null)
            return sha(tag)
        }

        private fun sha(tag: String) = MessageDigest.getInstance("SHA-256").digest(tag.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    @Before fun start() = open("0.1.0-beta.10")

    /** Like a start of the app in this version. */
    private fun open(version: String) {
        updater = AppUpdater(
            version, github, File(temp.root, "record.json"), File(temp.root, "cache"), CoroutineScope(Dispatchers.Default),
            install = { apk, asked ->
                if (androidFails) throw IOException("full")
                installs += apk.readText() to asked
            },
            now = { clock },
        )
    }

    private fun wait(job: Job) = runBlocking { job.join() }
    private fun check(install: Boolean = false) = wait(updater.check(install))
    private val record get() = updater.status.value.record
    private val step get() = updater.status.value.step

    @Test fun `finds the newest version, and only a newer one`() {
        github.tags = listOf("v0.1.0-beta.10", "v0.1.0-beta.9", "nightly")
        check()
        assertNull(record.available)
        github.tags += listOf("v0.1.0-beta.12", "v0.1.0-beta.11")
        check()
        assertEquals("v0.1.0-beta.12", record.available)
        assertEquals(AppUpdateStep.Idle, step)
        assertEquals(0, github.downloads)
        github.tags += "v0.1.0"
        check()
        assertEquals("v0.1.0", record.available)
    }

    @Test fun `a full version never moves to a test version`() {
        open("0.1.0")
        github.tags = listOf("v0.2.0-beta.1")
        check()
        assertNull(record.available)
        github.tags += "v0.1.1"
        check()
        assertEquals("v0.1.1", record.available)
    }

    @Test fun `installs when asked to, and downloads only once`() {
        github.tags = listOf("v0.1.0-beta.11")
        check()
        wait(updater.install())
        assertEquals(listOf("v0.1.0-beta.11" to true), installs)
        assertEquals(AppUpdateStep.Installing("v0.1.0-beta.11"), step)
        wait(updater.finished(null)) // They said no.
        assertEquals(AppUpdateStep.Idle, step)
        assertEquals("v0.1.0-beta.11", record.available)
        wait(updater.install())
        assertEquals(2, installs.size)
        assertEquals(1, github.downloads)
    }

    @Test fun `installs by itself, but each version only once`() {
        github.tags = listOf("v0.1.0-beta.11")
        check(install = true)
        assertEquals(listOf("v0.1.0-beta.11" to false), installs)
        wait(updater.finished("Android didn't install it."))
        assertEquals("Android didn't install it.", record.problem)
        assertFalse(updater.due(install = true))
        open("0.1.0-beta.10")
        check(install = true)
        assertEquals(1, installs.size)
        github.tags += "v0.1.0-beta.12"
        check(install = true)
        assertEquals("v0.1.0-beta.12" to false, installs.last())
    }

    @Test fun `starts clean in the new version`() {
        github.tags = listOf("v0.1.0-beta.11")
        check(install = true)
        open("0.1.0-beta.11")
        assertNull(record.available)
        assertNull(record.tried)
        check()
        assertFalse(File(temp.root, "cache").exists())
    }

    @Test fun `says what went wrong, and tries again`() {
        github.offline = true
        check()
        assertEquals("Couldn't finish: offline", record.problem)
        assertEquals(AppUpdateStep.Idle, step)
        assertTrue(updater.due(install = false))
        github.offline = false
        github.tags = listOf("v0.1.0-beta.11")
        github.missing += "v0.1.0-beta.11"
        check()
        assertEquals("v0.1.0-beta.11 has no file yet.", record.problem)
        assertNull(record.available)
        github.missing.clear()
        github.wrongChecksum = true
        check(install = true)
        assertEquals("The download doesn't match its checksum.", record.problem)
        assertNull(record.tried)
        assertTrue(installs.isEmpty())
        github.wrongChecksum = false
        androidFails = true
        wait(updater.install())
        assertEquals("Couldn't finish: full", record.problem)
        assertEquals(AppUpdateStep.Idle, step)
    }

    @Test fun `checks every six hours`() {
        assertTrue(updater.due(install = false))
        check()
        assertFalse(updater.due(install = true))
        clock += 6 * 60 * 60 * 1000L
        assertTrue(updater.due(install = false))
        clock -= 24 * 60 * 60 * 1000L
        assertTrue(updater.due(install = false))
    }

    @Test fun `an update that was found but not installed is due as soon as it may install by itself`() {
        github.tags = listOf("v0.1.0-beta.11")
        check()
        assertFalse(updater.due(install = false))
        assertTrue(updater.due(install = true))
    }
}
