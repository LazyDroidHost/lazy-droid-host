package io.github.lazydroidhost.app.deploy

import io.github.lazydroidhost.app.site.SiteStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.security.MessageDigest

class DeployerTest {
    @get:Rule val temp = TemporaryFolder()
    private val repo = Repo("me", "site")
    private val github = FakeGitHub()
    private lateinit var store: SiteStore
    private lateinit var deployer: Deployer
    private var clock = 1_000L

    @Before fun start() {
        store = SiteStore(temp.newFolder("files"), "main")
        deployer = newDeployer()
    }

    private fun newDeployer() =
        Deployer(store, github, temp.newFolder(), CoroutineScope(Dispatchers.Default), now = { clock++ })

    private fun check(install: Boolean = true, retry: Boolean = false, from: Repo = repo) =
        runBlocking { deployer.check(from, install, retry).join() }

    private val live get() = store.current()?.tag
    private val record get() = deployer.status.value.record
    private val page get() = File(store.currentRoot(), "index.html").readText()

    /** A pretend GitHub whose latest release is the last one published. */
    private inner class FakeGitHub : ReleaseSource {
        val zips = linkedMapOf<String, File>()
        val wrongChecksum = mutableSetOf<String>()
        var offline = false
        var downloads = 0

        fun publish(tag: String, vararg files: Pair<String, String> = arrayOf("index.html" to tag)) {
            zips.remove(tag)
            zips[tag] = zipOf(File(temp.newFolder(), "site.zip"), *files)
        }

        private fun sha(tag: String) = MessageDigest.getInstance("SHA-256").digest(zips.getValue(tag).readBytes()).joinToString("") { "%02x".format(it) }

        override fun latestTag(repo: Repo): String? {
            if (offline) throw IOException("offline")
            return zips.keys.lastOrNull()
        }

        override fun siteAsset(repo: Repo, tag: String) =
            SiteAsset(if (tag in wrongChecksum) "0".repeat(64) else sha(tag), zips.getValue(tag).length())

        override fun download(repo: Repo, tag: String, target: File, onProgress: (Long, Long?) -> Unit): String {
            downloads++
            zips.getValue(tag).copyTo(target, overwrite = true)
            return sha(tag)
        }
    }

    @Test fun `installs a release once`() {
        github.publish("v1")
        check()
        assertEquals("v1", live)
        assertEquals("v1", page)
        assertNull(record.problem)
        check()
        assertEquals(1, github.downloads)
    }

    @Test fun `updates, and keeps three versions`() {
        (1..5).forEach { github.publish("v$it"); check() }
        assertEquals("v5", live)
        assertEquals(listOf("v5", "v4", "v3"), store.versions().map { it.tag })
    }

    @Test fun `a refused release leaves the old one online and isn't downloaded again`() {
        github.publish("v1"); check()
        github.publish("v2", "readme.txt" to "no index"); check()
        assertEquals("v1", page)
        assertTrue(record.problem!!.startsWith("v2 was refused."))
        github.offline = true; check(); github.offline = false
        check()
        assertEquals(2, github.downloads)
        assertTrue(record.problem!!.startsWith("v2 was refused."))
        check(retry = true)
        assertEquals(3, github.downloads)
    }

    @Test fun `a corrected file under the same tag is picked up`() {
        github.publish("v1", "oops.txt" to ""); check()
        assertNull(live)
        github.publish("v1", "index.html" to "fixed"); check()
        assertEquals("fixed", page)
        assertNull(record.problem)
    }

    @Test fun `refuses a download that doesn't match its checksum`() {
        github.publish("v1"); check()
        github.publish("v2"); github.wrongChecksum += "v2"; check()
        assertEquals("v1", page)
        assertTrue(record.problem!!.contains("checksum"))
    }

    @Test fun `the next check doesn't undo a rollback, but a newer release installs`() {
        github.publish("v1"); check()
        github.publish("v2"); check()
        runBlocking { deployer.switchTo(store.versions().last()).join() }
        assertEquals("v1", page)
        check()
        deployer = newDeployer() // also not after a restart of the app
        check()
        assertEquals("v1", live)
        github.publish("v3"); check()
        assertEquals("v3", live)
    }

    @Test fun `never deletes the live version`() {
        github.publish("v1"); check()
        val first = store.current()!!
        github.publish("v2"); check()
        runBlocking { deployer.switchTo(first).join() }
        store.prune(keep = 1)
        assertEquals(listOf("v2", "v1"), store.versions().map { it.tag })
        assertEquals("v1", page)
    }

    @Test fun `asks first`() {
        github.publish("v1"); check(install = false)
        assertEquals("v1", record.available)
        assertNull(live)
        assertEquals(0, github.downloads)
        check(install = true)
        assertEquals("v1", live)
        assertNull(record.available)
    }

    @Test fun `goes back when the newest release is withdrawn`() {
        github.publish("v1"); check()
        github.publish("v2"); check()
        github.zips.remove("v2"); check()
        assertEquals("v1", live)
        assertEquals(2, github.downloads)
    }

    @Test fun `stays online without a network and says why`() {
        github.publish("v1"); check()
        github.offline = true; check()
        assertEquals("v1", page)
        assertTrue(record.problem!!.contains("offline"))
        github.offline = false; check()
        assertNull(record.problem)
        assertNotNull(record.checkedAt)
    }

    @Test fun `another repository starts fresh, and the old site stays until its first install`() {
        github.publish("v1"); check()
        github.zips.clear()
        val other = Repo("me", "other")
        check(from = other)
        assertEquals("v1", live)
        assertTrue(record.problem!!.contains("no full release"))
        github.publish("v1", "index.html" to "other"); check(from = other)
        assertEquals("other", page)
    }

    @Test fun `cleans up after an interrupted install`() {
        File(store.home, ".incoming").mkdirs()
        File(store.home, ".incoming/index.html").writeText("half")
        File(store.home, "v0-deadbeef").mkdirs()
        File(store.home, "v0-deadbeef/index.html").writeText("no record")
        github.publish("v1"); check()
        assertEquals(setOf(store.current()!!.folder), store.home.listFiles()!!.filter { it.isDirectory }.map { it.name }.toSet())
    }

    @Test fun `copes with odd tag names`() {
        listOf("release/1.0", "../../evil", ".hidden", "ü", "a b").forEach { tag ->
            github.publish(tag, "index.html" to "tag $tag"); check()
            assertEquals(tag, live)
            assertEquals("tag $tag", page)
        }
        assertEquals(store.home, store.currentRoot().parentFile)
    }

    @Test fun `deletes a website for good, also for checks that were waiting`() {
        github.publish("v1")
        check()
        runBlocking { deployer.delete().join() }
        assertTrue(!store.home.exists())
        check()
        assertTrue(!store.home.exists())
        assertNull(deployer.status.value.live)
    }
}
