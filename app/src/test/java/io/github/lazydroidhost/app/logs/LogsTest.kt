package io.github.lazydroidhost.app.logs

import android.app.ApplicationExitInfo
import io.github.lazydroidhost.app.AdminSettings
import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.Problem
import io.github.lazydroidhost.app.ProblemSource
import io.github.lazydroidhost.app.SiteSettings
import io.github.lazydroidhost.app.UpdateMode
import io.github.lazydroidhost.app.deploy.Repo
import io.github.lazydroidhost.app.stats.CpuMeter
import io.github.lazydroidhost.app.stats.Hit
import io.github.lazydroidhost.app.tunnel.Route
import io.github.lazydroidhost.app.tunnel.TunnelState
import io.github.lazydroidhost.app.web.Watch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LogsTest {
    @get:Rule val temp = TemporaryFolder()
    private var time = 1_800_000_000_000L
    private val blog = SiteSettings("main", 8090, Repo("me", "blog"))
    private var settings = HostSettings(listOf(blog, SiteSettings("a1", 8091)))
    private lateinit var logs: Logs

    @Before fun open() {
        // As if the app had ended. Otherwise the one before still writes to the same files.
        if (::logs.isInitialized) logs.flush()
        logs = Logs(temp.root, { settings }, CoroutineScope(Dispatchers.Default)) { time }
    }

    private fun read(site: String? = null) = logs.read(site, LogQuery()).entries.reversed()
    private fun texts(site: String? = null) = read(site).map { it.text }

    @Test fun `what happens to a website is in both logs`() {
        logs.tellSite("main", "v2 is live now.")
        logs.tell("app", "Only here.")
        logs.tellSite("gone", "Nobody knows it.")
        assertEquals(listOf("blog: v2 is live now.", "Only here."), texts())
        assertEquals(listOf("v2 is live now."), texts("main"))
        logs.from("the admin page") { logs.tell("settings", "Changed.") }
        logs.tell("settings", "Changed.")
        assertEquals(listOf("Changed. (From the admin page.)", "Changed."), texts().takeLast(2))
    }

    @Test fun `says what changed, but never a secret`() {
        val site = blog.copy(port = 9000, updates = UpdateMode.OFF, singlePageApp = true, localNetwork = true, temporary = true, repo = Repo("me", "new"))
        val after = HostSettings(
            listOf(SiteSettings("b", 8092), site), ownDomain = true, tunnelToken = "secret", startWithPhone = false, appUpdates = UpdateMode.AUTOMATIC,
            statistics = false, appLogDays = 1, siteLogDays = 0, admin = AdminSettings(true, 8089, true, "secret hash", "secret too"),
        )
        val all = changes(settings, after)
        assertFalse(all.toString().contains("secret"))
        assertEquals(listOf("Repository: me/new.", "Port: 9000 instead of 8090.", "New releases: don't check.", "Single-page app: on.", "Local network: on.", "Temporary address: on."), all.filter { it.site == "main" }.map { it.text })
        assertEquals(listOf("Added, on port 8092."), all.filter { it.site == "b" }.map { it.text })
        assertEquals(
            listOf(
                "The website New website was removed.", "Your own domain: on.", "There is a new tunnel token.", "Start with the phone: off.",
                "New versions of the app: install automatically.", "Statistics: off.", "The log of the app is kept for 1 day.", "Logs of the websites: off.",
                "Admin page: on.", "Admin page on the local network: on.", "The admin page has a new key.", "There is a new read-only key.",
            ),
            all.filter { it.site == null }.map { it.text },
        )
        assertEquals(listOf("The read-only key was removed."), changes(after, after.copy(admin = after.admin.copy(readKeyHash = null))).map { it.text })
        assertEquals(listOf(Change(null, "The websites have another order.")), changes(settings, settings.moved("a1", 0)))
        assertEquals(emptyList<Change>(), changes(settings, settings.withSite("a1") { it.copy(typedRepo = "me/x") }))
    }

    @Test fun `tells how a tunnel is doing`() {
        val routes = listOf(Route("www.example.com", "", "http://localhost:8090"))
        val states = listOf(
            TunnelState.Off, TunnelState.Connecting, TunnelState.Connected(), TunnelState.Connected(routes = routes),
            TunnelState.Reconnecting(null), TunnelState.Connected(), TunnelState.Connected(routes = routes), TunnelState.Off, TunnelState.Off,
        )
        states.fold(null as TunnelState.Connected?) { before, state -> logs.tunnel(null, before, state) }
        assertEquals(
            listOf("connected to Cloudflare.", "Cloudflare sends www.example.com to http://localhost:8090.", "disconnected.").map { "Your own domain: $it" },
            texts(),
        )
        logs.tunnel("main", null, TunnelState.Connected("https://a.trycloudflare.com"))
        assertEquals(listOf("Temporary address: connected to Cloudflare.", "Temporary address: https://a.trycloudflare.com"), texts("main"))
        logs.problem(Problem(ProblemSource.TUNNEL, "Lost it.", 1000))
        logs.problem(Problem(ProblemSource.TUNNEL, "Lost it.", 1000, 13_000))
        assertEquals(listOf("Your own domain: Lost it." to true, "Your own domain: works again, after 12 seconds." to false), read().takeLast(2).map { it.text to it.error })
    }

    @Test fun `knows how the app ended, and since when`() {
        val old = Ending(time - 9000, "old", true)
        val crash = Ending(time - 5000, "The app crashed.", true)
        logs.started("1.0", 5) { listOf(old, crash) }
        assertEquals("only the last one from before there was a log", listOf("The app crashed.", "The app was started. Version 1.0."), texts())
        var asked = 0L
        open()
        logs.started("1.0", 5) { asked = it; emptyList() }
        assertEquals(crash.time, asked)
        open()
        logs.started("1.1", 6) { asked = it; emptyList() }
        assertEquals(crash.time, asked)
        assertEquals(listOf("The phone was restarted.", "The app was updated from 1.0 to 1.1."), texts().takeLast(2))
        open()
        logs.started("1.1", 6) { error("Android says no") }
        assertEquals("The app was started. Version 1.1.", texts().last())
    }

    @Test fun `says how long the websites were offline`() {
        logs.serverStarted("by hand")
        assertEquals(listOf("The server was started by hand."), texts())
        time += 60_000
        logs.alive()
        time += 3 * 3_600_000
        logs.serverStarted("by hand")
        assertEquals(listOf("The websites were offline for about 3 hours.", "The server was started by hand."), texts().takeLast(2))
        logs.serverStopped(byUser = true)
        time += 3_600_000
        logs.serverStarted("by hand")
        assertEquals("nobody was surprised", listOf("The server was stopped.", "The server was started by hand."), texts().takeLast(2))
        time += 30_000
        logs.serverStarted("by hand")
        assertEquals("an update takes a moment", "The server was started by hand.", texts()[texts().size - 2])
    }

    @Test fun `sleep isn't an outage`() {
        logs.serverStarted("by hand")
        logs.fellAsleep("by hand")
        time += 3 * 3_600_000
        logs.adminOpened("after the update of the app")
        logs.serverStarted("from the admin page or ldh")
        assertEquals(
            listOf(
                "The server was started by hand.", "The websites were put to sleep by hand. The admin page stays open.",
                "The admin page was opened after the update of the app. The websites are asleep.", "The server was started from the admin page or ldh.",
            ),
            texts(),
        )
        logs.fellAsleep("by hand")
        logs.serverStopped(byUser = true, wasAwake = false)
        assertEquals("The admin page was closed.", texts().last())
    }

    @Test fun `writes down requests with or without statistics`() {
        val counted = mutableListOf<Hit>()
        val statistics = object : Watch {
            override val meter = CpuMeter()
            override var counting = true
            override fun visitor(address: String): Long? = 7
            override fun add(hit: Hit) { counted += hit }
        }
        val watch = logs.watch("main", statistics)
        val hit = Hit("HEAD", "/a", 404, 1200, 3260, true, true, 7, "example.org", "PH")
        assertEquals(7L, watch.visitor("192.0.2.1"))
        watch.add(hit)
        statistics.counting = false
        assertTrue(watch.counting)
        assertNull("without statistics, nobody needs to tell visitors apart", watch.visitor("192.0.2.1"))
        watch.add(hit)
        assertEquals(1, counted.size)
        assertEquals(List(2) { LoggedRequest("HEAD", "/a", 404, 1200, 3.2, "PH", true) }, read("main").map { it.request })
        settings = settings.copy(siteLogDays = 0)
        assertFalse(watch.counting)
        settings = settings.copy(siteLogDays = 7)
        logs.flush()
        val stored = temp.root.walk().filter(File::isFile).joinToString { it.readText() }
        assertFalse(stored.contains("192.0") || stored.contains("example.org"))
    }

    @Test fun `mentions wrong keys once in a while`() {
        repeat(5) { logs.wrongKey(cloudflare = true) }
        logs.wrongKey(cloudflare = false)
        time += 600_000
        logs.wrongKey(cloudflare = true)
        assertEquals(3, texts().size)
        assertTrue(read().all { it.error })
    }

    @Test fun `forgets a website completely`() {
        logs.tellSite("main", "Something.")
        logs.flush()
        logs.forget("main")
        assertFalse(File(temp.root, "site-main").exists())
        assertEquals(emptyList<String>(), texts("main"))
        logs.tellSite("main", "It's back from a backup.")
        assertEquals(listOf("It's back from a backup."), texts("main"))
    }

    @Test fun `explains how Android ends apps`() {
        fun explain(reason: Int, note: String = "", status: Int = 0) = explainEnding(reason, status, note)
        assertEquals("The app ended for its update." to false, explain(ApplicationExitInfo.REASON_USER_REQUESTED, "stop x due to installPackageLI"))
        assertEquals("The app was ended by hand, or by the phone's battery settings. Android's note: stop x due to from pid 9" to true, explain(ApplicationExitInfo.REASON_USER_REQUESTED, "stop x due to from pid 9"))
        assertEquals("Android ended the app, because the phone ran out of memory." to true, explain(ApplicationExitInfo.REASON_LOW_MEMORY))
        assertEquals("Android ended the app without a reason (signal 9)." to true, explain(ApplicationExitInfo.REASON_SIGNALED, status = 9))
        assertEquals("Android ended the app (reason 99)." to true, explain(99))
    }

    @Test fun `says how long something lasted`() {
        assertEquals(
            listOf("1 second", "119 seconds", "2 minutes", "119 minutes", "2 hours", "47 hours", "2 days"),
            listOf(0L, 119_000, 120_000, 7_199_000, 7_200_000, 172_799_000, 172_800_000).map(::lasted),
        )
    }

    @Test fun `what a program prints has a log of its own`() {
        logs.printed("main", "listening\u001B[31m")
        repeat(700) { logs.printed("main", "line $it") }
        assertEquals(emptyList<String>(), texts("main") + texts())
        time += 60_000
        val lines = logs.read("main", LogQuery(limit = 1000), output = true).entries.reversed()
        assertEquals("output" to "listening[31m", lines.first().run { kind to text })
        assertEquals("101 more lines in this minute, which aren't listed.", lines.last().text)
        logs.clear("main", output = true)
        assertEquals(0, logs.read("main", LogQuery(), output = true).entries.size)
        assertEquals("What blog has printed was deleted.", texts().last())
        logs.printed("main", "again")
        logs.flush()
        logs.forget("main")
        assertFalse(File(temp.root, "output-main").exists())
    }
}
