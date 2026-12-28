package io.github.lazydroidhost.app.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.lazydroidhost.app.HostApp
import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.logs.LogEntry
import io.github.lazydroidhost.app.logs.LogPage
import io.github.lazydroidhost.app.logs.LogQuery
import io.github.lazydroidhost.app.logs.days
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId

private enum class Filter(val title: String, val errors: Boolean, val bots: Boolean) {
    ALL("Everything", false, true), ERRORS("Only errors", true, true), PEOPLE("Without bots", false, false),

    /** Another log, but nobody needs to know that. */
    PRINTED("Printed by the program", false, true)
}

/** The log of one website, or that of the app if [site] is null, from the newest entry to the oldest. With [printed], it has a program. */
@Composable
internal fun LogView(app: HostApp, settings: HostSettings, site: String?, scroll: ScrollState, printed: Boolean = false) {
    if (site != null && settings.siteLogDays == 0) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Logs of the websites are off", style = MaterialTheme.typography.titleLarge)
                Button(onClick = { app.settings.update { it.copy(siteLogDays = HostSettings().siteLogDays) } }) { Text("Switch on") }
            }
        }
        return
    }
    val scope = rememberCoroutineScope()
    var filter by rememberSaveable { mutableStateOf(Filter.ALL) }
    var cleared by remember { mutableIntStateOf(0) }
    var page by remember(site, filter, cleared) { mutableStateOf<LogPage?>(null) }

    suspend fun read(before: Long? = null, after: Long = 0) = withContext(Dispatchers.IO) {
        app.logs.read(site, LogQuery(filter.errors, filter.bots, before, after, PAGE), filter == Filter.PRINTED)
    }

    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner, site, filter, cleared) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val shown = page
                // New entries on top would push away what somebody reads further down.
                if (shown == null || scroll.value == 0) {
                    val fresh = read(after = shown?.entries?.firstOrNull()?.n ?: 0)
                    page = when {
                        // More new ones than fit: start over, or there would be a hole.
                        shown == null || shown.entries.isEmpty() || fresh.more -> fresh
                        else -> LogPage(fresh.entries + shown.entries, shown.more)
                    }
                }
                delay(REFRESH_MS)
            }
        }
    }

    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (one in Filter.entries) {
            if ((site == null && one == Filter.PEOPLE) || (!printed && one == Filter.PRINTED)) continue
            FilterChip(selected = one == filter, onClick = { filter = one }, label = { Text(one.title) })
        }
    }
    val shown = page ?: return Muted("Reading\u2026")
    if (shown.entries.isEmpty()) Muted(if (filter == Filter.ALL) "Nothing yet." else "Nothing like that.")
    val today = LocalDate.now()
    for ((day, entries) in shown.entries.groupBy { dayOf(it.time) }) key(day) {
        Text(dayName(day, today), style = MaterialTheme.typography.titleMedium)
        Card(Modifier.fillMaxWidth()) {
            SelectionContainer {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
                    entries.forEachIndexed { index, entry ->
                        key(entry.n) {
                            if (index > 0) HorizontalDivider()
                            Entry(entry)
                        }
                    }
                }
            }
        }
    }
    if (shown.more) {
        OutlinedButton(
            onClick = {
                scope.launch {
                    val older = read(before = shown.entries.last().n)
                    page = page?.let { LogPage(it.entries + older.entries, older.more) }
                }
            },
            Modifier.fillMaxWidth(),
        ) { Text("Show older") }
    }
    Muted(
        "Kept for ${days(if (site == null) settings.appLogDays else settings.siteLogDays)}, up to 2 MB." +
            if (site == null) "" else if (filter == Filter.PRINTED) " What is in it is up to the web app." else " It doesn't say who visited.",
    )
    SaveAndDelete(app, settings, site, filter == Filter.PRINTED) { cleared++ }
}

@Composable
private fun Entry(entry: LogEntry) {
    val request = entry.request
    val color = if (entry.error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Column(Modifier.padding(vertical = 10.dp)) {
        Text(if (request == null) entry.text else "${request.status}  ${request.path}", style = MaterialTheme.typography.bodyMedium, color = color)
        Muted(listOfNotNull(clock(entry.time), request?.let(::details)).joinToString(", "))
    }
}

@Composable
private fun SaveAndDelete(app: HostApp, settings: HostSettings, site: String?, printed: Boolean, deleted: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var problem by remember { mutableStateOf<String?>(null) }
    var asking by rememberSaveable { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { file ->
        if (file != null) scope.launch {
            problem = runCatching { withContext(Dispatchers.IO) { write(context, file, app, site, printed) } }.exceptionOrNull()
                ?.let { "Couldn't save the file: ${it.message ?: it.javaClass.simpleName}" }
        }
    }
    problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val name = site?.let { settings.site(it)?.name?.replace(' ', '-') } ?: "app"
        // runCatching: a phone without a file picker would otherwise crash the app.
        OutlinedButton(onClick = { runCatching { save.launch("${if (printed) "output" else "log"}-$name-${LocalDate.now()}.txt") } }) { Text("Save to a file") }
        TextButton(onClick = { asking = true }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
    }
    if (!asking) return
    AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text("Delete this log?") },
        text = { Text("New entries still go into it.") },
        confirmButton = {
            TextButton(
                onClick = {
                    asking = false
                    scope.launch {
                        withContext(Dispatchers.IO) { app.logs.clear(site, printed) }
                        deleted()
                    }
                },
            ) { Text("Delete") }
        },
        dismissButton = { TextButton(onClick = { asking = false }) { Text("Cancel") } },
    )
}

/** All of it, from the newest to the oldest. */
private fun write(context: Context, file: Uri, app: HostApp, site: String?, printed: Boolean) {
    val output = context.contentResolver.openOutputStream(file, "wt") ?: throw IOException("Android gave no access to it.")
    output.bufferedWriter().use { writer ->
        var before: Long? = null
        while (true) {
            val page = app.logs.read(site, LogQuery(before = before, limit = 1000), printed)
            page.entries.forEach { writer.appendLine(line(it, ZoneId.systemDefault())) }
            if (!page.more) return
            before = page.entries.last().n
        }
    }
}

/** For how long the logs are kept, and the way to that of the app. */
@Composable
internal fun LogCard(settings: HostSettings, update: ((HostSettings) -> HostSettings) -> Unit, open: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Logs", style = MaterialTheme.typography.titleLarge)
            Muted("What happened, and when. That of a website is on its own screen, under Log. They stay on this phone.")
            OutlinedButton(onClick = open) { Text("Log of the app") }
            Text("Keep the log of the app for", style = MaterialTheme.typography.titleMedium)
            Days(settings.appLogDays, listOf(7, 30, 90)) { days -> update { it.copy(appLogDays = days) } }
            Text("Keep the logs of the websites for", style = MaterialTheme.typography.titleMedium)
            Days(settings.siteLogDays, listOf(0, 1, 7, 30, 90)) { days -> update { it.copy(siteLogDays = days) } }
            Muted("Each one has up to 2 MB, so that of a busy website may not go back that far.")
        }
    }
}

@Composable
private fun Days(chosen: Int, choices: List<Int>, choose: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // With the admin page or ldh, it can be any number.
        for (one in (choices + chosen).distinct().sorted()) {
            FilterChip(selected = one == chosen, onClick = { choose(one) }, label = { Text(if (one == 0) "Off" else days(one)) })
        }
    }
}

private const val PAGE = 100
private const val REFRESH_MS = 2_000L
