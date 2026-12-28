package io.github.lazydroidhost.app.stats

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/** A time to look back at. [id] is its name in the API. */
enum class StatsRange(val id: String) {
    DAY("24h"), WEEK("7d"), MONTH("30d"), YEAR("12m");

    companion object {
        fun of(id: String) = entries.firstOrNull { it.id == id }
    }
}

/** What happened from [start] until the next slice. */
class Slice<T>(val start: Long, val tally: T)

/**
 * Keeps numbers by the hour for two days, by the day for two months, and by the month for a year:
 *
 * ```
 * 2026-12-28.json   one day, and at first also its hours
 * 2026-11.json      one month, made of its days once they are old
 * ```
 *
 * The newest numbers are only in memory until [save].
 */
class History<T : Tally<T>>(
    private val dir: File,
    tally: KSerializer<T>,
    private val empty: () -> T,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val now: () -> Long = System::currentTimeMillis,
) {
    @Serializable
    private class Day<T>(val total: T, val hours: MutableMap<Int, T> = mutableMapOf())

    /** [days] says which days are in it, so none is added twice after a crash. */
    @Serializable
    private class Month<T>(val total: T, val days: MutableSet<Int> = mutableSetOf())

    private val json = Json { ignoreUnknownKeys = true }
    private val dayFormat = Day.serializer(tally)
    private val monthFormat = Month.serializer(tally)

    private var date: LocalDate? = null
    private var today = Day(empty())
    private var changed = false

    /** The day before, which "the last 24 hours" needs again and again. */
    private var before: Pair<LocalDate, Day<T>?>? = null

    /** [change] is called twice: for the hour, and for the day. */
    @Synchronized
    fun record(change: (T) -> Unit) {
        val time = time()
        open(time.toLocalDate())
        change(today.total)
        change(today.hours.getOrPut(time.hour, empty))
        changed = true
    }

    /** From the oldest to the newest, without gaps. The last slice isn't over yet. */
    @Synchronized
    fun read(range: StatsRange): List<Slice<T>> {
        val time = time()
        val day = time.toLocalDate()
        fun start(date: LocalDate) = date.atStartOfDay(time.zone).toInstant().toEpochMilli()
        fun days(count: Long) = (count - 1 downTo 0).map { back ->
            val date = day.minusDays(back)
            slice(start(date), listOfNotNull(day(date)?.total))
        }
        return when (range) {
            StatsRange.DAY -> (23L downTo 0).map { back ->
                val hour = time.truncatedTo(ChronoUnit.HOURS).minusHours(back)
                slice(hour.toInstant().toEpochMilli(), listOfNotNull(day(hour.toLocalDate())?.hours?.get(hour.hour)))
            }
            StatsRange.WEEK -> days(7)
            StatsRange.MONTH -> days(30)
            StatsRange.YEAR -> {
                val dates = dates()
                (11L downTo 0).map { back ->
                    val month = YearMonth.from(day).minusMonths(back)
                    val old = read(File(dir, "$month.json"), monthFormat)
                    val young = dates.filter { YearMonth.from(it) == month && old?.days?.contains(it.dayOfMonth) != true }
                    slice(start(month.atDay(1)), listOfNotNull(old?.total) + young.mapNotNull { day(it)?.total })
                }
            }
        }
    }

    @Synchronized
    fun save() {
        if (!changed) return
        write(File(dir, "$date.json"), json.encodeToString(dayFormat, today))
        changed = false
    }

    @Synchronized
    fun clear() {
        dir.deleteRecursively()
        today = Day(empty())
        date = null
        before = null
        changed = false
    }

    private fun time(): ZonedDateTime = Instant.ofEpochMilli(now()).atZone(zone())

    private fun slice(start: Long, parts: List<T>) = Slice(start, empty().also { sum -> parts.forEach(sum::add) })

    /** Makes [day] the one that is counted. */
    private fun open(day: LocalDate) {
        if (day == date) return
        save()
        date = day
        today = load(day) ?: Day(empty())
        before = null
        tidy(day)
    }

    private fun day(day: LocalDate): Day<T>? = when {
        day == date -> today
        // Also when nothing was counted yet today, for example right after the start.
        day == time().toLocalDate().minusDays(1) -> before?.takeIf { it.first == day }?.second ?: load(day).also { before = day to it }
        else -> load(day)
    }

    private fun load(day: LocalDate) = read(File(dir, "$day.json"), dayFormat)

    private fun dates(): List<LocalDate> =
        (dir.list().orEmpty().mapNotNull { runCatching { LocalDate.parse(it.removeSuffix(".json")) }.getOrNull() } + listOfNotNull(date)).distinct()

    /** Makes old numbers coarser, so they take up little space. */
    private fun tidy(today: LocalDate) {
        for (day in dates()) {
            val age = ChronoUnit.DAYS.between(day, today)
            if (age < DAYS_WITH_HOURS) continue
            val file = File(dir, "$day.json")
            val old = load(day)
            if (age < DAYS_KEPT || old == null) {
                if (old != null && old.hours.isNotEmpty()) write(file, json.encodeToString(dayFormat, Day(old.total)))
                if (old == null) file.delete()
                continue
            }
            val monthFile = File(dir, "${YearMonth.from(day)}.json")
            val month = read(monthFile, monthFormat) ?: Month(empty())
            if (month.days.add(day.dayOfMonth)) month.total.add(old.total)
            if (write(monthFile, json.encodeToString(monthFormat, month))) file.delete()
        }
        val oldest = YearMonth.from(today).minusMonths(11)
        dir.list().orEmpty().forEach { name ->
            val month = runCatching { YearMonth.parse(name.removeSuffix(".json")) }.getOrNull()
            if (month != null && month < oldest) File(dir, name).delete()
        }
    }

    private fun <V> read(file: File, format: KSerializer<V>): V? =
        if (!file.isFile) null else runCatching { json.decodeFromString(format, file.readText()) }.getOrNull()

    /** Numbers aren't worth stopping anything for, if this fails. */
    private fun write(file: File, text: String): Boolean = runCatching {
        dir.mkdirs()
        val temp = File(file.path + ".tmp")
        temp.writeText(text)
        temp.renameTo(file)
    }.getOrDefault(false)

    private companion object {
        const val DAYS_WITH_HOURS = 2

        /** Longer than the longest range that shows single days. */
        const val DAYS_KEPT = 62
    }
}
