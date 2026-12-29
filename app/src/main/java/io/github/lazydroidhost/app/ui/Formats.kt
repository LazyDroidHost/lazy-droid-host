package io.github.lazydroidhost.app.ui

import io.github.lazydroidhost.app.logs.LogEntry
import io.github.lazydroidhost.app.logs.LoggedRequest
import io.github.lazydroidhost.design.bytes
import io.github.lazydroidhost.design.countryName
import io.github.lazydroidhost.design.millis
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// Logs, as people read them. The app is in English, so none of this follows the phone's language.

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
