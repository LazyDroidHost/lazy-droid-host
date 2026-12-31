package io.github.lazydroidhost.app

import io.github.lazydroidhost.app.deploy.Repo
import io.github.lazydroidhost.app.service.HostState
import io.github.lazydroidhost.app.service.Https
import io.github.lazydroidhost.app.service.ServerState
import io.github.lazydroidhost.app.site.temporaryTarget
import io.github.lazydroidhost.app.tunnel.TunnelTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTest {
    private val blog = SiteSettings("main", 8090, Repo("me", "blog"))
    private val shop = SiteSettings("a1b2c3d4", 8091, Repo("me", "shop"), UpdateMode.ASK, singlePageApp = true, temporary = true)

    @Test fun `stores the websites`() {
        assertEquals(listOf(blog, shop), SitesCodec.decode(SitesCodec.encode(listOf(blog, shop))))
        val started = SiteSettings("x", 8092, typedRepo = "me/pa")
        assertEquals(listOf(started), SitesCodec.decode(SitesCodec.encode(listOf(started))))
        assertEquals(emptyList<SiteSettings>(), SitesCodec.decode("[]"))
        assertNull(SitesCodec.decode("[{broken"))
    }

    @Test fun `reads settings of other versions`() {
        assertEquals(
            listOf(SiteSettings("x", 8095)),
            SitesCodec.decode("""[{"id":"x","port":8095,"updates":"SOMETHING_NEW","later":true}]"""),
        )
    }

    @Test fun `takes over the only website of beta 6`() {
        assertEquals(
            SiteSettings("main", 9000, Repo("me", "blog"), UpdateMode.OFF, singlePageApp = true, temporary = true),
            SitesCodec.legacy("me/blog", "OFF", "TEMPORARY", 9000, true),
        )
        assertEquals(SiteSettings("main", 8090), SitesCodec.legacy(null, null, "OWN_DOMAIN", 8090, false))
    }

    @Test fun `hands the old local network switch on to each website`() {
        assertEquals(listOf(true, true), SitesCodec.withLocalNetwork(listOf(blog, shop), true).map { it.localNetwork })
        assertEquals(listOf(true, false), SitesCodec.withLocalNetwork(listOf(blog.copy(localNetwork = true), shop), false).map { it.localNetwork })
    }

    @Test fun `gives a new website the first free port`() {
        assertEquals(8092, HostSettings(listOf(blog, shop)).freePort())
        assertEquals(8090, HostSettings(listOf(shop)).freePort())
        assertEquals(8090, HostSettings(emptyList()).freePort())
    }

    @Test fun `keeps ports apart, also from the admin page`() {
        val settings = HostSettings(listOf(blog, shop), admin = AdminSettings(enabled = true, port = 8092))
        assertEquals("shop uses this port.", settings.portProblem(8091, blog.id))
        assertEquals("The admin page uses this port.", settings.portProblem(8092, blog.id))
        assertNull(settings.portProblem(8091, shop.id))
        assertNull(settings.portProblem(8092, HostSettings.ADMIN))
        assertEquals("blog uses this port.", settings.portProblem(8090, HostSettings.ADMIN))
        assertEquals(8093, settings.freePort())
        assertNull(settings.copy(admin = settings.admin.copy(enabled = false)).portProblem(8092, blog.id))
        listOf(null, 0, 1023, 65536).forEach { assertEquals("A port is a number from 1024 to 65535.", settings.portProblem(it, null)) }
    }

    @Test fun `knows when the server should come back`() {
        assertTrue("ended by Android or an update", shouldRun(awake = true, adminOpen = false, restarted = false, startWithPhone = false))
        assertTrue(shouldRun(awake = true, adminOpen = false, restarted = true, startWithPhone = true))
        assertFalse(shouldRun(awake = true, adminOpen = false, restarted = true, startWithPhone = false))
        assertFalse("stopped by the user", shouldRun(awake = false, adminOpen = false, restarted = true, startWithPhone = true))
    }

    @Test fun `comes back for the admin page while the websites are asleep`() {
        assertTrue(shouldRun(awake = false, adminOpen = true, restarted = false, startWithPhone = false))
        assertTrue(shouldRun(awake = false, adminOpen = true, restarted = true, startWithPhone = true))
        assertFalse(shouldRun(awake = false, adminOpen = true, restarted = true, startWithPhone = false))
        assertFalse("no key yet", AdminSettings(enabled = true).open)
        assertFalse("the read-only key isn't enough", AdminSettings(enabled = true, readKeyHash = "x").open)
        assertFalse(AdminSettings(keyHash = "x").open)
        assertTrue(AdminSettings(enabled = true, keyHash = "x").open)
    }

    @Test fun `changes one website only`() {
        assertEquals(listOf(blog, shop.copy(port = 9000)), HostSettings(listOf(blog, shop)).withSite(shop.id) { it.copy(port = 9000) }.sites)
    }

    @Test fun `moves a website, and leaves the others in their order`() {
        val news = SiteSettings("n", 8092)
        val all = HostSettings(listOf(blog, shop, news), ownDomain = true)
        assertEquals(listOf(news, blog, shop), all.moved("n", 0).sites)
        assertEquals(listOf(shop, news, blog), all.moved("main", 2).sites)
        assertEquals(listOf(shop, blog, news), all.moved("main", 1).sites)
        assertEquals(all.sites, all.moved("main", 0).sites)
        assertEquals(listOf(shop, news, blog), all.moved("main", 99).sites)
        assertEquals(listOf(news, blog, shop), all.moved("n", -1).sites)
        assertEquals(all.sites, all.moved("gone", 1).sites)
        assertTrue(all.moved("n", 0).ownDomain)
    }

    @Test fun `each temporary address follows its own server`() {
        val settings = HostSettings(listOf(blog, shop))
        val running = HostState.Running(mapOf("main" to ServerState.Running(8090, false), shop.id to ServerState.Running(8091, false)))
        assertNull(temporaryTarget("main", running, settings))
        assertEquals(TunnelTarget.Temporary(8091), temporaryTarget(shop.id, running, settings))
        assertNull(temporaryTarget(shop.id, HostState.Stopped, settings))
        assertNull(temporaryTarget(shop.id, HostState.Asleep(ServerState.Running(8089, false)), settings))
        assertNull(temporaryTarget(shop.id, HostState.Running(mapOf(shop.id to ServerState.Failed("taken"))), settings))
    }

    @Test fun `the tunnel for the own domain doesn't depend on the websites`() {
        val on = HostSettings(listOf(blog, shop), ownDomain = true, tunnelToken = "secret")
        assertEquals(TunnelTarget.OwnDomain("secret"), domainTarget(HostState.Running(emptyMap()), on))
        assertEquals("for the admin page", TunnelTarget.OwnDomain("secret"), domainTarget(HostState.Asleep(null), on))
        assertNull(domainTarget(HostState.Stopped, on))
        assertNull(domainTarget(HostState.Running(emptyMap()), on.copy(ownDomain = false)))
        assertNull(domainTarget(HostState.Running(emptyMap()), on.copy(tunnelToken = null)))
        assertFalse(on.toString().contains("secret"))
    }

    @Test fun `gives HTTPS a port of its own`() {
        val before = HostSettings(listOf(blog, shop), admin = AdminSettings(enabled = true, keyHash = "x"))
        val on = before.withSite("main") { it.copy(https = true) }.withHttpsPorts(before)
        assertEquals(8490, on.site("main")!!.httpsPort)
        assertEquals("nothing changes once it's on", on, on.withHttpsPorts(on))
        val admin = on.copy(admin = on.admin.copy(https = true)).withHttpsPorts(on)
        assertEquals(8489, admin.admin.httpsPort)
        assertEquals("blog uses this port.", admin.portProblem(8490, shop.id))
        assertEquals("blog uses this port.", admin.portProblem(8490, HostSettings.ADMIN, https = true))
        assertEquals("The admin page uses this port.", admin.portProblem(8489, shop.id, https = true))
        assertTrue(admin.portProblem(8090, "main", https = true)!!.startsWith("It needs two ports"))
        assertTrue(admin.portProblem(8490, "main")!!.startsWith("It needs two ports"))
        assertNull(admin.portProblem(8490, "main", https = true))
    }

    @Test fun `finds another port for HTTPS if somebody took it in the meantime`() {
        val off = HostSettings(listOf(blog.copy(httpsPort = 8490), shop.copy(port = 8490)))
        assertNull(off.portProblem(8490, shop.id))
        val on = off.withSite("main") { it.copy(https = true) }.withHttpsPorts(off)
        assertEquals(8491, on.site("main")!!.httpsPort)
        val both = off.copy(sites = listOf(blog.copy(https = true), shop.copy(https = true))).withHttpsPorts(off)
        assertEquals(listOf(8490, 8491), both.sites.map { it.httpsPort })
    }

    @Test fun `knows who uses a certificate`() {
        val all = HostSettings(listOf(blog.copy(certificate = "c1"), shop.copy(certificate = "c1")), admin = AdminSettings(certificate = "c2"))
        assertEquals(listOf("blog", "shop"), all.usersOf("c1"))
        assertEquals(listOf("the admin page"), all.usersOf("c2"))
        assertEquals(emptyList<String>(), all.usersOf("c3"))
    }

    @Test fun `with HTTPS, the network has no way in without it`() {
        assertEquals("http://192.0.2.5:8090", ServerState.Running(8090, true).url("192.0.2.5"))
        assertEquals("https://192.0.2.5:8490", ServerState.Running(8090, true, https = Https(8490)).url("192.0.2.5"))
        assertNull(ServerState.Running(8090, true, https = Https(8490, "no certificate")).url("192.0.2.5"))
        assertNull(ServerState.Running(8090, false).url("192.0.2.5"))
    }

    @Test fun `a website can have a name of its own`() {
        assertEquals("blog", blog.name)
        assertEquals("My blog", blog.copy(displayName = "My blog").name)
        assertNull(SiteSettings.nameProblem("Caf\u00e9 \ud83d\udc69\u200d\ud83d\udcbb"))
        listOf("x".repeat(61), "a\tb", "a\u202eb").forEach { assertNotNull(it, SiteSettings.nameProblem(it)) }
    }

    @Test fun `the data has a name of its own, apart from the repository`() {
        val a = Repo("Me", "App"); val b = Repo("me", "renamed"); val c = Repo("you", "app")
        val new = SiteSettings("a1", 8090).withRepo(a, null, null, "free1")
        assertEquals("free1", new.dataOf("me/app"))
        // The same repository once more.
        assertEquals(new, new.withRepo(a, false, "Me/App", "free2"))
        assertEquals(emptyList<String>(), new.earlier("me/app"))
        val renamed = new.withRepo(b, true, "Me/App", "free2")
        assertEquals("free1" to "free1", renamed.dataOf("$b") to renamed.dataOf("$a"))
        val other = renamed.withRepo(c, false, "$b", "free3")
        assertEquals("free3" to "free1", other.dataOf("$c") to other.dataOf("$b"))
        // The one that left can have its data back, or take over that of now.
        assertEquals(listOf("me/app", "me/renamed"), other.earlier("$c"))
        assertEquals("free3", other.withRepo(b, true, "$c", "free4").dataOf("$b"))
        assertEquals(listOf("you/app"), other.withRepo(b, null, "$c", "free4").earlier("$b"))
        // Whoever doesn't say anything never gets the data of another one, but finds its own again.
        assertEquals("you/other", other.withRepo(Repo("you", "other"), null, "$c", "free4").dataOf("you/other"))
        assertEquals("free1", other.withRepo(b, null, "$c", "free4").dataOf("$b"))
    }

    @Test fun `a repository that was refused has no claim to the data later`() {
        val a = Repo("me", "app"); val stranger = Repo("you", "app"); val b = Repo("me", "other")
        val now = SiteSettings("a1", 8090).withRepo(a, null, null, "free1")
        val refused = now.withRepo(stranger, true, "$a", "free2")
        assertEquals("free1", refused.dataOf("$stranger"))
        // Entered once more, it's still the same question with the same answer.
        assertEquals(refused, refused.withRepo(stranger, null, "$a", "free3", installed = false))
        listOf(a to "free1", b to "me/other").forEach { (next, own) ->
            val after = refused.withRepo(next, null, "$a", "free3", installed = false)
            assertEquals(own to "you/app", after.dataOf("$next") to after.dataOf("$stranger"))
        }
        assertEquals(listOf("me/app"), refused.withRepo(b, false, "$a", "free3", installed = false).earlier("$b"))
        // Installed, it really was here.
        assertEquals(listOf("me/app", "you/app"), refused.withRepo(b, false, "$stranger", "free3").earlier("$b"))
        // Two that were refused, one after the other.
        val twice = refused.withRepo(b, true, "$a", "free3", installed = false).withRepo(a, null, "$a", "free4", installed = false)
        assertEquals(listOf("free1", "you/app", "me/other"), listOf(a, stranger, b).map { twice.dataOf("$it") })
    }

    @Test fun `websites from up to version 1_2 find their data where it is`() {
        val old = SitesCodec.decode("""[{"id":"main","port":8090,"repo":{"owner":"Me","name":"App"},"runner":1}]""")!!.single()
        assertEquals("me/app", old.dataOf("Me/App"))
        val renamed = old.withRepo(Repo("me", "new"), true, "Me/App", "free")
        assertEquals("me/app", renamed.dataOf("me/new"))
        assertEquals(renamed, SitesCodec.decode(SitesCodec.encode(listOf(renamed)))!!.single())
        val another = old.withRepo(Repo("me", "new"), false, "Me/App", "free")
        assertEquals("free" to listOf("me/app"), another.dataOf("me/new") to another.earlier("me/new"))
        assertEquals("me/app", another.withRepo(Repo("Me", "App"), null, "me/new", "free2").dataOf("Me/App"))
    }
}
