package io.github.lazydroidhost.design

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToLong

// Numbers as people read them. The apps are in English, so none of this follows the device's language.

/** 1,284 or 12.9K. */
fun count(value: Long): String = when {
    value < 10_000 -> "%,d".format(Locale.US, value)
    value < 1_000_000 -> short(value / 1e3) + "K"
    else -> short(value / 1e6) + "M"
}

/** 850 B, 12 kB, 3.4 MB. In steps of 1000, as Android counts. */
fun bytes(value: Long): String = when {
    value < 1_000 -> "$value B"
    value < 1_000_000 -> short(value / 1e3) + " kB"
    value < 1_000_000_000 -> short(value / 1e6) + " MB"
    else -> short(value / 1e9) + " GB"
}

fun percent(value: Double): String = when {
    value <= 0 -> "0%"
    value < 0.1 -> "<0.1%"
    value < 10 -> short(value) + "%"
    else -> "${value.roundToLong()}%"
}

fun millis(value: Double?): String = when {
    value == null -> "\u2013"
    value < 1 -> "<1 ms"
    value < 1_000 -> "${value.roundToLong()} ms"
    else -> "%.1f s".format(Locale.US, value / 1_000)
}

/** One decimal, unless there are enough digits without it. */
private fun short(value: Double) = if (value < 99.95) "%.1f".format(Locale.US, value).removeSuffix(".0") else "${value.roundToLong()}"

/** "1 visitor", "1,284 visitors" */
fun many(value: Long, one: String): String = "${count(value)} $one" + if (value == 1L) "" else "s"

/** The code comes from outside. One that isn't a country stays as it is. */
fun countryName(code: String): String =
    runCatching { Locale.Builder().setRegion(code).build().getDisplayCountry(Locale.ENGLISH) }.getOrNull().orEmpty().ifEmpty { code }

/** The flag, for a code that is a country. Android makes it out of two special letters. */
fun flag(code: String): String? =
    if (code.length == 2 && code.all { it in 'A'..'Z' } && countryName(code) != code) code.map { String(Character.toChars(0x1F1E6 + (it - 'A'))) }.joinToString("") else null

/** The end of an axis for numbers up to [largest]: a plain number, and so is half of it. */
fun axisEnd(largest: Double, whole: Boolean): Double {
    if (largest <= 0) return if (whole) 2.0 else 1.0
    val unit = 10.0.pow(floor(log10(largest)))
    val steps = if (unit < 1) listOf(1.0, 2.0, 5.0, 10.0) else listOf(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 8.0, 10.0)
    val end = steps.first { it * unit >= largest * 0.999999 } * unit
    return if (whole) maxOf(2.0, ceil(end / 2) * 2) else end
}

/** What the statistics can go back to. The [id] is that of the API. */
enum class Range(val id: String, val title: String, private val long: String, private val short: String) {
    DAY("24h", "24 hours", "EEE, HH:mm", "HH:mm"),
    WEEK("7d", "7 days", "EEE, MMM d", "EEE"),
    MONTH("30d", "30 days", "EEE, MMM d", "MMM d"),
    YEAR("12m", "12 months", "MMMM yyyy", "MMM");

    /** What a column that starts at [time] stands for. [long] names it completely, the short form fits under it. */
    fun nameOf(time: Long, long: Boolean, zone: ZoneId = ZoneId.systemDefault()): String =
        DateTimeFormatter.ofPattern(if (long) this.long else short, Locale.ENGLISH).format(Instant.ofEpochMilli(time).atZone(zone))

    companion object {
        fun of(id: String): Range? = entries.firstOrNull { it.id == id }
    }
}
