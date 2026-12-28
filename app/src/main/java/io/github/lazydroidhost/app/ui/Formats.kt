package io.github.lazydroidhost.app.ui

import io.github.lazydroidhost.app.logs.LogEntry
import io.github.lazydroidhost.app.logs.LoggedRequest
import io.github.lazydroidhost.app.stats.StatsRange
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToLong

// Numbers and times as people read them. The app is in English, so none of this follows the phone's language.

/** 1,284 or 12.9K. */
internal fun count(value: Long): String = when {
    value < 10_000 -> "%,d".format(Locale.US, value)
    value < 1_000_000 -> short(value / 1e3) + "K"
    else -> short(value / 1e6) + "M"
}

/** 850 B, 12 kB, 3.4 MB. In steps of 1000, as Android counts. */
internal fun bytes(value: Long): String = when {
    value < 1_000 -> "$value B"
    value < 1_000_000 -> short(value / 1e3) + " kB"
    value < 1_000_000_000 -> short(value / 1e6) + " MB"
    else -> short(value / 1e9) + " GB"
}

internal fun percent(value: Double): String = when {
    value <= 0 -> "0%"
    value < 0.1 -> "<0.1%"
    value < 10 -> short(value) + "%"
    else -> "${value.roundToLong()}%"
}

internal fun millis(value: Double?): String = when {
    value == null -> "\u2013"
    value < 1 -> "<1 ms"
    value < 1_000 -> "${value.roundToLong()} ms"
    else -> "%.1f s".format(Locale.US, value / 1_000)
}

/** One decimal, unless there are enough digits without it. */
private fun short(value: Double) = if (value < 99.95) "%.1f".format(Locale.US, value).removeSuffix(".0") else "${value.roundToLong()}"

/** "1 visitor", "1,284 visitors" */
internal fun many(value: Long, one: String) = "${count(value)} $one" + if (value == 1L) "" else "s"

/** The end of an axis for numbers up to [largest]: 1, 2 or 5 with zeros, so that half of it is a plain number too. */
internal fun axisEnd(largest: Double, whole: Boolean): Double {
    if (largest <= 0) return if (whole) 2.0 else 1.0
    val unit = 10.0.pow(floor(log10(largest)))
    val end = listOf(1.0, 2.0, 5.0, 10.0).first { it * unit >= largest * 0.999999 } * unit
    return if (whole) maxOf(2.0, ceil(end / 2) * 2) else end
}

/** What a column of a chart stands for. [long] names it completely, the short form fits under it. */
internal fun sliceName(range: StatsRange, start: Long, long: Boolean, zone: ZoneId = ZoneId.systemDefault()): String {
    val pattern = when (range) {
        StatsRange.DAY -> if (long) "EEE, HH:mm" else "HH:mm"
        StatsRange.WEEK -> if (long) "EEE, MMM d" else "EEE"
        StatsRange.MONTH -> if (long) "EEE, MMM d" else "MMM d"
        StatsRange.YEAR -> if (long) "MMMM yyyy" else "MMM"
    }
    return DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH).format(Instant.ofEpochMilli(start).atZone(zone))
}

internal fun rangeName(range: StatsRange) = when (range) {
    StatsRange.DAY -> "24 hours"
    StatsRange.WEEK -> "7 days"
    StatsRange.MONTH -> "30 days"
    StatsRange.YEAR -> "12 months"
}

internal fun countryName(code: String): String = Locale.Builder().setRegion(code).build().getDisplayCountry(Locale.ENGLISH).ifEmpty { code }

// Logs

private fun format(pattern: String, time: Long, zone: ZoneId) = DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH).format(Instant.ofEpochMilli(time).atZone(zone))

internal fun dayOf(time: Long, zone: ZoneId = ZoneId.systemDefault()): LocalDate = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()

internal fun dayName(day: LocalDate, today: LocalDate): String = when (day) {
    today -> "Today"
    today.minusDays(1) -> "Yesterday"
    else -> DateTimeFormatter.ofPattern("EEEE, MMM d", Locale.ENGLISH).format(day)
}

internal fun clock(time: Long, zone: ZoneId = ZoneId.systemDefault()): String = format("HH:mm:ss", time, zone)

/** Everything about a request but its path and status. */
internal fun details(request: LoggedRequest): String = listOfNotNull(
    request.method, bytes(request.bytes), millis(request.ms), request.country?.let(::countryName), "bot".takeIf { request.bot },
).joinToString(", ")

/** One entry in a text file. */
internal fun line(entry: LogEntry, zone: ZoneId): String = format("yyyy-MM-dd HH:mm:ss", entry.time, zone) + "  " + when (val request = entry.request) {
    null -> (if (entry.error) "PROBLEM  " else "") + entry.text.replace("\n", "\n    ")
    else -> "${request.status}  ${request.method} ${request.path}  " +
        listOfNotNull(bytes(request.bytes), millis(request.ms), request.country, "bot".takeIf { request.bot }).joinToString("  ")
}
