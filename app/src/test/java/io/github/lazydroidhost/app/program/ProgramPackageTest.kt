package io.github.lazydroidhost.app.program

import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.SiteSettings
import io.github.lazydroidhost.app.deploy.RefusedException
import io.github.lazydroidhost.app.deploy.Repo
import io.github.lazydroidhost.app.site.SiteVersion
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

/** The start of a program: what it is, and for which processor. All of it is plain text characters, so it fits into a String. */
fun program(type: Int = 3, machine: Char = '\u00B7') = "\u007FELF\u0002\u0001\u0001" + "\u0000".repeat(9) + type.toChar() + "\u0000" + machine + "\u0000" + "rest"

/** As UTF-8, arm64's number would become two bytes. So the tests' phone gets a 32-bit one. */
const val PROGRAM = "\u007FELF\u0001\u0001\u0001\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0003\u0000\u0028\u0000rest"

fun newKey(curve: String = "secp256r1"): KeyPair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec(curve)) }.generateKeyPair()

fun sign(key: KeyPair, repo: Repo, tag: String, sha256: String): String {
    val signature = Signature.getInstance("SHA256withECDSA").run {
        initSign(key.private)
        update(ProgramSignature.message(repo, tag, sha256).toByteArray())
        sign()
    }
    val base64 = Base64.getEncoder()
    return """{"key":"${base64.encodeToString(key.public.encoded)}","signature":"${base64.encodeToString(signature)}"}"""
}

class ProgramPackageTest {
    @get:Rule val temp = TemporaryFolder()

    private fun folder(manifest: String, vararg files: Pair<String, String>): File = temp.newFolder().also { root ->
        File(root, "ldh.json").writeText(manifest)
        for ((name, content) in files) File(root, name).apply { parentFile!!.mkdirs() }.writeText(content, Charsets.ISO_8859_1)
    }

    private fun find(folder: File, vararg abis: String = arrayOf("arm64-v8a", "armeabi-v7a")) = ProgramPackage(abis.toList()).program(folder)
    private fun refusal(folder: File, vararg abis: String = arrayOf("arm64-v8a", "armeabi-v7a")) =
        assertThrows(RefusedException::class.java) { find(folder, *abis) }.message!!

    @Test fun `finds the program for the phone's processor`() {
        assertEquals("server", find(folder("""{"program":"server","later":true}""", "server" to program())))
        val both = folder("""{"program":"bin/{abi}/server"}""", "bin/arm64-v8a/server" to program(), "bin/armeabi-v7a/server" to program(machine = '('))
        assertEquals("bin/arm64-v8a/server", find(both))
        assertEquals("bin/armeabi-v7a/server", find(both, "armeabi-v7a"))
        val old = folder("""{"program":"bin/{abi}/server"}""", "bin/armeabi-v7a/server" to program(machine = '('))
        assertEquals("bin/armeabi-v7a/server", find(old))
    }

    @Test fun `says what is wrong with a package`() {
        assertTrue("can't be read" in refusal(folder("no json")))
        assertTrue("can't be read" in refusal(folder("{}")))
        for (health in listOf("healthz", "http://a/b", "/a b")) assertTrue(health, "health" in refusal(folder("""{"program":"server","health":"$health"}""", "server" to program())))
        for (path in listOf("../server", "/server", "a//b", "", "a\\\\b")) assertTrue(path, "path in the package" in refusal(folder("""{"program":"$path"}""")))
        assertTrue("no program at server" in refusal(folder("""{"program":"server"}""")))
        assertTrue("isn't built for Android" in refusal(folder("""{"program":"server"}""", "server" to "#!/bin/sh and more than that")))
        assertTrue("isn't built for Android" in refusal(folder("""{"program":"server"}""", "server" to program(type = 2))))
        assertTrue("another kind of processor (x86_64)" in refusal(folder("""{"program":"server"}""", "server" to program(machine = '>'))))
        assertTrue("This phone needs armeabi-v7a" in refusal(folder("""{"program":"server"}""", "server" to program()), "armeabi-v7a"))
    }

    @Test fun `refuses a manifest that is too big, before reading it`() {
        val manifest = """{"program":"server"}"""
        assertEquals("server", find(folder(manifest.padEnd(256 * 1024), "server" to program())))
        assertEquals("ldh.json is bigger than 256 KB.", refusal(folder(manifest.padEnd(256 * 1024 + 1), "server" to program())))
    }

    // Signatures

    private val repo = Repo("Me", "App")

    /** The same file is in LazyDroidHost/ldh-cli, with a test that does the same. So a phone never refuses what ldh packs. */
    private val examples = Json.parseToJsonElement(javaClass.getResource("/web-app-examples.json")!!.readText()).jsonObject

    @Test fun `agrees with ldh about what is fine`() {
        fun packed(manifest: JsonElement) = folder(manifest.toString(), "server" to program(), "bin/server" to program())
        val accepted = examples.getValue("accepted").jsonObject
        val refused = examples.getValue("refused").jsonObject
        assertTrue(accepted.isNotEmpty() && refused.isNotEmpty())
        for ((name, manifest) in accepted) {
            assertNull(name, runCatching { find(packed(manifest)) }.exceptionOrNull())
        }
        for ((name, manifest) in refused) assertThrows(name, RefusedException::class.java) { find(packed(manifest)) }
    }

    /** Made by `ldh sign`. */
    private val signed = examples.getValue("signature").jsonObject
    private val real = signed.getValue("file").toString()
    private val sha = signed.getValue("sha256").jsonPrimitive.content

    @Test fun `knows the signatures of ldh`() {
        val fingerprint = signed.getValue("fingerprint").jsonPrimitive.content
        assertEquals(fingerprint, ProgramSignature.signer(real, repo, "v1.0.0", sha))
        assertEquals(fingerprint, ProgramSignature.signer(real, Repo("me", "app"), "v1.0.0", sha.uppercase()))
    }

    @Test fun `a signature is only good for one file of one release`() {
        for ((one, tag, file) in listOf(Triple(repo, "v1.0.1", sha), Triple(Repo("me", "other"), "v1.0.0", sha), Triple(repo, "v1.0.0", "0".repeat(64)))) {
            assertThrows(RefusedException::class.java) { ProgramSignature.signer(real, one, tag, file) }
        }
        for (text in listOf("", "{}", """{"key":"AA==","signature":"AA=="}""", real.replace("MEQC", "MEQD"), sign(newKey("secp384r1"), repo, "v1.0.0", sha))) {
            assertThrows(RefusedException::class.java) { ProgramSignature.signer(text, repo, "v1.0.0", sha) }
        }
    }

    // Which Runner

    private fun settings(vararg runners: Int) = HostSettings(sites = runners.mapIndexed { i, runner -> SiteSettings("s$i", 8090 + i, Repo("me", "app$i"), runner = runner) })

    @Test fun `gives each web app a Runner of its own`() {
        assertEquals(1, Runners.free(settings(0), emptySet(), 1..3))
        assertEquals(2, Runners.free(settings(1, 0), setOf(1), 1..3))
        assertEquals(3, Runners.free(settings(1, 0), setOf(1, 3), 1..3))
        assertNull(Runners.free(settings(1, 2, 3, 0), setOf(1, 2, 3), 1..3))
    }

    @Test fun `runs only what is live, with a Runner that is there`() {
        val live = SiteVersion("v1-a", "me/app0", "v1", "", 0, signer = "abc")
        fun wish(serving: Boolean = true, version: SiteVersion? = live, runner: Int = 1, installed: Set<Int> = setOf(1)) = wish(serving, version, settings(runner), "s0", installed)
        assertEquals(ProgramWish.Run(ProgramTarget(1, "v1-a", "v1", "me/app0")), wish())
        assertEquals(ProgramWish.Nothing, wish(serving = false))
        assertEquals(ProgramWish.Nothing, wish(version = null))
        assertEquals(ProgramWish.Nothing, wish(version = live.copy(signer = null)))
        assertEquals(ProgramWish.Runner(2), wish(runner = 2))
        assertEquals(ProgramWish.Runner(1), wish(runner = 0))
    }
}
