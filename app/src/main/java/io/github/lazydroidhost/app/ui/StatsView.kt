package io.github.lazydroidhost.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.lazydroidhost.app.HostApp
import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.stats.CountJson
import io.github.lazydroidhost.app.stats.StatsJson
import io.github.lazydroidhost.app.stats.StatsRange
import io.github.lazydroidhost.app.stats.UsageJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What [load] says, again every few seconds while the screen is open. Null until the first time. Keeps the last answer while [key] changes. */
@Composable
internal fun <T : Any> rememberFresh(vararg key: Any?, load: () -> T?): T? {
    val owner = LocalLifecycleOwner.current
    var value by remember { mutableStateOf<T?>(null) }
    LaunchedEffect(owner, *key) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                withContext(Dispatchers.IO) { runCatching(load).getOrNull() }?.let { value = it }
                delay(5_000)
            }
        }
    }
    return value
}

private enum class Metric(val title: String) { VISITORS("Visitors"), VIEWS("Page views"), REQUESTS("Requests"), BYTES("Data sent") }

/** The numbers of one website, or of all if [site] is null. [open] leads to one website. */
@Composable
internal fun StatsView(app: HostApp, settings: HostSettings, site: String?, open: (String) -> Unit = {}) {
    val scope = rememberCoroutineScope()
    var range by rememberSaveable { mutableStateOf(StatsRange.DAY) }
    var cleared by remember { mutableIntStateOf(0) }
    val stats = rememberFresh(site, range, cleared) { app.statistics.report(site, range) }
    val usage = rememberFresh { app.usage() }

    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (one in StatsRange.entries) FilterChip(selected = one == range, onClick = { range = one }, label = { Text(rangeName(one)) })
    }
    if (!settings.statistics) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Statistics are off", style = MaterialTheme.typography.titleLarge)
                Muted("Nothing new is counted. The numbers from before are still here.")
                Button(onClick = { app.settings.update { it.copy(statistics = true) } }) { Text("Switch on") }
            }
        }
    }
    if (stats == null) return Muted("Adding up\u2026")

    // The old numbers stay until the new ones are there, only paler.
    val shown = StatsRange.of(stats.range) ?: range
    Column(Modifier.alpha(if (shown == range) 1f else 0.5f), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        TrafficCard(stats, shown)
        if (site == null && stats.sites.size > 1) SitesCard(stats, open)
        AnswersCard(stats)
        if (site != null) {
            TopCard("Pages", "Opened most often", stats.pages)
            TopCard("Not found", "People asked for these, but they don't exist", stats.missing)
        }
        TopCard("Links from", "Websites that led people here", stats.referrers)
        TopCard("Countries", "Known only for visits through Cloudflare", stats.countries) { countryName(it) }
        if (site == null) {
            usage?.let { UsageCard(it, settings) }
            LoadCard(stats, shown)
        } else {
            usage?.let { SiteUsageCard(it, site, stats) }
        }
    }
    Clear(settings, site) {
        scope.launch {
            withContext(Dispatchers.IO) { app.statistics.clear(site) }
            cleared++
        }
    }
}

@Composable
private fun TrafficCard(stats: StatsJson, range: StatsRange) {
    var metric by rememberSaveable { mutableStateOf(Metric.VISITORS) }
    val total = stats.total
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Traffic", style = MaterialTheme.typography.titleLarge)
            // Each number is also the button that shows it in the chart.
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (pair in Metric.entries.chunked(2)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (one in pair) Tile(
                        one.title,
                        when (one) {
                            Metric.VISITORS -> count(total.visitors)
                            Metric.VIEWS -> count(total.views)
                            Metric.REQUESTS -> count(total.requests)
                            Metric.BYTES -> bytes(total.bytes)
                        },
                        selected = one == metric,
                        Modifier.weight(1f),
                    ) { metric = one }
                }
            }
            ColumnChart(
                metric.title,
                stats.series.map { point ->
                    val value = when (metric) {
                        Metric.VISITORS -> point.visitors
                        Metric.VIEWS -> point.views
                        Metric.REQUESTS -> point.requests
                        Metric.BYTES -> point.bytes
                    }
                    Bar(sliceName(range, point.time, long = true), sliceName(range, point.time, long = false), value.toDouble())
                },
                whole = true,
            ) { if (metric == Metric.BYTES) bytes(it.toLong()) else count(it.toLong()) }
            if (total.bots > 0) Muted("${many(total.bots, "request")} came from bots. Visitors and page views are without them.")
        }
    }
}

@Composable
private fun Tile(name: String, number: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        modifier.selectable(selected, role = Role.RadioButton, onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(name, style = MaterialTheme.typography.bodyMedium)
            Text(number, style = MaterialTheme.typography.headlineSmall)
        }
    }
}

@Composable
private fun SitesCard(stats: StatsJson, open: (String) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("By website", style = MaterialTheme.typography.titleLarge)
            for (site in stats.sites) {
                HorizontalDivider()
                NumberRow(
                    site.name, many(site.total.visitors, "visitor"),
                    "${many(site.total.views, "page view")}, ${many(site.total.requests, "request")}, ${bytes(site.total.bytes)}",
                    Modifier.clickable { open(site.id) }.padding(vertical = 12.dp),
                    link = true,
                )
            }
        }
    }
}

@Composable
private fun AnswersCard(stats: StatsJson) {
    val total = stats.total
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Speed and errors", style = MaterialTheme.typography.titleLarge)
            NumberRow("Typical answer", millis(total.medianMs), "Half of them were faster")
            NumberRow("Slow answer", millis(total.slowMs), "Only 1 in 20 took longer")
            NumberRow(
                "Errors", count(total.errors),
                stats.statuses.filter { it.name >= "400" }.joinToString { "${it.name}: ${count(it.count)}" }.ifEmpty { null },
            )
        }
    }
}

@Composable
private fun TopCard(title: String, detail: String, entries: List<CountJson>, name: (String) -> String = { it }) {
    if (entries.isEmpty()) return
    var all by rememberSaveable { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Muted(detail)
            }
            for (entry in if (all) entries else entries.take(5)) NumberRow(name(entry.name), count(entry.count), null)
            if (entries.size > 5) TextButton(onClick = { all = !all }) { Text(if (all) "Show less" else "Show ${entries.size - 5} more") }
        }
    }
}

private class Share(val name: String, val cpu: Double?, val memory: Long?, val disk: Long?)

/** What the app needs right now, and who needs it. */
@Composable
private fun UsageCard(usage: UsageJson, settings: HostSettings) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Right now", style = MaterialTheme.typography.titleLarge)
            NumberRow("Processor", percent(usage.cpuPercent), "Of all ${usage.cores} cores of this phone")
            NumberRow("Memory", bytes(usage.memoryBytes), "This phone has ${bytes(usage.phoneMemoryBytes)}, ${bytes(usage.phoneFreeMemoryBytes)} free")
            NumberRow("Storage", bytes(usage.diskBytes), "This phone has ${bytes(usage.phoneDiskBytes)}, ${bytes(usage.phoneFreeDiskBytes)} free")
            HorizontalDivider()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Who needs it", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Muted("Processor")
            }
            val shares = usage.parts.map { part ->
                val name = when (part.kind) {
                    "site" -> settings.site(part.site.orEmpty())?.name ?: "Website"
                    "domain" -> "Tunnel of your own domain"
                    "admin" -> "Admin page"
                    else -> "Shared by all"
                }
                Share(name, part.cpuPercent, part.memoryBytes, part.diskBytes)
            }
            for (share in shares) NumberRow(
                share.name, share.cpu?.let(::percent) ?: "\u2013",
                listOfNotNull(share.memory?.let { "${bytes(it)} memory" }, share.disk?.let { "${bytes(it)} storage" }).joinToString().ifEmpty { null },
            )
            Muted(
                "One program serves all websites. Its memory, and the work that can't be told apart, is under \"Shared by all\". " +
                    "A website only has memory of its own for its temporary address, or if it has a program.",
            )
        }
    }
}

@Composable
private fun SiteUsageCard(usage: UsageJson, site: String, stats: StatsJson) {
    val part = usage.parts.firstOrNull { it.kind == "site" && it.site == site } ?: return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("What it needs", style = MaterialTheme.typography.titleLarge)
            NumberRow("Processor", percent(part.cpuPercent ?: 0.0), "Right now. In the time above: ${millis(stats.total.cpuMs.toDouble())} in total")
            part.memoryBytes?.let { NumberRow("Memory", bytes(it), "For its temporary address and program") }
            NumberRow("Storage", bytes(part.diskBytes ?: 0), "All versions on this phone")
        }
    }
}

@Composable
private fun LoadCard(stats: StatsJson, range: StatsRange) {
    var memory by rememberSaveable { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("The app over time", style = MaterialTheme.typography.titleLarge)
            Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !memory, onClick = { memory = false }, label = { Text("Processor") })
                FilterChip(selected = memory, onClick = { memory = true }, label = { Text("Memory") })
            }
            ColumnChart(
                if (memory) "Memory" else "Processor",
                stats.load.map {
                    Bar(
                        sliceName(range, it.time, long = true), sliceName(range, it.time, long = false),
                        if (memory) it.memoryBytes?.toDouble() else it.cpuPercent,
                    )
                },
                whole = false,
            ) { if (memory) bytes(it.toLong()) else percent(it) }
        }
    }
}

@Composable
private fun Clear(settings: HostSettings, site: String?, clear: () -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    Muted("Counted on this phone, while the server runs. No addresses of visitors are stored.")
    TextButton(onClick = { asking = true }) { Text("Start from zero", color = MaterialTheme.colorScheme.error) }
    if (!asking) return
    AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("Delete these numbers?") },
        text = { Text(if (site == null) "Those of all websites and of the app, for the whole time." else "Those of ${settings.site(site)?.name ?: "this website"}, for the whole time.") },
        confirmButton = { TextButton(onClick = { asking = false; clear() }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } },
    )
}
