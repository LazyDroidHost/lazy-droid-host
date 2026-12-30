package io.github.lazydroidhost.app.stats

import kotlinx.serialization.Serializable

// The numbers as the screens show them and as the API answers them. Documented in docs/API.md, so fields are only added.

/** One website, or all of them if [site] is null. Times are in milliseconds since 1970. */
@Serializable
data class StatsJson(
    val site: String?,
    /** 24h, 7d, 30d or 12m */
    val range: String,
    /** Whether new numbers are being added. */
    val collecting: Boolean,
    val total: NumbersJson,
    val series: List<PointJson>,
    val pages: List<CountJson>,
    val missing: List<CountJson>,
    val referrers: List<CountJson>,
    val countries: List<CountJson>,
    /** How often each HTTP status was the answer. */
    val statuses: List<CountJson>,
    /** With all websites: each of them for itself. */
    val sites: List<SiteNumbersJson> = emptyList(),
    /** With all websites: what the whole app needed. */
    val load: List<LoadJson> = emptyList(),
)

@Serializable
data class NumbersJson(
    val requests: Long,
    val visitors: Long,
    /** Pages that people opened. */
    val views: Long,
    val bytes: Long,
    /** Requests by bots, as far as they say so. */
    val bots: Long,
    /** Answers with a status from 400 on. */
    val errors: Long,
    /** Half of the answers were faster than this. Null without answers. */
    val medianMs: Double?,
    /** 95% of the answers were faster than this. */
    val slowMs: Double?,
    /** Time of the processor, as far as it can be told apart by website, with the tunnel of a temporary address. */
    val cpuMs: Long,
)

@Serializable
data class PointJson(val time: Long, val requests: Long, val visitors: Long, val views: Long, val bytes: Long, val errors: Long, val cpuMs: Long)

@Serializable
data class CountJson(val name: String, val count: Long)

@Serializable
data class SiteNumbersJson(val id: String, val name: String, val total: NumbersJson)

@Serializable
data class LoadJson(
    val time: Long,
    /** Of all the phone's processor cores together. Null while the server was off. */
    val cpuPercent: Double?,
    /** On average. */
    val memoryBytes: Long?,
    val mostMemoryBytes: Long?,
    /** On average. Null as well for the time before the app kept it. */
    val diskBytes: Long? = null,
)

/** What the app needs right now. */
@Serializable
data class UsageJson(
    /** Of all the phone's processor cores together. */
    val cpuPercent: Double,
    val memoryBytes: Long,
    /** The app, its websites and its other files. */
    val diskBytes: Long,
    val cores: Int,
    val phoneMemoryBytes: Long,
    val phoneFreeMemoryBytes: Long,
    val phoneDiskBytes: Long,
    val phoneFreeDiskBytes: Long,
    val parts: List<PartJson>,
)

/** A share of [UsageJson]. What is null can't be measured for this part alone; it's in the part "shared". */
@Serializable
data class PartJson(
    /** site, domain, admin or shared */
    val kind: String,
    /** The ID of the website. */
    val site: String? = null,
    val cpuPercent: Double? = null,
    /** For a website, only that of its temporary address and its program. */
    val memoryBytes: Long? = null,
    val diskBytes: Long? = null,
)

internal const val LONGEST_LIST = 20

internal fun Map<String, Long>.top(count: Int = LONGEST_LIST): List<CountJson> =
    entries.sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key }).take(count).map { CountJson(it.key, it.value) }

internal fun Traffic.numbers() = NumbersJson(
    requests = requests,
    visitors = visitors.count(),
    views = views,
    bytes = bytes,
    bots = bots,
    errors = errors(),
    medianMs = Speed.quantile(speeds, 0.5),
    slowMs = Speed.quantile(speeds, 0.95),
    cpuMs = cpuMs + tunnelCpuMs,
)

private fun Traffic.errors() = statuses.entries.sumOf { (status, count) -> if (status >= 400) count else 0 }

internal fun Slice<Traffic>.point() = tally.run { PointJson(start, requests, visitors.count(), views, bytes, errors(), cpuMs + tunnelCpuMs) }

internal fun Slice<Load>.json(cores: Int) = tally.run {
    if (seconds <= 0) LoadJson(start, null, null, null)
    else LoadJson(start, percent(cpuMs + allTunnelsCpuMs, seconds, cores), (memory / seconds).toLong(), mostMemory, if (diskSeconds > 0) (disk / diskSeconds).toLong() else null)
}

internal fun percent(cpuMs: Long, seconds: Double, cores: Int) = (cpuMs / (seconds * 10 * cores)).coerceIn(0.0, 100.0)
