package io.github.lazydroidhost.app.admin

import io.github.lazydroidhost.app.AdminSettings
import io.github.lazydroidhost.app.Backup
import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.Problem
import io.github.lazydroidhost.app.ProblemSource
import io.github.lazydroidhost.app.SiteSettings
import io.github.lazydroidhost.app.UpdateMode
import io.github.lazydroidhost.app.deploy.Activity
import io.github.lazydroidhost.app.deploy.DeployRecord
import io.github.lazydroidhost.app.deploy.DeployStatus
import io.github.lazydroidhost.app.deploy.Repo
import io.github.lazydroidhost.app.git.GitLogin
import io.github.lazydroidhost.app.git.GitServer
import io.github.lazydroidhost.app.logs.LogEntry
import io.github.lazydroidhost.app.logs.LogPage
import io.github.lazydroidhost.app.logs.LoggedRequest
import io.github.lazydroidhost.app.program.ProgramSetting
import io.github.lazydroidhost.app.program.ProgramState
import io.github.lazydroidhost.app.program.Runners
import io.github.lazydroidhost.app.service.Https
import io.github.lazydroidhost.app.service.ServerState
import io.github.lazydroidhost.app.site.Asked
import io.github.lazydroidhost.app.site.SiteVersion
import io.github.lazydroidhost.app.stats.StatsJson
import io.github.lazydroidhost.app.tls.Certificate
import io.github.lazydroidhost.app.tls.CertificateKind
import io.github.lazydroidhost.app.tls.TlsMaterial
import io.github.lazydroidhost.app.tunnel.Route
import io.github.lazydroidhost.app.tunnel.TunnelState
import io.github.lazydroidhost.app.update.AppUpdateRecord
import io.github.lazydroidhost.app.update.AppUpdateStatus
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Base64

class AdminApiTest {
    private val blog = SiteSettings("main", 8090, Repo("me", "blog"))
    private val shop = SiteSettings("a1", 8091, Repo("me", "shop"), UpdateMode.ASK, localNetwork = true, temporary = true)
    private val before = HostSettings(
        listOf(blog, shop), ownDomain = true, tunnelToken = "secret", admin = AdminSettings(enabled = true, keyHash = "secret hash", readKeyHash = "secret too"),
    )
    private val host = FakeAdminHost(before)
    private val api = AdminApi(host, now = { 5000 })

    private fun call(method: String, path: String, body: String = "", cloudflare: Boolean = false, readOnly: Boolean = false, https: Boolean = false) =
        api.handle(AdminRequest(method, path.split('/'), body, ConnectionJson(cloudflare, access = false, readOnly), https = https))

    private inline fun <reified T> AdminResponse.read(expected: Int = 200): T {
        assertEquals(json, expected, status)
        return Json.decodeFromString<T>(json)
    }

    private fun AdminResponse.error(expected: Int) = read<ErrorJson>(expected).error

    @Test fun `shows everything, but no secrets`() {
        val v1 = SiteVersion("v1-ab", "me/blog", "v1", "ab", 1000)
        host.deploys["main"] = DeployStatus(Activity.Downloading("v2", 40), DeployRecord("me/blog", 2000, "v1", available = "v2"), listOf(v1), v1)
        host.servers["a1"] = ServerState.Failed("Port 8091 can't be opened.")
        host.domain = TunnelState.Connected(routes = listOf(Route("blog.example.com", "", "http://localhost:8090"), Route("x.example.com", "", "http://nas:80")))
        host.problems = listOf(Problem(ProblemSource.UPDATES, "offline", 1000, 2000, "main"))
        host.temporary["main"] = TunnelState.Connected("https://a.trycloudflare.com")
        host.sizes["main"] = mapOf("v1-ab" to 700)
        host.visits["main"] = 3
        val answer = call("GET", "status")
        assertFalse(answer.json.contains("secret"))
        val status = answer.read<StatusJson>()
        assertEquals(5000, status.time)
        assertEquals("connected", status.domain.state)
        assertEquals(listOf("main", null), status.domain.routes.map { it.site })
        assertEquals(SettingsJson(startWithPhone = true, appUpdates = "ask", ownDomain = true, hasTunnelToken = true, statistics = true, appLogDays = 30, siteLogDays = 7), status.settings)
        val (first, second) = status.sites
        assertEquals("v1", first.live)
        assertEquals("v2", first.available)
        assertEquals(RecentJson(requests = 3, visitors = 3, views = 3, bytes = 3000) to 700L, first.last24h to first.diskBytes)
        assertEquals(0L to 0L, second.last24h.requests to second.diskBytes)
        assertEquals("downloading" to 40, first.activity to first.percent)
        assertEquals(listOf(VersionJson("v1-ab", "v1", "me/blog", 1000, true, 700)), first.versions)
        assertEquals(listOf("https://blog.example.com", "https://a.trycloudflare.com"), first.addresses.map { it.url })
        assertEquals(listOf("Port 8091 can't be opened."), second.problems)
        assertTrue(second.addresses.isEmpty())
        assertEquals(ProblemJson("updates", "main", "offline", 1000, 2000), status.problems.single())
    }

    @Test fun `shows local addresses only where they work`() {
        assertEquals(emptyList<AddressJson>(), call("GET", "sites/main").read<SiteJson>().addresses)
        assertEquals(listOf(AddressJson("local", "http://192.0.2.5:8091")), call("GET", "sites/a1").read<SiteJson>().addresses)
    }

    @Test fun `ignores what was known about another repository`() {
        host.deploys["main"] = DeployStatus(record = DeployRecord("me/old", 2000, available = "v9", problem = "old trouble"))
        val site = call("GET", "sites/main").read<SiteJson>()
        assertEquals(null, site.available)
        assertEquals(emptyList<String>(), site.problems)
    }

    @Test fun `changes a website`() {
        val site = call("PATCH", "sites/main", """{"port":9000,"updates":"off","singlePageApp":true,"localNetwork":true,"temporaryAddress":true}""").read<SiteJson>()
        assertEquals(9000, site.port)
        assertEquals(blog.copy(port = 9000, updates = UpdateMode.OFF, singlePageApp = true, localNetwork = true, temporary = true), host.settings.site("main"))
        assertTrue(host.done.isEmpty())
        call("PATCH", "sites/main", """{"repo":"https://github.com/me/new"}""").read<SiteJson>()
        assertEquals(listOf("install me/new"), host.done)
        assertEquals(shop, host.settings.site("a1"))
    }

    @Test fun `takes a website from a git server`() {
        assertTrue("no git server git.example.com" in call("PATCH", "sites/main", """{"repo":"git@git.example.com:me/blog.git"}""").error(400))
        val home = GitServer("s1", "Home", "ssh", "git.example.com", 0, "git", GitLogin.SSH_KEY, "ssh-ed25519 AAAA")
        val hub = GitServer("s2", "Hub", "https", "github.com", 0, "me", GitLogin.PASSWORD)
        host.settings = before.copy(gitServers = listOf(home, hub))
        host.gitLogins = setOf("s1")
        fun change(json: String) = call("PATCH", "sites/main", json).read<SiteJson>().run { listOf(repo, gitServer, branch) }
        assertEquals(listOf("git.example.com/me/blog", "s1", "ldh"), change("""{"repo":"git@git.example.com:me/blog.git"}"""))
        assertEquals(listOf("git.example.com/me/blog", "s1", "pages"), change("""{"branch":"pages"}"""))
        // What a client has read, it can send back.
        assertEquals(listOf("git.example.com/me/blog", "s1", "pages"), change("""{"repo":"git.example.com/me/blog"}"""))
        assertEquals(listOf("github.com/me/blog", "s2", "ldh"), change("""{"repo":"me/blog","gitServer":"hub"}"""))
        assertEquals(listOf("github.com/me/blog", "s2", "ldh"), change("""{"repo":"github.com/me/blog"}"""))
        val servers = call("GET", "status").read<StatusJson>().gitServers
        assertEquals(listOf(GitServerJson("s1", "Home", "ssh://git@git.example.com", "git.example.com", "ssh-key", "ssh-ed25519 AAAA", ready = true, sites = emptyList())), servers.take(1))
        assertEquals(false to listOf("main"), servers[1].ready to servers[1].sites)
        assertEquals(listOf("me/blog", null, null), change("""{"gitServer":null}"""))
        assertEquals(listOf("me/other", null, null), change("""{"repo":"me/other"}"""))
        assertTrue("There is Home and Hub." in call("PATCH", "sites/main", """{"gitServer":"x"}""").error(400))
        assertTrue("only for a git server" in call("PATCH", "sites/main", """{"branch":"x"}""").error(400))
        assertTrue("isn't on git.example.com" in call("PATCH", "sites/main", """{"repo":"https://gitlab.com/a/b","gitServer":"s1"}""").error(400))
        assertTrue("name of a branch" in call("PATCH", "sites/main", """{"repo":"me/x","gitServer":"s1","branch":"--x"}""").error(400))
        assertEquals("git.example.com/me/shop", call("POST", "sites", """{"repo":"me/shop","gitServer":"Home"}""").read<SiteJson>(201).repo)
    }

    @Test fun `shows and deletes the logs`() {
        val request = LoggedRequest("GET", "/a", 404, 1200, 3.2, "PH", bot = true)
        host.logged += listOf(LogEntry(2000, "request", error = true, request = request, n = 2), LogEntry(1000, "website", "v1 is live now.", n = 1))
        fun ask(query: Map<String, String>, path: String = "sites/main/log") = api.handle(AdminRequest("GET", path.split('/'), query = query))
        val page = ask(mapOf("limit" to "1", "errors" to "true", "bots" to "false", "before" to "9", "after" to "3")).read<LogPage>()
        assertEquals(LogPage(host.logged.take(1), more = true), page)
        assertEquals(listOf(true, false, 9L, 3L, 1), host.asked!!.run { listOf(errors, bots, before, after, limit) })
        assertEquals(2, ask(emptyMap(), "log").read<LogPage>().entries.size)
        assertEquals(listOf(false, true, null, 0L, 100), host.asked!!.run { listOf(errors, bots, before, after, limit) })
        assertEquals("\"errors\" has to be true or false.", ask(mapOf("errors" to "yes")).error(400))
        assertEquals("\"limit\" has to be a number from 1 to 1000.", ask(mapOf("limit" to "1001")).error(400))
        assertEquals("\"before\" has to be a number from 1.", ask(mapOf("before" to "0")).error(400))
        assertEquals(404, call("GET", "sites/none/log").status)
        host.done.clear()
        assertEquals(204, call("DELETE", "log").status)
        assertEquals(204, call("DELETE", "sites/a1/log").status)
        assertEquals(listOf("clear log null", "clear log a1"), host.done)
    }

    @Test fun `changes how long logs are kept`() {
        call("PATCH", "settings", """{"appLogDays":90,"siteLogDays":0}""").read<SettingsJson>().let { assertEquals(90 to 0, it.appLogDays to it.siteLogDays) }
        assertEquals("\"appLogDays\" has to be a number from 1 to 365.", call("PATCH", "settings", """{"appLogDays":0}""").error(400))
        assertEquals("\"siteLogDays\" has to be a number from 0 to 365.", call("PATCH", "settings", """{"siteLogDays":"7"}""").error(400))
        assertEquals(90 to 0, host.settings.appLogDays to host.settings.siteLogDays)
    }

    @Test fun `changes the order of the websites`() {
        assertEquals(listOf(1, 2), call("GET", "sites").read<List<SiteJson>>().map { it.position })
        val site = call("PATCH", "sites/a1", """{"position":1,"port":9000}""").read<SiteJson>()
        assertEquals(1 to 9000, site.position to site.port)
        assertEquals(listOf(shop.copy(port = 9000), blog), host.settings.sites)
        assertEquals(listOf("a1", "main"), call("GET", "status").read<StatusJson>().sites.map { it.id })
        // A new one can go anywhere, also behind the last.
        assertEquals(3, call("POST", "sites", """{"repo":"me/new","position":3}""").read<SiteJson>(201).position)
        call("PATCH", "sites/new", """{"position":2}""").read<SiteJson>()
        assertEquals(listOf("a1", "new", "main"), host.settings.sites.map { it.id })
        val order = host.settings
        listOf("0", "4", "-1", "1.5", "\"1\"", "null").forEach { wrong ->
            assertEquals("\"position\" has to be a number from 1 to 3.", call("PATCH", "sites/a1", """{"port":9001,"position":$wrong}""").error(400))
        }
        assertEquals(order, host.settings)
    }

    @Test fun `a request with a mistake changes nothing`() {
        listOf(
            """{"singlePageApp":true,"port":8091}""" to "shop uses this port.",
            """{"singlePageApp":true,"port":8089}""" to "The admin page uses this port.",
            """{"singlePageApp":true,"port":80}""" to "A port is a number from 1024 to 65535.",
            """{"singlePageApp":true,"port":"9000"}""" to "A port is a number from 1024 to 65535.",
            """{"singlePageApp":"yes"}""" to "\"singlePageApp\" has to be true or false.",
            """{"singlePageApp":true,"updates":"sometimes"}""" to "\"updates\" has to be automatic or ask or off.",
            """{"singlePageApp":true,"repo":"nothing"}""" to "\"repo\" has to look like owner/repo.",
            """{"singlePageApp":true,"repo":null}""" to "\"repo\" has to be text.",
            """{"singlePageApp":true,"id":"x"}""" to "\"id\" isn't a setting of a website.",
            "[]" to "The request needs a JSON object.",
            "{" to "The request needs a JSON object.",
            "" to "The request needs a JSON object.",
        ).forEach { (body, error) ->
            assertEquals(error, call("PATCH", "sites/main", body).error(400))
            assertEquals(error, call("POST", "sites", body.replaceFirst("{", if ("repo" in body) "{" else "{\"repo\":\"me/x\",")).error(400))
        }
        assertEquals(before, host.settings)
        assertTrue(host.done.isEmpty())
    }

    @Test fun `adds and removes a website`() {
        val site = call("POST", "sites", """{"repo":"me/new","updates":"ask"}""").read<SiteJson>(201)
        assertEquals("me/new" to 8092, site.repo to site.port)
        assertEquals("ask", site.updates)
        assertEquals(listOf("install me/new"), host.done)
        assertEquals("\"repo\" is missing.", call("POST", "sites", "{}").error(400))
        assertEquals(204, call("DELETE", "sites/new").status)
        assertEquals(before, host.settings)
        assertEquals("There is no website with the ID new.", call("DELETE", "sites/new").error(404))
    }

    @Test fun `checks, installs and rolls back`() {
        val v1 = SiteVersion("v1-ab", "me/blog", "v1", "ab", 1000)
        host.deploys["main"] = DeployStatus(versions = listOf(v1))
        assertEquals(202, call("POST", "sites/main/check").status)
        assertEquals(202, call("POST", "sites/main/install").status)
        assertEquals(202, call("POST", "sites/main/versions/v1-ab/activate").status)
        assertEquals(listOf("check main me/blog false", "check main me/blog true", "activate main v1-ab"), host.done)
        assertEquals(404, call("POST", "sites/main/versions/v0/activate").status)
        host.settings = HostSettings(listOf(SiteSettings("main", 8090)))
        assertEquals("This website has no repository yet.", call("POST", "sites/main/check").error(409))
    }

    @Test fun `says what can't be used in a version, but not as a problem of the website`() {
        val old = SiteVersion("v1-ab", "me/blog", "v1", "ab", 1000, warning = "Line 3")
        val new = SiteVersion("v2-cd", "me/blog", "v2", "cd", 2000)
        host.deploys["main"] = DeployStatus(versions = listOf(new, old), live = old)
        val site = call("GET", "sites/main").read<SiteJson>()
        assertEquals(listOf(null, "Line 3"), site.versions.map { it.warning })
        // Otherwise "ldh install" would say that it failed.
        assertEquals(emptyList<String>(), site.problems)
    }

    @Test fun `changes settings`() {
        val token = Base64.getEncoder().encodeToString("""{"a":"1","t":"2","s":"3"}""".toByteArray())
        val after = call("PATCH", "settings", """{"startWithPhone":false,"appUpdates":"off","ownDomain":false,"tunnelToken":"run --token $token"}""", https = true).read<SettingsJson>()
        assertEquals(SettingsJson(startWithPhone = false, appUpdates = "off", ownDomain = false, hasTunnelToken = true, statistics = true, appLogDays = 30, siteLogDays = 7), after)
        assertEquals(token, host.settings.tunnelToken)
        host.domain = TunnelState.Connected(routes = listOf(Route("blog.example.com", "", "http://localhost:8090")))
        assertTrue("still connected for a moment", call("GET", "sites/main").read<SiteJson>().addresses.isEmpty())
        assertFalse(call("PATCH", "settings", """{"tunnelToken":null}""", https = true).read<SettingsJson>().hasTunnelToken)
        assertEquals("This isn't a complete tunnel token.", call("PATCH", "settings", """{"tunnelToken":"eyJ"}""", https = true).error(400))
    }

    @Test fun `changes the tunnel token only over HTTPS`() {
        val token = Base64.getEncoder().encodeToString("""{"a":"1","t":"2","s":"3"}""".toByteArray())
        listOf("\"$token\"", "null").forEach { value ->
            listOf("""{"tunnelToken":$value}""", """{"startWithPhone":false,"tunnelToken":$value}""").forEach { body ->
                assertEquals("Changing the tunnel token needs HTTPS on the local network, or the phone itself.", call("PATCH", "settings", body).error(403))
                assertEquals("secret", host.settings.tunnelToken)
                // What comes through the tunnel has no HTTPS on the phone, but it gets the answer that helps.
                assertTrue("cut the connection" in call("PATCH", "settings", body, cloudflare = true).error(409))
            }
        }
        assertEquals(before, host.settings)
        assertEquals("the rest needs none", 200, call("PATCH", "settings", """{"startWithPhone":false}""").status)
        assertEquals(200, call("PATCH", "settings", """{"tunnelToken":"$token"}""", https = true).status)
        assertEquals(token, host.settings.tunnelToken)
    }

    @Test fun `nobody can change the admin page from here`() {
        listOf("admin", "adminPort", "keyHash", "readKeyHash").forEach { assertEquals(400, call("PATCH", "settings", """{"$it":true}""").status) }
        assertEquals(before.admin, host.settings.admin)
    }

    @Test fun `the read-only key sees the same, and changes nothing`() {
        // Every address in docs/API.md, so a new one is checked without anybody thinking of it.
        val requests = Regex("`(GET|POST|PATCH|PUT|DELETE) ([a-z<][^`?]*)").findAll(File("../docs/API.md").readText())
            .map { it.groupValues[1] to it.groupValues[2].trim().replace("<id>", "main").replace("<version id>", "v1") }.toSet()
        val (reading, changing) = requests.partition { it.first == "GET" }
        assertTrue("$requests", reading.size >= 10 && changing.size >= 18)
        changing.forEach { (method, path) ->
            assertEquals("$method $path", "The read-only key can't change anything.", call(method, path, "{}", readOnly = true).error(403))
        }
        assertEquals(before, host.settings)
        assertTrue(host.done.isEmpty())
        reading.filter { it.second != "sites/main/output" }.forEach { (method, path) ->
            val answer = call(method, path, readOnly = true)
            assertEquals(path, 200, answer.status)
            assertEquals(path, call(method, path).json.replace("\"readOnly\":false", "\"readOnly\":true"), answer.json)
            assertFalse(path, "secret" in answer.json)
        }
        assertEquals("only reading", emptyList<String>(), host.done.filterNot { it.startsWith("log ") })
        assertEquals("The read-only key can't see what a program printed.", call("GET", "sites/main/output", readOnly = true).error(403))
        assertEquals(403, call("PURGE", "status", readOnly = true).status)
    }

    @Test fun `puts the websites to sleep and wakes them up, and leaves the admin page alone`() {
        assertTrue(call("GET", "status").read<StatusJson>().awake)
        // Also through the tunnel, because the way back stays open.
        repeat(2) { assertFalse(call("POST", "stop", cloudflare = true).read<StatusJson>().awake) }
        assertFalse(call("GET", "status").read<StatusJson>().awake)
        repeat(2) { assertTrue(call("POST", "start").read<StatusJson>().awake) }
        assertEquals(listOf("stop", "stop", "start", "start"), host.done)
        assertEquals(before, host.settings)
        assertEquals("Use POST here.", call("GET", "stop").error(405))
        assertEquals(404, call("POST", "start/x").status)
    }

    @Test fun `nobody cuts off the tunnel they came through`() {
        val without = Backup.write(before.copy(ownDomain = false))
        listOf(
            { call("PATCH", "settings", """{"ownDomain":false}""", cloudflare = true) },
            { call("PATCH", "settings", """{"startWithPhone":false,"tunnelToken":null}""", cloudflare = true) },
            { call("PUT", "backup", without, cloudflare = true) },
        ).forEach { assertEquals(409, it().status) }
        assertEquals(before, host.settings)
        assertTrue(host.done.isEmpty())
        assertEquals(200, call("PATCH", "settings", """{"ownDomain":true,"startWithPhone":false}""", cloudflare = true).status)
        assertEquals(200, call("PUT", "backup", without).status)
    }

    @Test fun `saves and restores a backup`() {
        val answer = call("GET", "backup")
        assertFalse(answer.json.contains("secret"))
        assertEquals(before.sites, Backup.read(answer.json).sites)
        assertEquals(200, call("PUT", "backup", answer.json).status)
        assertEquals(listOf("restore 2"), host.done)
        assertEquals(400, call("PUT", "backup", "{}").status)
        val onAdminPort = Backup.write(HostSettings(listOf(blog.copy(port = 8089))))
        assertTrue(call("PUT", "backup", onAdminPort).error(400).contains("port 8089"))
        assertEquals(1, host.done.size)
    }

    @Test fun `updates the app if nobody has to be at the phone`() {
        assertEquals(202, call("POST", "app/check").status)
        assertEquals("There is no newer version. Check first.", call("POST", "app/install").error(409))
        host.appUpdate = AppUpdateStatus(record = AppUpdateRecord(available = "v2.0.0"))
        assertTrue(call("POST", "app/install").error(409).startsWith("Somebody has to tap Update"))
        host.updatesAlone = true
        val app = call("POST", "app/install").read<AppJson>(202)
        assertEquals("v2.0.0", app.update.available)
        assertEquals(listOf("check app", "install app"), host.done)
    }

    @Test fun `knows its addresses and methods`() {
        listOf("", "x", "status/x", "sites/main/x", "sites/main/versions/v1", "sites/main/versions/v1/x", "app", "app/x", "sites/main/a/b/c/d")
            .forEach { assertEquals(it, 404, call("POST", it).status) }
        assertEquals("Use GET or PATCH here.", call("DELETE", "settings").error(405))
        assertEquals(405, call("PUT", "sites/main").status)
    }

    private fun stats(method: String, path: String, vararg query: Pair<String, String>) =
        api.handle(AdminRequest(method, path.split('/'), query = query.toMap()))

    @Test fun `shows and clears statistics`() {
        host.visits["a1"] = 2
        host.visits[null] = 5
        assertEquals(5, stats("GET", "stats").read<StatsJson>().run { assertEquals("24h", range); total.requests })
        assertEquals(2, stats("GET", "sites/a1/stats", "range" to "12m").read<StatsJson>().run { assertEquals("a1" to "12m", site to range); total.visitors })
        assertEquals("\"range\" has to be 24h or 7d or 30d or 12m.", stats("GET", "stats", "range" to "1y").error(400))
        assertEquals("There is no website with the ID x.", stats("GET", "sites/x/stats").error(404))
        assertEquals("There is no website with the ID x.", stats("DELETE", "sites/x/stats").error(404))
        assertEquals("Use GET or DELETE here.", stats("POST", "sites/a1/stats").error(405))
        assertTrue(host.done.isEmpty())
        assertEquals(204, stats("DELETE", "sites/a1/stats").status)
        assertEquals(204, stats("DELETE", "stats").status)
        assertEquals(listOf("clear a1", "clear null"), host.done)
    }

    @Test fun `switches statistics off`() {
        assertFalse(call("PATCH", "settings", """{"statistics":false}""").read<SettingsJson>().statistics)
        assertFalse(host.settings.statistics)
    }

    // Web apps with a program

    private fun program(runner: Int, state: ProgramState): SiteJson {
        val v1 = SiteVersion("v1-ab", "me/blog", "v1", "ab", 1000, signer = "abcd")
        host.deploys["main"] = DeployStatus(record = DeployRecord("me/blog"), versions = listOf(v1), live = v1)
        host.programs["main"] = state
        host.settings = host.settings.withSite("main") { it.copy(runner = runner) }
        return call("GET", "sites/main").read()
    }

    @Test fun `says how a program is doing`() {
        assertEquals(null, call("GET", "sites/main").read<SiteJson>().program)
        assertEquals(ProgramJson("running", 1, null, false, "abcd", trial = false), program(1, ProgramState.Running(40000, 0)).program)
        val missing = program(0, ProgramState.NeedsRunner(2))
        assertEquals(ProgramJson("needs-runner", 2, null, true, "abcd", trial = false), missing.program)
        assertTrue("Runner 2" in missing.problems.single())
        assertTrue("Choose one" in program(0, ProgramState.NeedsRunner(null)).problems.single())
        val ended = program(1, ProgramState.Resting("It crashed."))
        assertEquals("resting" to listOf("It crashed. It starts again by itself."), ended.program!!.state to ended.problems)
        host.runners = mapOf(2 to 1, 1 to 1)
        assertEquals(listOf(RunnerJson(1, 1, listOf("main")), RunnerJson(2, 1, emptyList())), call("GET", "status").read<StatusJson>().runners)
        assertEquals(1L, program(1, ProgramState.Running(40000, 0)).program!!.runnerVersion)
    }

    @Test fun `a web app keeps the Runner that has its data`() {
        assertEquals(1, call("PATCH", "sites/main", """{"runner":1}""").status.let { host.settings.site("main")!!.runner })
        call("PATCH", "sites/main", """{"runner":1}""").read<SiteJson>()
        assertTrue("Runner 1" in call("PATCH", "sites/main", """{"runner":2}""").error(409))
        for (wrong in listOf("0", "6", "\"1\"")) call("PATCH", "sites/a1", """{"runner":$wrong}""").error(400)
    }

    @Test fun `shows what a program has printed`() {
        call("GET", "sites/main/output").read<LogPage>()
        assertEquals(204, call("DELETE", "sites/main/output").status)
        assertEquals(listOf("output main", "clear output main"), host.done)
        call("GET", "sites/none/output").error(404)
        call("GET", "output").error(404)
    }

    @Test fun `fills in what a web app wants to know, and never gives a secret away`() {
        call("PATCH", "sites/main/app-settings", """{"A":"1"}""").error(409)
        val settings = listOf(ProgramSetting("MAIL", "Your address", required = true), ProgramSetting("KEY", secret = true), ProgramSetting("COUNT", type = "number"))
        host.asks["main"] = Asked(SiteVersion("v1-ab", "me/blog", "v1", "ab", 1000, "abcd"), waiting = true, settings, mapOf("KEY" to "hidden", "MAIL" to "me@example.com"), setOf("KEY", "MAIL"))
        val answer = call("GET", "sites/main")
        assertFalse("hidden" in answer.json)
        val asked = answer.read<SiteJson>().appSettings!!
        assertEquals(listOf("v1", true), listOf(asked.version, asked.waiting))
        assertEquals(listOf("me@example.com", null, null), asked.settings.map { it.value })
        assertEquals(listOf(true, true, false), asked.settings.map { it.filled })
        call("PATCH", "sites/main/app-settings", """{"MAIL":"you@example.com","COUNT":3,"KEY":null}""").read<SiteJson>()
        assertEquals(listOf("fill in main MAIL=you@example.com", "fill in main COUNT=3", "fill in main KEY="), host.done)
        assertTrue("OTHER" in call("PATCH", "sites/main/app-settings", """{"OTHER":"1"}""").error(400))
        call("PATCH", "sites/main/app-settings", """{"MAIL":["a"]}""").error(400)
        call("PATCH", "sites/none/app-settings", """{"MAIL":"a"}""").error(404)
        assertTrue("MAIL" in program(1, ProgramState.NeedsSettings(listOf("MAIL"))).problems.single())
    }

    private val shared = Certificate("c1", "*.home.example.com", CertificateKind.PEM, TlsMaterial.selfSigned(listOf("*.home.example.com")))

    @Test fun `switches HTTPS on with a certificate from the phone`() {
        assertTrue(call("PATCH", "sites/a1", """{"https":true}""").error(409).contains("needs a certificate"))
        assertFalse(host.settings.site("a1")!!.https)
        host.certificates = listOf(shared)
        assertEquals("There is no certificate \"other\" on the phone. There is *.home.example.com.", call("PATCH", "sites/a1", """{"certificate":"other"}""").error(400))
        val site = call("PATCH", "sites/a1", """{"https":true,"certificate":"*.home.example.com"}""").read<SiteJson>()
        assertEquals(listOf(true, 8491, "c1"), listOf(site.https, site.httpsPort, site.certificate))
        assertEquals(listOf(AddressJson("local", "https://192.0.2.5:8491")), site.addresses)
        assertEquals(9443, call("PATCH", "sites/a1", """{"httpsPort":9443}""").read<SiteJson>().httpsPort)
        assertEquals("blog uses this port.", call("PATCH", "sites/a1", """{"httpsPort":8090}""").error(400))
        val answer = call("GET", "status")
        val certificate = answer.read<StatusJson>().certificates.single()
        assertEquals(listOf("*.home.example.com") to listOf("a1"), certificate.names to certificate.sites)
        assertEquals(shared.material!!.sha256Fingerprint, certificate.fingerprint)
        assertFalse(answer.json.contains("PRIVATE KEY"))
    }

    @Test fun `says why HTTPS doesn't work, and shows no address then`() {
        host.settings = before.withSite("a1") { it.copy(https = true, httpsPort = 8491, certificate = "gone") }
        host.servers["a1"] = ServerState.Running(8091, true, https = Https(8491, "HTTPS has no certificate."))
        val site = call("GET", "sites/a1").read<SiteJson>()
        assertEquals(listOf("HTTPS has no certificate."), site.problems.take(1))
        assertTrue(site.addresses.isEmpty())
        // Everything else can still be changed.
        assertEquals("off", call("PATCH", "sites/a1", """{"updates":"off"}""").read<SiteJson>().updates)
    }

    @Test fun `allows unsigned releases, but not for the next repository`() {
        assertTrue(call("PATCH", "sites/main", """{"allowUnsigned":true}""").read<SiteJson>().allowUnsigned)
        call("PATCH", "sites/main", """{"repo":"me/new"}""")
        call("PATCH", "sites/main", """{"repo":"me/app","allowUnsigned":true}""")
        assertEquals(listOf("install me/new", "install me/app unsigned true"), host.done)
        assertEquals("\"allowUnsigned\" has to be true or false.", call("PATCH", "sites/main", """{"allowUnsigned":"yes"}""").error(400))
    }

    @Test fun `updates the Runners if nobody has to be at the phone`() {
        host.runners = mapOf(1 to Runners.NEWEST)
        assertEquals("All Runners are up to date.", call("POST", "runners/update").error(409))
        host.runners = mapOf(3 to 1, 1 to Runners.NEWEST, 2 to 1)
        assertTrue(call("POST", "runners/update").error(409).startsWith("Somebody has to tap Update"))
        assertEquals(RunnerUpdatesJson(Runners.NEWEST, listOf(2, 3), alone = false, updating = null, problem = null), call("GET", "status").read<StatusJson>().runnerUpdates)
        assertTrue(host.done.isEmpty())
        host.updatesAlone = true
        host.updatingRunner = 2
        assertEquals(2, call("POST", "runners/update").read<RunnerUpdatesJson>(202).updating)
        assertEquals(listOf("update runners"), host.done)
        call("POST", "runners/update", readOnly = true).error(403)
        assertEquals(405, call("GET", "runners/update").status)
        call("POST", "runners").error(404)
    }

    @Test fun `gives a website a name, and takes it back`() {
        assertEquals("blog" to null, call("GET", "sites/main").read<SiteJson>().run { name to displayName })
        assertEquals("My blog" to "My blog", call("PATCH", "sites/main", """{"displayName":" My blog "}""").read<SiteJson>().run { name to displayName })
        for (wrong in listOf("\"${"x".repeat(61)}\"", "\"a\\nb\"", "\"a\\u202eb\"", "5")) call("PATCH", "sites/main", """{"displayName":$wrong}""").error(400)
        assertEquals("My blog", host.settings.site("main")!!.name)
        assertEquals("blog", call("PATCH", "sites/main", """{"displayName":null}""").read<SiteJson>().name)
        assertEquals("Shop 2", call("POST", "sites", """{"repo":"me/shop","displayName":"Shop 2"}""").read<SiteJson>(201).name)
    }

    @Test fun `hands on what becomes of the data, and says if a repository was renamed`() {
        call("PATCH", "sites/main", """{"repo":"me/new","keepData":true}""")
        call("PATCH", "sites/main", """{"repo":"me/other","keepData":false}""")
        assertEquals(listOf("install me/new keep true", "install me/other keep false"), host.done)
        assertTrue("only goes together" in call("PATCH", "sites/main", """{"keepData":true}""").error(400))
        assertEquals(null, call("GET", "sites/main").read<SiteJson>().movedTo)
        host.deploys["main"] = DeployStatus(record = DeployRecord(repo = "me/other", movedTo = "me/newest"))
        assertEquals("me/newest", call("GET", "sites/main").read<SiteJson>().movedTo)
    }
}
