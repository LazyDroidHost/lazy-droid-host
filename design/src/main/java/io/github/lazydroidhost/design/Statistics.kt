package io.github.lazydroidhost.design

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// The numbers as the cards show them. Each app fills them in from its own source. Times are in milliseconds since 1970.

/** [errors] are answers with a status from 400 on. Half of the answers were faster than [medianMs], and 95% faster than [slowMs]. */
class Numbers(
    val requests: Long = 0, val visitors: Long = 0, val views: Long = 0, val bytes: Long = 0, val bots: Long = 0, val errors: Long = 0,
    val medianMs: Double? = null, val slowMs: Double? = null,
)

class Point(val time: Long, val requests: Long, val visitors: Long, val views: Long, val bytes: Long)

class Counted(val name: String, val count: Long)

/** [place] is where the website stands in the list, which decides about its color. */
class SiteNumbers(val id: String, val name: String, val place: Int, val total: Numbers)

/** What the app needed. Null while it was off. */
class Load(val time: Long, val cpuPercent: Double?, val memoryBytes: Long?, val diskBytes: Long? = null)

/** Of all websites, or of one. Then, [sites] and [load] are empty. */
class Stats(
    val total: Numbers, val series: List<Point>, val pages: List<Counted>, val missing: List<Counted>, val referrers: List<Counted>, val countries: List<Counted>,
    /** How often each HTTP status was the answer. */
    val statuses: List<Counted>,
    val sites: List<SiteNumbers>, val load: List<Load>,
)

/** What LazyDroidHost needs right now, and what the phone has. A total of 0 means that nobody knows. */
class Usage(
    val cpuPercent: Double, val memoryBytes: Long, val diskBytes: Long, val cores: Int = 0,
    val phoneMemoryBytes: Long = 0, val phoneFreeMemoryBytes: Long = 0, val phoneDiskBytes: Long = 0, val phoneFreeDiskBytes: Long = 0,
    val shares: List<Share> = emptyList(),
)

/** Who needs a part of it. [place] is that of a website, and null for everything else. */
class Share(val name: String, val place: Int?, val cpuPercent: Double?, val memoryBytes: Long?, val diskBytes: Long?)

private enum class Metric(val title: String, val symbol: Symbol) {
    VISITORS("Visitors", Symbol.PEOPLE), VIEWS("Page views", Symbol.PAGE), REQUESTS("Requests", Symbol.REQUESTS), BYTES("Data sent", Symbol.DOWNLOAD);

    fun of(total: Numbers) = when (this) {
        VISITORS -> total.visitors
        VIEWS -> total.views
        REQUESTS -> total.requests
        BYTES -> total.bytes
    }

    fun of(point: Point) = when (this) {
        VISITORS -> point.visitors
        VIEWS -> point.views
        REQUESTS -> point.requests
        BYTES -> point.bytes
    }

    fun write(value: Long) = if (this == BYTES) bytes(value) else count(value)
}

@Composable
fun RangeChoice(range: Range, choose: (Range) -> Unit) = Box(Modifier.wholeWidth()) { Segments(Range.entries.map { it to it.title }, range, onSelect = choose) }

/** What visitors did. Each number is also the button that shows it in the chart. */
@Composable
fun TrafficCard(stats: Stats, range: Range) = Section("Traffic", Symbol.STATISTICS) {
    var metric by rememberSaveable { mutableStateOf(Metric.VISITORS) }
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (pair in Metric.entries.chunked(2)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (one in pair) Tile(one, one.write(one.of(stats.total)), one == metric, Modifier.weight(1f)) { metric = one }
        }
    }
    TimeChart(
        metric.title,
        stats.series.map { Moment(range.nameOf(it.time, long = true), range.nameOf(it.time, long = false), metric.of(it).toDouble()) },
        whole = true,
    ) { metric.write(it.toLong()) }
    if (stats.total.bots > 0) Muted("${many(stats.total.bots, "request")} came from bots. Visitors and page views are without them.")
}

@Composable
private fun Tile(metric: Metric, number: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier.selectable(selected, role = Role.RadioButton, onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = if (selected) scheme.primaryContainer else scheme.surfaceContainerLow,
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SymbolIcon(metric.symbol, Modifier.symbolSize(22.dp), tint = if (selected) scheme.onPrimaryContainer else scheme.primary)
            Column {
                Text(number, style = NumberStyle, maxLines = 1)
                FittingText(metric.title, androidx.compose.ui.unit.TextUnit(13f, androidx.compose.ui.unit.TextUnitType.Sp))
            }
        }
    }
}

/** Which website people looked at. */
@Composable
fun SitesCard(sites: List<SiteNumbers>, open: (String) -> Unit) = Section("By website", Symbol.WEBSITE) {
    // The ones without a color of their own share a part of the ring.
    val (named, others) = sites.partition { it.place < palette.series.size }
    val parts = named.map { Part(siteColor(it.place), it.total.views.toDouble()) } + Part(palette.rest, others.sumOf { it.total.views }.toDouble())
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Donut(parts, count(sites.sumOf { it.total.views }), "page views")
        Column(Modifier.weight(1f)) {
            for (site in sites) Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClickLabel = "Open", role = Role.Button) { open(site.id) }.heightIn(min = 36.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Swatch(siteColor(site.place))
                Text(site.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(count(site.total.views), style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"))
            }
        }
    }
}

@Composable
private fun Swatch(color: Color) = Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(color))

/** How the requests ended, by the numbers of [Stats.statuses]. */
internal class Answers(total: Numbers, statuses: List<Counted>) {
    val missing = statuses.filter { it.name == "404" || it.name == "410" }.sumOf { it.count }.coerceAtMost(total.errors)
    val failed = total.errors - missing
    val worked = (total.requests - total.errors).coerceAtLeast(0)
    val codes = statuses.filter { it.name >= "400" }.joinToString { "${it.name}: ${count(it.count)}" }
}

@Composable
fun AnswersCard(stats: Stats) = Section("Answers", Symbol.REQUESTS, many(stats.total.requests, "request")) {
    val answers = Answers(stats.total, stats.statuses)
    val error = MaterialTheme.colorScheme.error
    SplitBar(listOf(Part(palette.good, answers.worked.toDouble()), Part(palette.warn, answers.missing.toDouble()), Part(error, answers.failed.toDouble())))
    Answer("Worked", Symbol.GOOD, palette.good, answers.worked)
    Answer("Page not found", Symbol.WARNING, palette.warn, answers.missing)
    Answer("Failed", Symbol.FAILED, error, answers.failed)
    if (answers.codes.isNotEmpty()) Muted("By code: ${answers.codes}")
    HorizontalDivider()
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Speed(millis(stats.total.medianMs), "typical answer", Modifier.weight(1f))
        Speed(millis(stats.total.slowMs), "only 1 in 20 took longer", Modifier.weight(1f))
    }
}

@Composable
private fun Answer(name: String, symbol: Symbol, color: Color, number: Long) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    SymbolIcon(symbol, Modifier.symbolSize(20.dp), tint = color)
    Text(name, Modifier.weight(1f))
    Text(count(number), style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"))
}

@Composable
private fun Speed(number: String, detail: String, modifier: Modifier) = Row(modifier.inset().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    SymbolIcon(Symbol.SPEED, Modifier.symbolSize(20.dp), tint = MaterialTheme.colorScheme.primary)
    Column {
        Text(number, style = NumberStyle)
        Muted(detail)
    }
}

/** The most frequent ones, longest first. */
@Composable
fun RankCard(title: String, symbol: Symbol, detail: String, entries: List<Counted>, name: (String) -> String = { it }) {
    if (entries.isEmpty()) return
    var all by rememberSaveable { mutableStateOf(false) }
    Section(title, symbol) {
        Muted(detail)
        val most = entries.maxOf { it.count }.coerceAtLeast(1)
        for (entry in if (all) entries else entries.take(5)) Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            NumberRow(name(entry.name), count(entry.count), null)
            RankBar(entry.count.toDouble() / most)
        }
        if (entries.size > 5) TextButton(onClick = { all = !all }) { Text(if (all) "Show less" else "Show ${entries.size - 5} more") }
    }
}

/** What visitors opened, and where they came from. */
@Composable
fun VisitorCards(stats: Stats, one: Boolean) {
    if (one) {
        RankCard("Pages", Symbol.PAGE, "Opened most often", stats.pages)
        RankCard("Not found", Symbol.WARNING, "People asked for these, but they don't exist", stats.missing)
    }
    RankCard("Links from", Symbol.LINK, "Websites that led people here", stats.referrers)
    RankCard("Countries", Symbol.COUNTRY, "Known only for visits through Cloudflare", stats.countries) { code -> listOfNotNull(flag(code), countryName(code)).joinToString("  ") }
}

/** The phone as rings: how much of it is in use, by everything on it. */
@Composable
fun PhoneGauges(usage: Usage, asleep: Boolean = false, battery: Double? = null, batteryDetail: String = "Battery") = Row(
    Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp),
) {
    val size = if (battery == null) 68.dp else 56.dp
    val memory = usage.phoneMemoryBytes - usage.phoneFreeMemoryBytes
    val disk = usage.phoneDiskBytes - usage.phoneFreeDiskBytes
    if (battery != null) Gauge(Symbol.BATTERY, battery / 100, percent(battery), batteryDetail, Modifier.weight(1f), asleep, size)
    Gauge(Symbol.PROCESSOR, usage.cpuPercent / 100, percent(usage.cpuPercent), "Processor", Modifier.weight(1f), asleep, size)
    if (usage.phoneMemoryBytes > 0) Gauge(Symbol.MEMORY, memory.toDouble() / usage.phoneMemoryBytes, bytes(memory), "of ${bytes(usage.phoneMemoryBytes)}", Modifier.weight(1f), asleep, size)
    if (usage.phoneDiskBytes > 0) Gauge(Symbol.STORAGE, disk.toDouble() / usage.phoneDiskBytes, bytes(disk), "of ${bytes(usage.phoneDiskBytes)}", Modifier.weight(1f), asleep, size)
}

/** What LazyDroidHost needs, next to all the rest of the phone. */
@Composable
fun UsageCard(usage: Usage) = Section("Right now", Symbol.PHONE) {
    NumberRow("Processor", percent(usage.cpuPercent), if (usage.cores > 0) "Of all ${usage.cores} cores of the phone" else null)
    Need(Symbol.MEMORY, "Memory", usage.memoryBytes, usage.phoneMemoryBytes, usage.phoneFreeMemoryBytes)
    Need(Symbol.STORAGE, "Storage", usage.diskBytes, usage.phoneDiskBytes, usage.phoneFreeDiskBytes)
    if (usage.phoneMemoryBytes > 0) FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        for ((color, name) in listOf(palette.series[0] to "LazyDroidHost", palette.rest to "Other apps", palette.track to "Free")) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Swatch(color)
                Muted(name)
            }
        }
    }
}

@Composable
private fun Need(symbol: Symbol, name: String, app: Long, phone: Long, free: Long) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SymbolIcon(symbol, Modifier.symbolSize(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(name, Modifier.weight(1f))
        Muted(if (phone > 0) "${bytes(app)} of ${bytes(phone)}" else bytes(app))
    }
    if (phone > 0) SplitBar(listOf(Part(palette.series[0], app.toDouble()), Part(palette.rest, (phone - free - app).coerceAtLeast(0).toDouble())), phone.toDouble())
}

/** Which website needs how much of the storage, and what else is known about each. */
@Composable
fun SharesCard(shares: List<Share>) {
    if (shares.isEmpty()) return
    Section("Who needs it", Symbol.STORAGE, "Storage") {
        val color = @Composable { share: Share -> share.place?.let { siteColor(it) } ?: palette.rest }
        SplitBar(shares.map { Part(color(it), (it.diskBytes ?: 0).toDouble()) })
        for (share in shares) NumberRow(
            share.name, share.diskBytes?.let(::bytes) ?: "\u2013",
            listOfNotNull(share.cpuPercent?.let { "${percent(it)} processor" }, share.memoryBytes?.let { "${bytes(it)} memory" }).joinToString().ifEmpty { null },
            color = color(share),
        )
        Muted(
            "One program serves all websites. Its memory, and the work that can't be told apart, is under \"Shared by all\". " +
                "A website only has memory of its own for its temporary address, or if it has a program.",
        )
    }
}

/** What [LoadCard] can show. */
private enum class Curve(val title: String, val of: (Load) -> Double?, val format: (Double) -> String) {
    PROCESSOR("Processor", { it.cpuPercent }, { percent(it) }),
    MEMORY("Memory", { it.memoryBytes?.toDouble() }, { bytes(it.toLong()) }),
    STORAGE("Storage", { it.diskBytes?.toDouble() }, { bytes(it.toLong()) }),
}

@Composable
fun LoadCard(load: List<Load>, range: Range) {
    if (load.isEmpty()) return
    var chosen by rememberSaveable { mutableStateOf(Curve.PROCESSOR) }
    // An older LazyDroidHost doesn't keep the storage.
    val curves = Curve.entries.filter { one -> one != Curve.STORAGE || load.any { it.diskBytes != null } }
    val curve = chosen.takeIf { it in curves } ?: Curve.PROCESSOR
    Section("LazyDroidHost over time", Symbol.TIME) {
        Segments(curves.map { it to it.title }, curve, inset = true) { chosen = it }
        TimeChart(
            curve.title,
            load.map { Moment(range.nameOf(it.time, long = true), range.nameOf(it.time, long = false), curve.of(it)) },
            whole = false, line = true, format = curve.format,
        )
    }
}
