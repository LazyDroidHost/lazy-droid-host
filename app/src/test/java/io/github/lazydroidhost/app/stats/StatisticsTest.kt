package io.github.lazydroidhost.app.stats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class StatisticsTest {
    @get:Rule val temp = TemporaryFolder()
    private var enabled = true
    private var sites = listOf(Statistics.Site("main", "blog", 8090), Statistics.Site("a1", "shop", 8091))
    private val phone = FakeMeters()
    private lateinit var statistics: Statistics

    private class FakeMeters : Meters {
        override val cores = 4
        var seconds = 100.0
        var reading = Reading(5_000, 100, emptyList())
        /** The next coroutine of a website takes this long. */
        var cpu = 0L
        override fun read() = reading
        override fun seconds() = seconds
        override fun meter() = CpuMeter { cpu * 1_000_000 }
    }

    @Before fun open() {
        statistics = Statistics(temp.root, phone, { VisitorIds(ByteArray(32)) }, { enabled }, { sites })
        statistics.serving = true
    }

    private fun work(meter: CpuMeter, millis: Long) {
        val before = meter.updateThreadContext(meter)
        phone.cpu += millis
        meter.restoreThreadContext(meter, before)
    }

    private fun hit(path: String = "/", status: Int = 200, visitor: Long? = 1, bot: Boolean = false, page: Boolean = true) =
        Hit("GET", path, status, 1000, 2000, page, bot, visitor, "example.com", "DE")

    @Test fun `adds up requests, for each website and for all`() {
        val (blog, shop) = sites.map { statistics.watch(it.id) }
        val ids = (1..3).map { blog.visitor("10.0.0.$it")!! }
        blog.add(hit("/", visitor = ids[0]))
        blog.add(hit("/style.css", visitor = null, page = false))
        blog.add(hit("/a", visitor = ids[1]))
        blog.add(hit("/gone", 404, null, page = false))
        blog.add(hit("/", bot = true, visitor = ids[2]))
        shop.add(hit("/", visitor = ids[0]))
        val all = statistics.report(null, StatsRange.DAY)
        assertEquals(6, all.total.requests)
        assertEquals("the same person visited both", 2, all.total.visitors)
        assertEquals(3, all.total.views)
        assertEquals(1, all.total.bots)
        assertEquals(1, all.total.errors)
        assertEquals(6000, all.total.bytes)
        assertEquals(listOf(5L, 1L), all.sites.map { it.total.requests })
        assertEquals(6, all.series.last().requests)
        assertEquals(24, all.series.size)
        val one = statistics.report("main", StatsRange.WEEK)
        assertEquals(listOf(CountJson("/", 1), CountJson("/a", 1)), one.pages)
        assertEquals(listOf(CountJson("/gone", 1)), one.missing)
        assertEquals(listOf(CountJson("example.com", 2)), one.referrers)
        assertEquals(listOf(CountJson("DE", 2)), one.countries)
        assertEquals(listOf(CountJson("200", 4), CountJson("404", 1)), one.statuses)
        assertTrue(one.sites.isEmpty() && one.load.isEmpty())
        assertEquals(2.0, one.total.medianMs!!, 0.2)
    }

    @Test fun `tells apart who needed the processor`() {
        phone.reading = Reading(10_000, 100, listOf(TunnelReading(7, null, 1_000, 30), TunnelReading(8, 8091, 500, 20)))
        assertEquals("nothing to compare with yet", 0.0, statistics.usage().cpuPercent, 0.0)
        work(statistics.watch("main").meter, 2_000)
        work(statistics.adminMeter(), 400)
        phone.seconds += 10
        phone.reading = Reading(14_000, 200, listOf(TunnelReading(7, null, 2_000, 40), TunnelReading(9, 8091, 200, 25)), diskBytes = 5_000)
        val usage = statistics.usage()
        // 40 seconds of processor time in 10 seconds with 4 cores.
        assertEquals(5.2 / 0.4, usage.cpuPercent, 0.001)
        assertEquals(265, usage.memoryBytes)
        assertEquals(2.0 / 0.4, usage.sitesCpu["main"]!!, 0.001)
        assertEquals("a new program, from zero", 0.2 / 0.4, usage.sitesCpu["a1"]!!, 0.001)
        assertEquals(mapOf("a1" to 25L), usage.sitesMemory)
        assertEquals(1.0 / 0.4, usage.domainCpu!!, 0.001)
        assertEquals(0.4 / 0.4, usage.adminCpu, 0.001)
        assertEquals(1.6 / 0.4, usage.sharedCpu, 0.001)
        val sum = usage.sitesCpu.values.sum() + usage.domainCpu!! + usage.adminCpu + usage.sharedCpu
        assertEquals(usage.cpuPercent, sum, 0.001)

        val report = statistics.report(null, StatsRange.DAY)
        assertEquals(2_200, report.total.cpuMs)
        assertEquals(5.2 / 0.4, report.load.last().cpuPercent!!, 0.001)
        assertEquals(265L to 265L, report.load.last().run { memoryBytes to mostMemoryBytes })
        assertNull(report.load.first().cpuPercent)
        phone.seconds += 2
        assertTrue("too early for another look", usage === statistics.usage())
    }

    @Test fun `counts nothing while it's off or the server is`() {
        val watch = statistics.watch("main")
        enabled = false
        assertFalse(watch.counting)
        statistics.usage()
        phone.seconds += 60
        phone.reading = Reading(9_000, 100, emptyList())
        assertTrue(statistics.usage().cpuPercent > 0)
        assertNull(statistics.report(null, StatsRange.DAY).load.last().cpuPercent)
        enabled = true
        statistics.serving = false
        phone.seconds += 60
        statistics.usage()
        assertNull(statistics.report(null, StatsRange.DAY).load.last().cpuPercent)
        assertFalse(statistics.report(null, StatsRange.DAY).collecting)
    }

    @Test fun `keeps the numbers over a restart, but not those of a removed website`() {
        sites.forEach { statistics.watch(it.id).add(hit()) }
        val late = statistics.watch("a1")
        statistics.save()
        open()
        assertEquals(2, statistics.report(null, StatsRange.DAY).total.requests)
        statistics.forget("a1")
        late.add(hit())
        statistics.save()
        assertEquals(listOf("site-main"), temp.root.list()!!.toList())
        assertEquals(0, statistics.report("a1", StatsRange.DAY).total.requests)
        statistics.clear(null)
        assertEquals(0, statistics.report(null, StatsRange.YEAR).total.requests)
        assertFalse(File(temp.root, "site-main").exists())
    }

    @Test fun `long lists lose the rare names, not the common ones`() {
        val traffic = Traffic()
        repeat(50) { traffic.add(hit("/popular")) }
        for (i in 1..5_000) traffic.add(hit("/junk-$i", 404, null))
        for (i in 1..5_000) traffic.add(hit("/page-$i"))
        assertTrue(traffic.pages.size <= 300 && traffic.missing.size <= 300)
        assertEquals(CountJson("/popular", 50), traffic.pages.top().first())
        assertEquals(20, traffic.pages.top().size)
    }

    @Test fun `says how fast most answers were`() {
        assertNull(Speed.quantile(emptyMap(), 0.5))
        val traffic = Traffic()
        for (i in 1..100) traffic.add(Hit("GET", "/", 200, 0, i * 1000L, true, false, null, null, null))
        assertEquals(50.0, traffic.numbers().medianMs!!, 5.0)
        assertEquals(95.0, traffic.numbers().slowMs!!, 10.0)
        // Somebody who leaves a page open for an hour doesn't make the website slow.
        repeat(100) { traffic.add(Hit("GET", "/live", 101, 0, 3_600_000_000, false, false, null, null, null, live = true)) }
        assertEquals(95.0, traffic.numbers().slowMs!!, 10.0)
        assertEquals(200, traffic.numbers().requests)
    }

    @Test fun `reads what Android says about a program`() {
        assertEquals(8091, PhoneMeters.portOf(listOf("/x/libcloudflared.so", "tunnel", "--url", "http://127.0.0.1:8091", "")))
        assertNull(PhoneMeters.portOf(listOf("/x/libcloudflared.so", "tunnel", "run")))
        assertNull(PhoneMeters.portOf(listOf("--url")))
        assertEquals(46, PhoneMeters.cpuTicks("123 (lib cloud) (x) S 1 2 3 4 5 6 7 8 9 10 12 34 0 0"))
    }

    @Test fun `keeps the storage over time, as far as the phone says it`() {
        fun look(disk: Long?) { phone.seconds += 60; phone.reading = Reading(5_000, 100, emptyList(), disk); statistics.usage() }
        statistics.usage()
        look(null)
        assertNull(statistics.report(null, StatsRange.DAY).load.last().diskBytes)
        look(4_000)
        look(6_000)
        assertEquals("the average, without the time when nobody knew", 5_000L, statistics.report(null, StatsRange.DAY).load.last().diskBytes)
        assertEquals(100L, statistics.report(null, StatsRange.DAY).load.last().memoryBytes)
    }
}
