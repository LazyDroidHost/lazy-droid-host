package io.github.lazydroidhost.app.deploy

import io.github.lazydroidhost.app.program.DataStep
import io.github.lazydroidhost.app.program.PROGRAM
import io.github.lazydroidhost.app.program.ProgramPackage
import io.github.lazydroidhost.app.program.newKey
import io.github.lazydroidhost.app.program.sign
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
import java.security.KeyPair
import java.security.MessageDigest

class DeployerTest {
    @get:Rule val temp = TemporaryFolder()
    private val repo = Repo("me", "site")
    private val github = FakeGitHub()
    private lateinit var store: SiteStore
    private lateinit var deployer: Deployer
    private var clock = 1_000L
    private var allowsUnsigned = false
    /** Which repositories have the data of another one. */
    private val data = mutableMapOf<String, String>()
    private val told = mutableListOf<String>()

    @Before fun start() {
        store = SiteStore(temp.newFolder("files"), "main")
        deployer = newDeployer()
    }

    private fun newDeployer() =
        Deployer(store, github, temp.newFolder(), CoroutineScope(Dispatchers.Default), programPackage = ProgramPackage(listOf("armeabi-v7a")), now = { clock++ }, tell = { told += it }, allowsUnsigned = { allowsUnsigned }, dataOf = { data[it] ?: it })

    private fun check(install: Boolean = true, retry: Boolean = false, from: Repo = repo, trust: Boolean = false) =
        runBlocking { deployer.check(from, install, retry, trust).join() }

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

        /** Who signs a web app. Those without anybody in here are websites. */
        val signers = mutableMapOf<String, KeyPair?>()

        fun publishProgram(tag: String, signer: KeyPair?, vararg files: Pair<String, String> = arrayOf("ldh.json" to """{"program":"server"}""", "server" to PROGRAM)) {
            publish(tag, *files)
            signers[tag] = signer
        }

        /** Its name, if it isn't the one that the phone knows. The signatures are for this one. */
        var name: Repo? = null
        override fun latest(repo: Repo) = Latest(latestTag(repo), name?.toString()?.takeIf { it != "$repo" })

        private val signatures = mutableMapOf<Any, String>()
        override fun signature(repo: Repo, tag: String) = signers[tag]?.let { key -> signatures.getOrPut(listOf(key, tag, sha(tag))) { sign(key, name ?: repo, tag, sha(tag)) } }

        override fun siteAsset(repo: Repo, tag: String, work: File) = SiteAsset(
            if (tag in wrongChecksum) "0".repeat(64) else sha(tag), zips.getValue(tag).length(),
            if (tag in signers) SiteAsset.PROGRAM_ZIP else SiteAsset.SITE_ZIP,
        )

        override fun download(repo: Repo, tag: String, name: String, target: File, onProgress: (Long, Long?) -> Unit): String {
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

    @Test fun `says which headers can't be used, and goes live all the same`() {
        github.publish("v1", "index.html" to "v1", "_headers" to "/*\n  X-Frame-Options: DENY\n  Set-Cookie: a=b"); check()
        assertEquals("v1", page)
        assertNull(record.problem)
        val warning = "Not everything in the file _headers can be used. Line 3: Set-Cookie can't be changed."
        assertEquals(warning, deployer.status.value.live!!.warning)
        assertEquals(listOf("v1 was installed, and is live now.", "v1: $warning"), told)
        // Still there after a restart of the app and a check that finds nothing new.
        deployer = newDeployer(); check()
        assertEquals(warning, deployer.status.value.live!!.warning)
        github.publish("v2", "index.html" to "v2", "_headers" to "/*\n  X-Frame-Options: DENY"); check()
        assertNull(deployer.status.value.live!!.warning)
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

    // Web apps with a program

    private val mine = newKey()
    private val stranger = newKey()

    @Test fun `installs a signed web app and remembers who signed it`() {
        github.publishProgram("v1", mine)
        check()
        assertEquals("v1", live)
        assertTrue(store.current()!!.isProgram)
        assertEquals(store.current()!!.signer, record.signer)
        github.publishProgram("v2", mine)
        check()
        assertEquals("v2", live)
        assertNull(record.problem)
    }

    @Test fun `waits for the signature`() {
        github.publishProgram("v1", null)
        check()
        assertNull(live)
        assertEquals(0, github.downloads)
        assertTrue(record.problem!!, record.problem!!.startsWith("v1 has no signature yet."))
        assertEquals("v1", record.unsignedTag)
        github.signers["v1"] = mine
        check()
        assertEquals("v1", live)
    }

    @Test fun `refuses another key until somebody enters the repository again`() {
        github.publishProgram("v1", mine)
        check()
        github.publishProgram("v2", stranger)
        check()
        assertEquals("v1", live)
        assertTrue(record.problem!!, "another key" in record.problem!!)
        // Neither "Install" nor "Check now" is enough.
        check(retry = true)
        assertEquals("v1", live)
        assertEquals(0, github.downloads - 1)
        check(retry = true, trust = true)
        assertEquals("v2", live)
        github.publishProgram("v3", mine)
        check()
        assertEquals("v2", live)
    }

    @Test fun `a web app never turns into an unsigned website by itself, and the other way around`() {
        github.publishProgram("v1", mine)
        check()
        github.publish("v2")
        check()
        assertEquals("v1", live)
        assertTrue(record.problem!!, "this one isn't" in record.problem!!)

        val other = Repo("me", "other")
        github.publish("v3")
        check(from = other)
        assertEquals("v3", live)
        github.publishProgram("v4", mine)
        check(from = other)
        assertEquals("v3", live)
        assertTrue(record.problem!!, "has one" in record.problem!!)
    }

    @Test fun `still knows the key if its record is lost`() {
        github.publishProgram("v1", mine)
        check()
        File(store.home, "deploy.record").delete()
        github.publishProgram("v2", stranger)
        check()
        assertEquals("v1", live)
    }

    @Test fun `tries the same file again with a corrected signature`() {
        github.publishProgram("v1", mine)
        check()
        github.publishProgram("v2", stranger)
        check()
        github.signers["v2"] = mine
        check()
        assertEquals("v2", live)
    }

    @Test fun `refuses a web app that this phone can't run`() {
        github.publishProgram("v1", mine, "ldh.json" to """{"program":"server"}""", "server" to "#!/bin/sh")
        check()
        assertNull(live)
        assertTrue(record.problem!!, "isn't built for Android" in record.problem!!)
    }

    // From a branch

    private inner class FakeGit : ReleaseSource {
        var commit = ""
        var fetched = 0
        var asset: (File) -> SiteAsset = { throw RefusedException("There is no index.html.") }

        fun push(commit: String, version: String?, signer: KeyPair? = null, program: Boolean = false, content: String = commit) {
            this.commit = commit
            val zip = zipOf(File(temp.newFolder(), "x.zip"), *if (program) arrayOf("ldh.json" to """{"program":"server"}""", "server" to PROGRAM + content) else arrayOf("index.html" to content))
            val sha = MessageDigest.getInstance("SHA-256").digest(zip.readBytes()).joinToString("") { "%02x".format(it) }
            asset = { work ->
                val file = zip.copyTo(File(work.apply { mkdirs() }, "branch.zip"), overwrite = true)
                SiteAsset(sha, zip.length(), if (program) SiteAsset.PROGRAM_ZIP else SiteAsset.SITE_ZIP, Fetched(file, version, signer?.let { sign(it, Repo("me", "site"), version!!, sha) }))
            }
        }

        override fun latestTag(repo: Repo) = commit
        override fun siteAsset(repo: Repo, tag: String, work: File) = asset(work).also { fetched++ }
        override fun signature(repo: Repo, tag: String) = null
        override fun download(repo: Repo, tag: String, name: String, target: File, onProgress: (Long, Long?) -> Unit) = throw AssertionError("It's here already.")
    }

    private val git = FakeGit()
    private val branch = Repo("me", "site", GitPlace("a1", "git.example.com"))
    private fun fromBranch() { deployer = Deployer(store, BothSources(github, git), temp.newFolder(), CoroutineScope(Dispatchers.Default), programPackage = ProgramPackage(listOf("armeabi-v7a")), now = { clock++ }, allowsUnsigned = { allowsUnsigned }) }

    @Test fun `takes each commit of a branch for a version`() {
        fromBranch()
        git.push("c1", "v1.0"); check(from = branch)
        assertEquals(listOf("v1.0", "c1", "git.example.com/me/site"), store.current()!!.run { listOf(tag, commit, repo) })
        check(from = branch)
        assertEquals(1, git.fetched)
        // Without a version in its message, the commit is the name. The same version again is another one.
        git.push("c2", null); check(from = branch)
        assertEquals("c2", live)
        git.push("c3", "v1.0"); check(from = branch)
        assertEquals("v1.0" to "c3", store.current()!!.run { tag to commit })
        // Somebody took the last commit back.
        git.push("c2", null); check(from = branch)
        assertEquals("c2" to 3, live to git.fetched)
        // The same files in a new commit.
        git.push("c4", "v2", content = "c2"); check(from = branch)
        assertEquals("v2" to "c4", store.current()!!.run { tag to commit })
        assertNull(record.problem)
    }

    @Test fun `doesn't fetch a commit again that was no good`() {
        fromBranch()
        git.commit = "c1"
        repeat(2) { check(from = branch) }
        assertEquals("c1 was refused. There is no index.html.", record.problem)
        git.push("c2", "v2", program = true)
        repeat(2) { check(from = branch) }
        assertEquals("c2" to 1, record.unsignedTag to git.fetched)
        allowsUnsigned = true
        check(from = branch)
        assertEquals("v2", live)
    }

    @Test fun `a signature in a branch is for the version in the commit message`() {
        fromBranch()
        git.push("c1", "v1", mine, program = true); check(from = branch)
        assertNull(record.problem)
        assertEquals("v1" to true, live to (store.current()!!.signer != null))
        git.push("c2", "v2", stranger, program = true); check(from = branch)
        assertTrue(record.problem!!, "another key" in record.problem!!)
        assertEquals("v1", live)
    }

    // A new version of a web app has to prove itself

    private fun web(tag: String, manifest: String = """{"program":"server"}""") = github.publishProgram(tag, mine, "ldh.json" to manifest, "server" to PROGRAM + tag)
    private val folder get() = store.current()!!.folder
    private fun step() = deployer.step(folder)

    @Test fun `the first version has nothing to prove, the second one has`() {
        web("v1")
        check()
        assertNull(step())
        web("v2")
        check()
        val step = step() as DataStep.Keep
        // Nothing else happens until that's over.
        web("v3")
        check()
        assertEquals("v2", live)
        runBlocking { deployer.passed("another") }
        assertNotNull(step())
        runBlocking { deployer.passed(step.copy) }
        assertNull(step())
        assertNull(record.problem)
        check()
        assertEquals("v3", live)
        assertTrue((step() as DataStep.Keep).copy != step.copy)
    }

    @Test fun `goes back to the version before, with its data, and doesn't try again by itself`() {
        web("v1")
        check()
        val old = folder
        web("v2")
        check()
        val copy = step()!!.copy
        assertTrue(runBlocking { deployer.failed(copy, "It crashed.") })
        assertEquals("v1", live)
        assertEquals(DataStep.Restore(copy), step())
        assertTrue(record.problem!!, "v2 didn't work, so v1 is back" in record.problem!! && "It crashed." in record.problem!!)
        assertEquals(listOf(old), store.versions().map { it.folder })
        // Also after the phone was off in between.
        deployer = newDeployer()
        assertEquals(DataStep.Restore(copy), step())
        runBlocking { deployer.restored(copy) }
        assertNull(step())

        val downloads = github.downloads
        check()
        check()
        assertEquals("v1" to downloads, live to github.downloads)
        assertTrue("v2 didn't work" in record.problem!!)
        check(retry = true)
        assertEquals("v2", live)
        assertTrue(step() is DataStep.Keep)
        runBlocking { deployer.failed(step()!!.copy, "Again.") }
        runBlocking { deployer.restored(step()!!.copy) }
        web("v3")
        check()
        assertEquals("v3", live)
    }

    @Test fun `going back by hand in the middle of it also brings the data back`() {
        web("v1")
        check()
        web("v2")
        check()
        val copy = step()!!.copy
        runBlocking { deployer.switchTo(store.versions().first { it.tag == "v1" }).join() }
        assertEquals("v1", live)
        assertEquals(DataStep.Restore(copy), step())
        assertTrue(!runBlocking { deployer.failed(copy, "Too late.") })
        runBlocking { deployer.restored(copy) }
        // Later on, versions change without touching the data.
        runBlocking { deployer.switchTo(store.versions().first { it.tag == "v2" }).join() }
        assertEquals("v2", live)
        assertNull(step())
    }

    @Test fun `keeps the version that may have to come back`() {
        for (tag in listOf("v1", "v2", "v3")) {
            web(tag)
            check()
            step()?.let { runBlocking { deployer.passed(it.copy) } }
        }
        runBlocking { deployer.switchTo(store.versions().first { it.tag == "v1" }).join() }
        web("v4")
        check()
        assertTrue(store.versions().any { it.tag == "v1" })
        runBlocking { deployer.failed(step()!!.copy, "It crashed.") }
        assertEquals("v1", live)
        // Not v3, which was left on purpose.
        github.zips.remove("v4")
        check()
        assertEquals("v1", live)
    }

    @Test fun `waits until the user has filled in what is new`() {
        val missing = mutableListOf<String>()
        deployer = Deployer(
            store, github, temp.newFolder(), CoroutineScope(Dispatchers.Default), programPackage = ProgramPackage(listOf("armeabi-v7a")), now = { clock++ },
            lacks = { if (it.tag == "v1") emptyList() else missing },
        )
        web("v1")
        check()
        missing += "Your address"
        web("v2")
        check()
        assertEquals("v1", live)
        assertEquals("v2", deployer.status.value.waiting?.tag)
        assertTrue("Your address" in record.problem!!)
        check()
        assertTrue("Your address" in record.problem!!)
        runBlocking { deployer.filledIn().join() }
        assertEquals("v1", live)
        missing.clear()
        runBlocking { deployer.filledIn().join() }
        assertEquals("v2", live)
        assertNull(record.problem)
        assertTrue(step() is DataStep.Keep)
    }

    @Test fun `a web app without a safety net isn't updated`() {
        var hold: String? = null
        deployer = Deployer(store, github, temp.newFolder(), CoroutineScope(Dispatchers.Default), programPackage = ProgramPackage(listOf("armeabi-v7a")), now = { clock++ }, hold = { hold })
        hold = "Runner 1 needs an update first."
        web("v1")
        check()
        assertEquals("v1", live)
        web("v2")
        check()
        assertEquals("v1" to "v2 has to wait. Runner 1 needs an update first.", live to record.problem)
        hold = null
        check()
        assertEquals("v2", live)
    }

    /** Like [check], and a new version of a web app then proves itself. */
    private fun checkAndTry(trust: Boolean = false) {
        check(retry = trust, trust = trust)
        store.trial()?.let { runBlocking { deployer.passed(it.copy) } }
    }

    @Test fun `installs an unsigned web app only if the user allows it`() {
        github.publishProgram("v1", null)
        checkAndTry()
        assertNull(live)
        allowsUnsigned = true
        checkAndTry()
        assertEquals("v1", live)
        assertTrue(store.current()!!.isProgram)
        assertNull(store.current()!!.signer)
        assertNull(record.problem)
        assertNull(record.unsignedTag)
        github.publishProgram("v2", null)
        checkAndTry()
        assertEquals("v2", live)
        allowsUnsigned = false
        github.publishProgram("v3", null)
        checkAndTry()
        assertEquals("what is there stays online", "v2", live)
        assertEquals("v3", record.unsignedTag)
    }

    @Test fun `still knows the key after unsigned versions, and refuses another one`() {
        val mine = newKey()
        github.publishProgram("v1", mine)
        checkAndTry()
        val signer = record.signer
        allowsUnsigned = true
        github.publishProgram("v2", null)
        checkAndTry()
        assertEquals("v2", live)
        assertEquals(signer, record.signer)
        github.publishProgram("v3", newKey())
        checkAndTry()
        assertEquals("v2", live)
        assertTrue(record.problem!!, record.problem!!.contains("another key"))
        github.publishProgram("v4", mine)
        checkAndTry()
        assertEquals("v4", live)
    }

    @Test fun `remembers the first key that comes after unsigned versions`() {
        allowsUnsigned = true
        github.publishProgram("v1", null)
        checkAndTry()
        github.publishProgram("v2", newKey())
        checkAndTry()
        assertEquals("v2", live)
        assertEquals(store.current()!!.signer, record.signer)
        github.publishProgram("v3", newKey())
        checkAndTry()
        assertEquals("v2", live)
    }

    @Test fun `allowing unsigned releases doesn't let a website turn into a web app, or the other way around`() {
        allowsUnsigned = true
        github.publish("v1")
        checkAndTry()
        github.publishProgram("v2", null)
        checkAndTry()
        assertEquals("v1", live)
        assertTrue(record.problem!!, record.problem!!.contains("without a program"))
        checkAndTry(trust = true)
        assertEquals("v2", live)
        github.publish("v3")
        checkAndTry()
        assertEquals("v2", live)
        assertTrue(record.problem!!, record.problem!!.contains("this release has none"))
    }

    // A repository with another name

    private val renamed = Repo("me", "renamed")

    @Test fun `offers the new name of a repository, and goes on with the data under it`() {
        web("v1")
        check()
        assertNull(record.movedTo)
        // The makers rename it, and sign the next version for the new name.
        github.name = renamed
        web("v2")
        check()
        assertEquals("v1", live)
        assertEquals("me/renamed", record.movedTo)
        assertEquals(renamed, deployer.status.value.movedTo(repo))
        assertTrue(record.problem!!, "refused" in record.problem!!)
        // Also while there is no network, and after a restart.
        github.offline = true; check(); github.offline = false
        deployer = newDeployer()
        check()
        assertEquals("me/renamed", record.movedTo)

        data["me/renamed"] = "me/site"
        check(retry = true, from = renamed)
        assertEquals("v2", live)
        assertNull(record.movedTo)
        assertNull(record.problem)
        // It's an update like any other: with a copy of the data, and a way back.
        val step = step() as DataStep.Keep
        runBlocking { deployer.failed(step.copy, "It crashed.") }
        assertEquals("v1" to DataStep.Restore(step.copy), live to step())
    }

    @Test fun `with a new name, what is installed isn't fetched again`() {
        web("v1")
        check()
        github.name = renamed
        data["me/renamed"] = "me/site"
        val downloads = github.downloads
        check(retry = true, from = renamed)
        assertEquals("v1" to downloads, live to github.downloads)
        assertNull(record.problem)
        assertNull(step())
    }

    @Test fun `the data only goes to a web app with the same key, until somebody enters the repository again`() {
        web("v1")
        check()
        data["me/renamed"] = "me/site"
        github.publishProgram("v2", newKey())
        check(retry = true, from = renamed)
        assertEquals("v1", live)
        assertTrue(record.problem!!, "another key" in record.problem!! && "It then gets the data" in record.problem!!)
        check(retry = true, from = renamed, trust = true)
        assertEquals("v2", live)
        assertTrue(step() is DataStep.Keep)
    }

    @Test fun `another web app doesn't take over the data`() {
        web("v1")
        check()
        web("v2")
        check(retry = true, from = renamed, trust = true)
        assertEquals("v2", live)
        assertNull(step())
    }
}
