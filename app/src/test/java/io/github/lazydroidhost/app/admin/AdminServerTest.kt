package io.github.lazydroidhost.app.admin

import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.tls.TlsMaterial
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URI
import java.security.KeyStore
import java.util.Base64
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory

/** Real requests against the real server and page, on a free port. */
class AdminServerTest {
    private val host = FakeAdminHost(HostSettings())
    private val wrong = mutableListOf<Boolean>()
    private var hash: String? = AdminKey.hash("ldh-good")
    private var readHash: String? = AdminKey.hash("ldh-read")
    private val page = File("src/main/assets/admin")
    private val server = AdminServer(AdminApi(host), { hash }, { readHash }, onWrongKey = { wrong += it }) { File(page, it).takeIf(File::isFile)?.readBytes() }
    private var port = 0

    @Before fun start() {
        server.start(0, "127.0.0.1")
        port = runBlocking { server.port() }
    }

    @After fun stop() = server.stop()

    private fun request(path: String, method: String = "GET", body: String? = null, vararg headers: Pair<String, String>) =
        (URI("http://127.0.0.1:$port$path").toURL().openConnection() as HttpURLConnection).apply {
            requestMethod = method
            headers.forEach { (name, value) -> setRequestProperty(name, value) }
            if (body != null) {
                doOutput = true
                outputStream.use { it.write(body.toByteArray()) }
            }
        }

    private val good = "Authorization" to "Bearer ldh-good"
    private val reads = "Authorization" to "Bearer ldh-read"
    private val HttpURLConnection.body get() = (errorStream ?: inputStream).bufferedReader().readText()

    @Test fun `opens the page without a key`() {
        val home = request("/")
        assertEquals(200, home.responseCode)
        assertEquals("text/html; charset=UTF-8", home.contentType)
        assertTrue(home.getHeaderField("Content-Security-Policy").startsWith("default-src 'none'; script-src 'self'"))
        assertEquals("DENY", home.getHeaderField("X-Frame-Options"))
        val types = mapOf("html" to "text/html; charset=UTF-8", "js" to "text/javascript; charset=UTF-8", "css" to "text/css; charset=UTF-8", "svg" to "image/svg+xml", "woff2" to "font/woff2")
        page.listFiles()!!.forEach {
            val file = request("/${it.name}")
            assertEquals(it.name, 200, file.responseCode)
            assertEquals(types[it.extension], file.contentType)
        }
    }

    @Test fun `reports wrong keys, but not missing ones`() {
        assertEquals(401, request("/api/v1/status").responseCode)
        assertEquals(200, request("/api/v1/status", headers = arrayOf(good)).responseCode)
        assertTrue(wrong.isEmpty())
        assertEquals(401, request("/api/v1/status", headers = arrayOf("Authorization" to "Bearer ldh-bad")).responseCode)
        assertEquals(401, request("/api/v1/status", headers = arrayOf("Authorization" to "Bearer ldh-bad", "Cf-Ray" to "1")).responseCode)
        assertEquals(listOf(false, true), wrong)
    }

    @Test fun `the page uses only its own files, so the browser's rules don't break it`() {
        val html = File(page, "index.html").readText()
        assertNull(Regex("""(src|href)="(https?:)?//|<style|\sstyle=|\son[a-z]+=|<script(?! src)""").find(html)?.value)
        val scripts = page.listFiles { file -> file.extension == "js" }!!
        assertNull(Regex("""innerHTML|outerHTML|insertAdjacentHTML|document\.write|eval\(""").find(scripts.joinToString("\n") { it.readText() })?.value)
        // Every script is there, and nothing else is asked for.
        assertEquals(scripts.map { it.name }.toSet(), Regex("""<script src="(.+?)"""").findAll(html).map { it.groupValues[1] }.toSet())
        assertEquals(listOf("titles.woff2"), Regex("""url\((.+?)\)""").findAll(File(page, "style.css").readText()).map { it.groupValues[1] }.toList())
    }

    @Test fun `the page has the symbols and colors of the app`() {
        val design = File("../design/src/main/java/io/github/lazydroidhost/design")
        val symbols = Regex("""^    ([A-Z]+)\("(.+)"\),""", RegexOption.MULTILINE).findAll(File(design, "Symbol.kt").readText()).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
        val here = Regex("""^  ([a-z]+): '(.+)',""", RegexOption.MULTILINE).findAll(File(page, "symbols.js").readText()).associate { it.groupValues[1] to it.groupValues[2] }
        assertTrue(here.size > 30)
        here.forEach { (name, path) -> assertEquals(name, symbols[name], path) }

        val colors = Regex("0xFF([0-9A-F]{6})").findAll(File(design, "Theme.kt").readText() + File(design, "Parts.kt").readText()).map { it.groupValues[1].lowercase() }.toSet()
        val used = Regex("--[a-z0-9-]+: #([0-9a-f]{6});").findAll(File(page, "style.css").readText()).map { it.groupValues[1] }.toSet()
        assertTrue(used.size > 40)
        assertEquals(emptySet<String>(), used - colors)
    }

    @Test fun `leads nowhere else`() {
        listOf("/x.js", "/../admin/app.js", "/%2e%2e/HostApp.kt", "/a/app.js", "/api", "/api/v2/status", "/app.js/").forEach { assertEquals(it, 404, request(it).responseCode) }
    }

    @Test fun `needs the key for everything in the API`() {
        listOf(null, "Bearer ", "Bearer ldh-bad", "Basic ldh-good", "ldh-good").forEach { value ->
            val headers = listOfNotNull(value?.let { "Authorization" to it }).toTypedArray()
            listOf("GET" to "status", "GET" to "backup", "GET" to "nothing", "DELETE" to "sites/main", "POST" to "app/install").forEach { (method, path) ->
                val answer = request("/api/v1/$path", method, null, *headers)
                assertEquals("$value $path", 401, answer.responseCode)
                assertEquals("{\"error\":\"The key is missing or wrong.\"}", answer.body)
            }
        }
        assertEquals(1, host.settings.sites.size)
        assertTrue(host.done.isEmpty())
    }

    @Test fun `a new key locks the old one out at once`() {
        assertEquals(200, request("/api/v1/status", "GET", null, good).responseCode)
        hash = AdminKey.hash("ldh-new")
        assertEquals(401, request("/api/v1/status", "GET", null, good).responseCode)
        hash = null
        assertEquals(401, request("/api/v1/status", "GET", null, "Authorization" to "Bearer ").responseCode)
    }

    @Test fun `the read-only key opens the API, but changes nothing`() {
        val status = Json.decodeFromString<StatusJson>(request("/api/v1/status", headers = arrayOf(reads)).body)
        assertTrue(status.connection.readOnly)
        listOf("POST" to "sites", "PUT" to "backup", "DELETE" to "sites/main", "POST" to "stop").forEach { (method, path) ->
            val answer = request("/api/v1/$path", method, if (method == "DELETE") null else "{}", reads)
            assertEquals("$method $path", 403, answer.responseCode)
            assertEquals("{\"error\":\"The read-only key can't change anything.\"}", answer.body)
        }
        assertEquals(HostSettings(), host.settings)
        assertTrue(host.done.isEmpty())
        assertTrue("it isn't a wrong key", wrong.isEmpty())
    }

    @Test fun `each key works without the other`() {
        hash = AdminKey.hash("ldh-new")
        assertEquals(200, request("/api/v1/status", headers = arrayOf(reads)).responseCode)
        assertEquals(401, request("/api/v1/status", headers = arrayOf(good)).responseCode)
        hash = AdminKey.hash("ldh-good")
        readHash = null
        assertEquals(401, request("/api/v1/status", headers = arrayOf(reads)).responseCode)
        assertEquals(401, request("/api/v1/status", headers = arrayOf("Authorization" to "Bearer ")).responseCode)
        assertEquals(200, request("/api/v1/status", headers = arrayOf(good)).responseCode)
    }

    @Test fun `answers other websites' scripts with nothing they may read`() {
        val asked = request("/api/v1/status", "GET", null, good, "Origin" to "http://127.0.0.1:8090")
        assertNull(asked.getHeaderField("Access-Control-Allow-Origin"))
        assertEquals("no-store", asked.getHeaderField("Cache-Control"))
    }

    @Test fun `takes changes, but not endless ones`() {
        val added = request("/api/v1/sites", "POST", """{"repo":"me/x"}""", good)
        assertEquals(201, added.responseCode)
        assertEquals("me/x", Json.decodeFromString<SiteJson>(added.body).repo)
        assertEquals(204, request("/api/v1/sites/new", "DELETE", null, good).responseCode)
        assertEquals(413, request("/api/v1/backup", "PUT", "x".repeat(1024 * 1024 + 1), good).responseCode)
    }

    @Test fun `sees how a request got here`() {
        fun connection(vararg headers: Pair<String, String>) =
            Json.decodeFromString<StatusJson>(request("/api/v1/status", "GET", null, good, *headers).body).connection
        assertEquals(ConnectionJson(cloudflare = false, access = false), connection())
        assertEquals(ConnectionJson(cloudflare = true, access = false), connection("Cf-Ray" to "1"))
        assertEquals(ConnectionJson(cloudflare = true, access = true), connection("Cf-Ray" to "1", "Cf-Access-Jwt-Assertion" to "x"))
    }

    @Test fun `takes a tunnel token over HTTPS, but not without`() {
        val material = TlsMaterial.selfSigned(listOf("127.0.0.1"))
        val trusting = SSLContext.getInstance("TLS").apply {
            val store = KeyStore.getInstance("PKCS12").apply { load(null, null); setCertificateEntry("phone", material.leaf) }
            init(null, TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store) }.trustManagers, null)
        }
        val token = Base64.getEncoder().encodeToString("""{"a":"1","t":"2","s":"3"}""".toByteArray())
        val body = """{"tunnelToken":"$token"}"""
        // HttpURLConnection can't send a PATCH.
        fun Socket.patch(vararg headers: String) = use {
            it.soTimeout = 10_000
            val head = listOf("PATCH /api/v1/settings HTTP/1.1", "Host: phone", "Authorization: Bearer ldh-good", "Content-Length: ${body.length}", "Connection: close", *headers)
            it.getOutputStream().write((head.joinToString("\r\n") + "\r\n\r\n" + body).toByteArray())
            it.getInputStream().readBytes().decodeToString()
        }
        val both = AdminServer(AdminApi(host), { hash }, { readHash }) { null }
        try {
            both.start(0, "127.0.0.1", inner = true)
            both.startHttps(0, material)
            val plainPort = runBlocking { both.port() }
            // Nor if somebody only says that it was encrypted.
            listOf(emptyArray(), arrayOf("X-Forwarded-Proto: https")).forEach { made ->
                val refused = Socket("127.0.0.1", plainPort).patch(*made)
                assertTrue(refused, refused.startsWith("HTTP/1.1 403") && "needs HTTPS" in refused)
            }
            val tunnel = Socket("127.0.0.1", plainPort).patch("Cf-Ray: 1", "X-Forwarded-Proto: https")
            assertTrue(tunnel, tunnel.startsWith("HTTP/1.1 409"))
            assertNull(host.settings.tunnelToken)
            val taken = trusting.socketFactory.createSocket("127.0.0.1", both.httpsPort).patch()
            assertTrue(taken, taken.startsWith("HTTP/1.1 200"))
            assertEquals(token, host.settings.tunnelToken)
        } finally {
            both.stop()
        }
    }

    @Test fun `passes on what follows the question mark`() {
        val answer = request("/api/v1/stats?range=7d", "GET", null, good)
        assertEquals(200, answer.responseCode)
        assertTrue(answer.body.contains("\"range\":\"7d\""))
        assertEquals(400, request("/api/v1/stats?range=x", "GET", null, good).responseCode)
    }
}
