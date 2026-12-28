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
import io.github.lazydroidhost.app.logs.LogEntry
import io.github.lazydroidhost.app.logs.LogPage
import io.github.lazydroidhost.app.logs.LoggedRequest
import io.github.lazydroidhost.app.service.ServerState
import io.github.lazydroidhost.app.site.SiteVersion
import io.github.lazydroidhost.app.stats.StatsJson
import io.github.lazydroidhost.app.tunnel.Route
import io.github.lazydroidhost.app.tunnel.TunnelState
import io.github.lazydroidhost.app.update.AppUpdateRecord
import io.github.lazydroidhost.app.update.AppUpdateStatus
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class AdminApiTest {
    private val blog = SiteSettings("main", 8090, Repo("me", "blog"))
    private val shop = SiteSettings("a1", 8091, Repo("me", "shop"), UpdateMode.ASK, localNetwork = true, temporary = true)
    private val before = HostSettings(
        listOf(blog, shop), ownDomain = true, tunnelToken = "secret", admin = AdminSettings(enabled = true, keyHash = "secret hash"),
    )
    private val host = FakeAdminHost(before)
    private val api = AdminApi(host, now = { 5000 })

    private fun call(method: String, path: String, body: String = "", cloudflare: Boolean = false) =
        api.handle(AdminRequest(method, path.split('/'), body, ConnectionJson(cloudflare, access = false)))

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

    @Test fun `changes settings`() {
        val token = Base64.getEncoder().encodeToString("""{"a":"1","t":"2","s":"3"}""".toByteArray())
        val after = call("PATCH", "settings", """{"startWithPhone":false,"appUpdates":"off","ownDomain":false,"tunnelToken":"run --token $token"}""").read<SettingsJson>()
        assertEquals(SettingsJson(startWithPhone = false, appUpdates = "off", ownDomain = false, hasTunnelToken = true, statistics = true, appLogDays = 30, siteLogDays = 7), after)
        assertEquals(token, host.settings.tunnelToken)
        host.domain = TunnelState.Connected(routes = listOf(Route("blog.example.com", "", "http://localhost:8090")))
        assertTrue("still connected for a moment", call("GET", "sites/main").read<SiteJson>().addresses.isEmpty())
        assertFalse(call("PATCH", "settings", """{"tunnelToken":null}""").read<SettingsJson>().hasTunnelToken)
        assertEquals("This isn't a complete tunnel token.", call("PATCH", "settings", """{"tunnelToken":"eyJ"}""").error(400))
    }

    @Test fun `nobody can change the admin page from here`() {
        listOf("admin", "adminPort", "keyHash").forEach { assertEquals(400, call("PATCH", "settings", """{"$it":true}""").status) }
        assertEquals(before.admin, host.settings.admin)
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
}
