package io.github.lazydroidhost.app.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.Problem
import io.github.lazydroidhost.app.ProblemSource
import io.github.lazydroidhost.design.Muted
import io.github.lazydroidhost.design.Section
import io.github.lazydroidhost.design.Symbol
import io.github.lazydroidhost.design.count
import io.github.lazydroidhost.design.millis
import io.github.lazydroidhost.design.palette

/** Asks for the one setting that decides whether the site survives a night with the screen off. */
@SuppressLint("BatteryLife") // Against Google Play's rules for most apps, but this one isn't there.
@Composable
internal fun BatteryCard() {
    val context = LocalContext.current
    val power = context.getSystemService(PowerManager::class.java)
    var restricted by remember { mutableStateOf(false) }
    // Android's question opens on top of the app, so look again after coming back.
    LifecycleResumeEffect(Unit) {
        restricted = !power.isIgnoringBatteryOptimizations(context.packageName)
        onPauseOrDispose { }
    }
    if (!restricted) return
    Section("Battery saving is on", Symbol.BATTERY, tint = palette.warn) {
        Muted("Android may cut the site off when the screen has been off for a while. Allow the app to run in the background to prevent that.")
        Button(
            onClick = {
                val ask = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:${context.packageName}".toUri())
                // Some phones leave this question out, but have the list of all apps.
                runCatching { context.startActivity(ask) }.onFailure {
                    runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                }
            },
        ) { Text("Allow") }
    }
}

/** Reminds that the key of the admin page can be read on the local network, as long as HTTPS is off. */
@Composable
internal fun PlainAdminCard(settings: HostSettings, openConnect: () -> Unit) {
    val admin = settings.admin
    if (!admin.enabled || !admin.localNetwork || admin.https) return
    Section("Admin page isn't encrypted", Symbol.WARNING, tint = palette.warn) {
        Muted(
            "The admin page is open to the local network without HTTPS, so its key isn't encrypted on its way. " +
                "Turn on HTTPS under Connect, or use it only on a network you trust.",
        )
        OutlinedButton(onClick = openConnect) { Text("Open Connect") }
    }
}

/** What went wrong while nobody was looking. */
@Composable
internal fun ProblemsCard(problems: List<Problem>, siteName: (String) -> String) {
    if (problems.isEmpty()) return
    var all by rememberSaveable { mutableStateOf(false) }
    Section(if (all) "Last problems" else "Last problem", Symbol.WARNING, tint = palette.warn) {
        for (problem in if (all) problems else problems.take(1)) {
            Column {
                Text(problem.message)
                Muted(
                    when (problem.source) {
                        ProblemSource.SERVER -> "Web server"
                        ProblemSource.TUNNEL -> if (problem.site == null) "Your own domain" else "Temporary address"
                        ProblemSource.UPDATES -> "New releases"
                        ProblemSource.PROGRAM -> "Program"
                    } + (problem.site?.let { " of ${siteName(it)}" } ?: "") + ", ${ago(problem.since)}. " +
                        (problem.until?.let { "Solved after ${duration(it - problem.since)}." } ?: "Not solved yet."),
                )
            }
        }
        if (problems.size > 1) {
            TextButton(onClick = { all = !all }) { Text(if (all) "Show less" else "Show ${problems.size - 1} more") }
        }
    }
}

/** "1 minute", "3 hours", "2 days". Rounded down, and never less than a minute. */
internal fun duration(millis: Long): String {
    val minutes = (millis / 60_000).coerceAtLeast(1)
    val (count, unit) = when {
        minutes < 60 -> minutes to "minute"
        minutes < 48 * 60 -> minutes / 60 to "hour"
        else -> minutes / (24 * 60) to "day"
    }
    return "$count $unit" + if (count == 1L) "" else "s"
}
