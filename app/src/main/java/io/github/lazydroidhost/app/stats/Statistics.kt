package io.github.lazydroidhost.app.stats

import io.github.lazydroidhost.app.web.Watch
import java.io.File

/** What the programs of this app have used so far. */
class Reading(
    /** All of the app, without the programs in [tunnels]. */
    val cpuMs: Long,
    val memoryBytes: Long,
    val tunnels: List<TunnelReading>,
    /** The app, its websites and the data of its web apps. Null if the phone doesn't say. */
    val diskBytes: Long? = null,
)

/**
 * One program besides the app: a cloudflared, or that of a web app. [port] is that of the website which it belongs to, or null for
 * the tunnel of the user's own domain.
 */
class TunnelReading(val pid: Int, val port: Int?, val cpuMs: Long, val memoryBytes: Long)

/** The parts of the phone that the numbers come from. Apart from it, so the sums can be tested without a phone. */
interface Meters {
    val cores: Int
    fun read(): Reading
    /** Seconds that never jump, also not when somebody sets the clock. */
    fun seconds(): Double
    fun meter(): CpuMeter = CpuMeter()
}

/** What the app needed between two looks at it, by who needed it. */
class Usage(
    val cpuPercent: Double,
    val memoryBytes: Long,
    val sitesCpu: Map<String, Double>,
    /** Of the tunnels for temporary addresses and the programs of web apps, by website. */
    val sitesMemory: Map<String, Long>,
    val domainCpu: Double?,
    val domainMemory: Long?,
    val adminCpu: Double,
    val sharedCpu: Double,
    val sharedMemory: Long,
)

/**
 * Counts what the websites do and what the app needs for it. Everything stays on this phone.
 *
 * [enabled] is the user's switch. Without it, nothing new is counted, and what is there stays until [clear].
 */
class Statistics(
    private val dir: File,
    private val meters: Meters,
    visitorIds: () -> VisitorIds,
    private val enabled: () -> Boolean,
    /** The websites and their ports. */
    private val sites: () -> List<Site>,
    private val history: (File) -> History<Traffic> = { History(it, Traffic.serializer(), ::Traffic) },
    private val load: History<Load> = History(File(dir, APP), Load.serializer(), ::Load),
) {
    class Site(val id: String, val name: String, val port: Int)

    private class Counter(val traffic: History<Traffic>, val meter: CpuMeter)

    /** Only with the first visitor: it asks the Keystore, which takes a moment. */
    private val visitorIds by lazy(visitorIds)
    private val counters = mutableMapOf<String, Counter>()
    private val admin = meters.meter()

    /** The server is on. */
    @Volatile var serving = false

    val collecting get() = serving && enabled()

    /** For the web server of one website. */
    fun watch(site: String): Watch = object : Watch {
        // Kept, so the last requests to a website that was just removed don't bring its numbers back.
        private val counter = counter(site)
        override val meter = counter.meter
        override val counting get() = enabled()
        override fun visitor(address: String) = visitorIds.of(address)
        override fun add(hit: Hit) = counter.traffic.record { it.add(hit) }
    }

    fun adminMeter(): CpuMeter = admin

    private fun counter(site: String): Counter = synchronized(counters) {
        // No ID of a website has a dot or a slash, so none can be the folder of another thing.
        counters.getOrPut(site) { Counter(history(File(dir, "site-$site")), meters.meter()) }
    }

    // What it needs

    private var lastSeconds = 0.0
    private var last: Reading? = null
    private var lastMeters = emptyMap<String, Long>()
    private var lastAdmin = 0L
    private var usage: Usage? = null

    /** What the app needs now. Looks again if the last time was more than [maxAge] seconds ago, and adds it to the history. */
    @Synchronized
    fun usage(maxAge: Double = 5.0): Usage {
        val seconds = meters.seconds()
        val before = last
        usage?.let { if (seconds - lastSeconds < maxAge) return it }
        val now = meters.read()
        val names = sites()
        val byMeter = names.associate { it.id to counter(it.id).meter.millis }
        val adminNow = admin.millis
        // The first look has nothing to compare with.
        val passed = if (before == null) 0.0 else seconds - lastSeconds

        fun percent(ms: Long) = if (passed <= 0) 0.0 else percent(ms, passed, meters.cores)
        val app = if (before == null) 0 else (now.cpuMs - before.cpuMs).coerceAtLeast(0)
        // A program that is new since then has started from zero.
        val tunnels = now.tunnels.associateWith { tunnel ->
            if (before == null) 0 else (tunnel.cpuMs - (before.tunnels.firstOrNull { it.pid == tunnel.pid }?.cpuMs ?: 0)).coerceAtLeast(0)
        }
        val temporary = names.associateWith { site -> tunnels.filterKeys { it.port == site.port } }
        val domain = tunnels.filterKeys { it.port == null }
        val web = names.associate { it.id to (if (before == null) 0 else (byMeter.getValue(it.id) - (lastMeters[it.id] ?: 0)).coerceAtLeast(0)) }
        val adminMs = if (before == null) 0 else adminNow - lastAdmin

        if (collecting && passed > 0) {
            for ((site, programs) in temporary) {
                val webMs = web.getValue(site.id)
                val tunnelMs = programs.values.sum()
                if (webMs + tunnelMs > 0) counter(site.id).traffic.record { it.cpuMs += webMs; it.tunnelCpuMs += tunnelMs }
            }
            val memory = now.memoryBytes + now.tunnels.sumOf { it.memoryBytes }
            load.record {
                val disk = now.diskBytes
                it.add(
                    Load(
                        passed, app, domain.values.sum(), tunnels.values.sum(), adminMs, memory * passed, memory,
                        disk = (disk ?: 0) * passed, diskSeconds = if (disk == null) 0.0 else passed,
                    ),
                )
            }
        }

        last = now
        lastSeconds = seconds
        lastMeters = byMeter
        lastAdmin = adminNow
        return Usage(
            cpuPercent = percent(app + tunnels.values.sum()),
            memoryBytes = now.memoryBytes + now.tunnels.sumOf { it.memoryBytes },
            sitesCpu = names.associate { site -> site.id to percent(web.getValue(site.id) + temporary.getValue(site).values.sum()) },
            sitesMemory = temporary.filterValues { it.isNotEmpty() }.entries.associate { (site, programs) -> site.id to programs.keys.sumOf { it.memoryBytes } },
            domainCpu = if (domain.isEmpty()) null else percent(domain.values.sum()),
            domainMemory = if (domain.isEmpty()) null else domain.keys.sumOf { it.memoryBytes },
            adminCpu = percent(adminMs),
            sharedCpu = percent((app - web.values.sum() - adminMs).coerceAtLeast(0)),
            sharedMemory = now.memoryBytes,
        ).also { usage = it }
    }

    // Looking back

    /** The numbers of one website, or of all if [site] is null. */
    fun report(site: String?, range: StatsRange): StatsJson {
        val names = sites()
        val chosen = if (site == null) names else names.filter { it.id == site }
        val slices = chosen.associateWith { counter(it.id).traffic.read(range) }
        val totals = slices.mapValues { (_, parts) -> sum(parts.map { it.tally }) }
        val all = sum(totals.values)
        val times = slices.values.firstOrNull().orEmpty().map { it.start }
        return StatsJson(
            site = site,
            range = range.id,
            collecting = collecting,
            total = all.numbers(),
            series = times.mapIndexed { i, start -> Slice(start, sum(slices.values.mapNotNull { it.getOrNull(i)?.tally })).point() },
            pages = all.pages.top(),
            missing = all.missing.top(),
            referrers = all.referrers.top(),
            countries = all.countries.top(),
            statuses = all.statuses.toSortedMap().map { (status, count) -> CountJson("$status", count) },
            sites = if (site != null) emptyList() else totals.map { (name, total) -> SiteNumbersJson(name.id, name.name, total.numbers()) },
            load = if (site != null) emptyList() else load.read(range).map { it.json(meters.cores) },
        )
    }

    private fun sum(parts: Collection<Traffic>) = Traffic().also { sum -> parts.forEach(sum::add) }

    // Keeping it

    /** Writes the newest numbers to the phone. Until then, they are gone if Android ends the app. */
    fun save() {
        synchronized(counters) { counters.values.toList() }.forEach { it.traffic.save() }
        load.save()
    }

    /** Starts from zero, for one website or for all. */
    fun clear(site: String?) {
        if (site != null) return counter(site).traffic.clear()
        sites().forEach { counter(it.id).traffic.clear() }
        load.clear()
    }

    /** For a website that was removed. */
    fun forget(site: String) {
        synchronized(counters) { counters.remove(site) }?.traffic?.clear()
        File(dir, "site-$site").deleteRecursively()
    }

    private companion object {
        const val APP = "app"
    }
}
