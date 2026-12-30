package io.github.lazydroidhost.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.lazydroidhost.app.HostApp
import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.stats.CountJson
import io.github.lazydroidhost.app.stats.NumbersJson
import io.github.lazydroidhost.app.stats.StatsJson
import io.github.lazydroidhost.app.stats.StatsRange
import io.github.lazydroidhost.app.stats.UsageJson
import io.github.lazydroidhost.design.AnswersCard
import io.github.lazydroidhost.design.Counted
import io.github.lazydroidhost.design.LoadCard
import io.github.lazydroidhost.design.Muted
import io.github.lazydroidhost.design.NumberRow
import io.github.lazydroidhost.design.Numbers
import io.github.lazydroidhost.design.Range
import io.github.lazydroidhost.design.RangeChoice
import io.github.lazydroidhost.design.Section
import io.github.lazydroidhost.design.Share
import io.github.lazydroidhost.design.SharesCard
import io.github.lazydroidhost.design.SiteNumbers
import io.github.lazydroidhost.design.SitesCard
import io.github.lazydroidhost.design.Stats
import io.github.lazydroidhost.design.Symbol
import io.github.lazydroidhost.design.SymbolButton
import io.github.lazydroidhost.design.TrafficCard
import io.github.lazydroidhost.design.Usage
import io.github.lazydroidhost.design.UsageCard
import io.github.lazydroidhost.design.VisitorCards
import io.github.lazydroidhost.design.bytes
import io.github.lazydroidhost.design.many
import io.github.lazydroidhost.design.millis
import io.github.lazydroidhost.design.percent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What [load] says, again [every] few seconds while the screen is open. Null until the first time. Keeps the last answer while [key] changes. */
@Composable
internal fun <T : Any> rememberFresh(vararg key: Any?, every: Long = 5_000, load: () -> T?): T? {
    val owner = LocalLifecycleOwner.current
    var value by remember { mutableStateOf<T?>(null) }
    LaunchedEffect(owner, *key) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                withContext(Dispatchers.IO) { runCatching(load).getOrNull() }?.let { value = it }
                delay(every)
            }
        }
    }
    return value
}

internal const val ADDING = "Adding up\u2026"

/** The numbers of one website, or of all if [site] is null. [headline] gets the most important one in words. [open] leads to one website. */
@Composable
internal fun StatsView(app: HostApp, settings: HostSettings, site: String?, headline: (String) -> Unit = {}, open: (String) -> Unit = {}) {
    val scope = rememberCoroutineScope()
    var range by rememberSaveable { mutableStateOf(Range.DAY) }
    var cleared by remember { mutableIntStateOf(0) }
    val answer = rememberFresh(site, range, cleared) { app.statistics.report(site, StatsRange.of(range.id)!!) }
    val usage = rememberFresh { app.usage() }

    RangeChoice(range) { range = it }
    if (!settings.statistics) Section("Statistics are off", Symbol.STATISTICS) {
        Muted("Nothing new is counted. The numbers from before are still here.")
        SymbolButton("Switch on", Symbol.START) { app.settings.update { it.copy(statistics = true) } }
    }
    if (answer == null) return Muted(ADDING)

    // The old numbers stay for the moment until the new ones are there, under their own times.
    val shown = Range.of(answer.range) ?: range
    LaunchedEffect(answer) { headline("${many(answer.total.visitors, "visitor")} in the last ${shown.title}") }
    val stats = answer.shown(settings)
    TrafficCard(stats, shown)
    if (site == null && stats.sites.size > 1) SitesCard(stats.sites, open)
    AnswersCard(stats)
    VisitorCards(stats, one = site != null)
    if (site == null) {
        usage?.shown(settings)?.let {
            UsageCard(it)
            SharesCard(it.shares)
        }
        LoadCard(stats.load, shown)
    } else {
        usage?.parts?.firstOrNull { it.kind == "site" && it.site == site }?.let { part ->
            Section("What it needs", Symbol.PROCESSOR) {
                NumberRow("Processor", percent(part.cpuPercent ?: 0.0), "Right now. In the time above: ${millis(answer.total.cpuMs.toDouble())} in total")
                part.memoryBytes?.let { NumberRow("Memory", bytes(it), "For its temporary address and program") }
                NumberRow("Storage", bytes(part.diskBytes ?: 0), "All versions on this phone")
            }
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
private fun Clear(settings: HostSettings, site: String?, clear: () -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    Column {
        Muted("Counted on this phone, while the server runs. No addresses of visitors are stored.")
        TextButton(onClick = { asking = true }) { Text("Start from zero", color = MaterialTheme.colorScheme.error) }
    }
    if (!asking) return
    AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("Delete these numbers?") },
        text = { Text(if (site == null) "Those of all websites and of the app, for the whole time." else "Those of ${settings.site(site)?.name ?: "this website"}, for the whole time.") },
        confirmButton = { TextButton(onClick = { asking = false; clear() }) { Text("Delete") } },
        dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } },
    )
}

// The numbers in the form that the shared design wants.

internal fun StatsJson.shown(settings: HostSettings) = Stats(
    total.shown(), series.map { io.github.lazydroidhost.design.Point(it.time, it.requests, it.visitors, it.views, it.bytes) },
    pages.shown(), missing.shown(), referrers.shown(), countries.shown(), statuses.shown(),
    sites.map { SiteNumbers(it.id, it.name, settings.placeOf(it.id), it.total.shown()) },
    load.map { io.github.lazydroidhost.design.Load(it.time, it.cpuPercent, it.memoryBytes, it.diskBytes) },
)

/** The place of a website in the list decides about its color. One that isn't in the list has none. */
private fun HostSettings.placeOf(id: String?) = sites.indexOfFirst { it.id == id }.let { if (it < 0) Int.MAX_VALUE else it }

private fun NumbersJson.shown() = Numbers(requests, visitors, views, bytes, bots, errors, medianMs, slowMs)

private fun List<CountJson>.shown() = map { Counted(it.name, it.count) }

internal fun UsageJson.shown(settings: HostSettings) = Usage(
    cpuPercent, memoryBytes, diskBytes, cores, phoneMemoryBytes, phoneFreeMemoryBytes, phoneDiskBytes, phoneFreeDiskBytes,
    parts.map { part ->
        val name = when (part.kind) {
            "site" -> settings.site(part.site.orEmpty())?.name ?: "Website"
            "domain" -> "Tunnel of your own domain"
            "admin" -> "Admin page"
            else -> "Shared by all"
        }
        Share(name, if (part.kind == "site") settings.placeOf(part.site) else null, part.cpuPercent, part.memoryBytes, part.diskBytes)
    },
)
