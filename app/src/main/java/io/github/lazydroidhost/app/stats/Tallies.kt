package io.github.lazydroidhost.app.stats

import kotlinx.serialization.Serializable
import kotlin.math.floor
import kotlin.math.log2
import kotlin.math.pow

/** Numbers of an hour, a day or a month, which add up to those of a longer time. */
interface Tally<T> {
    fun add(other: T)
}

/** Which answers a website gave, and to whom. People and bots are apart, as far as bots say what they are. */
@Serializable
class Traffic(
    var requests: Long = 0,
    var bots: Long = 0,
    /** Pages that people opened, without pictures, styles and the like. */
    var views: Long = 0,
    var bytes: Long = 0,
    /** Time of the processor, as far as it can be told apart by website. */
    var cpuMs: Long = 0,
    /** The same for cloudflared, if this website has a temporary address. */
    var tunnelCpuMs: Long = 0,
    val visitors: Sketch = Sketch(),
    /** How often each HTTP status was the answer. */
    val statuses: MutableMap<Int, Long> = mutableMapOf(),
    /** How many answers took how long, in steps of [Speed]. Without live connections, which are open for as long as somebody stays. */
    val speeds: MutableMap<Int, Long> = mutableMapOf(),
    val pages: MutableMap<String, Long> = mutableMapOf(),
    val missing: MutableMap<String, Long> = mutableMapOf(),
    val referrers: MutableMap<String, Long> = mutableMapOf(),
    val countries: MutableMap<String, Long> = mutableMapOf(),
) : Tally<Traffic> {
    fun add(hit: Hit) {
        requests++
        bytes += hit.bytes
        statuses.count(hit.status)
        if (!hit.live) speeds.count(Speed.step(hit.micros))
        if (hit.bot) {
            bots++
            return
        }
        if (hit.status == 404) missing.countName(hit.path)
        if (!hit.page) return
        views++
        pages.countName(hit.path)
        hit.visitor?.let(visitors::add)
        hit.referrer?.let { referrers.countName(it) }
        hit.country?.let { countries.countName(it) }
    }

    override fun add(other: Traffic) {
        requests += other.requests
        bots += other.bots
        views += other.views
        bytes += other.bytes
        cpuMs += other.cpuMs
        tunnelCpuMs += other.tunnelCpuMs
        visitors.add(other.visitors)
        other.statuses.forEach { (status, count) -> statuses.count(status, count) }
        other.speeds.forEach { (step, count) -> speeds.count(step, count) }
        for ((mine, theirs) in listOf(pages to other.pages, missing to other.missing, referrers to other.referrers, countries to other.countries)) {
            theirs.forEach { (name, count) -> mine.countName(name, count) }
        }
    }

    companion object {
        /** Whoever asks for thousands of addresses that don't exist must not fill the phone. */
        private const val MAX_NAMES = 300

        private fun <K> MutableMap<K, Long>.count(key: K, by: Long = 1) {
            this[key] = (this[key] ?: 0) + by
        }

        private fun MutableMap<String, Long>.countName(name: String, by: Long = 1) {
            if (name !in this && size >= MAX_NAMES) {
                val rare = entries.sortedByDescending { it.value }.drop(MAX_NAMES / 2).map { it.key }
                keys.removeAll(rare.toSet())
            }
            count(name, by)
        }
    }
}

/** What the app itself needed. */
@Serializable
class Load(
    /** For how long this was watched. */
    var seconds: Double = 0.0,
    /** All of the app, without the cloudflared programs. */
    var cpuMs: Long = 0,
    /** The tunnel for the user's own domain. */
    var tunnelCpuMs: Long = 0,
    /** All cloudflared programs, also those of single websites. */
    var allTunnelsCpuMs: Long = 0,
    var adminCpuMs: Long = 0,
    /** Bytes times seconds, for the average. */
    var memory: Double = 0.0,
    var mostMemory: Long = 0,
    /** Bytes times seconds, and for how many of them the phone said how much it is. Missing in versions up to beta 23. */
    var disk: Double = 0.0,
    var diskSeconds: Double = 0.0,
) : Tally<Load> {
    override fun add(other: Load) {
        seconds += other.seconds
        cpuMs += other.cpuMs
        tunnelCpuMs += other.tunnelCpuMs
        allTunnelsCpuMs += other.allTunnelsCpuMs
        adminCpuMs += other.adminCpuMs
        memory += other.memory
        mostMemory = maxOf(mostMemory, other.mostMemory)
        disk += other.disk
        diskSeconds += other.diskSeconds
    }
}

/** Sorts times into steps that are 19% apart, so a few numbers are enough for "half of them were faster than". */
object Speed {
    fun step(micros: Long): Int = floor(4 * log2(micros.coerceAtLeast(1).toDouble())).toInt()

    /** The time in milliseconds that the given [share] of answers didn't take longer than. Null without answers. */
    fun quantile(speeds: Map<Int, Long>, share: Double): Double? {
        val rank = share * speeds.values.sum()
        if (rank <= 0) return null
        var seen = 0L
        for ((step, count) in speeds.toSortedMap()) {
            seen += count
            // The middle of the step.
            if (seen >= rank) return 2.0.pow((step + 0.5) / 4) / 1000
        }
        return null
    }
}
