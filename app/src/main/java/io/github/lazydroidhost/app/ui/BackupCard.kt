package io.github.lazydroidhost.app.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.lazydroidhost.app.Backup
import io.github.lazydroidhost.app.BackupException
import io.github.lazydroidhost.app.HostApp
import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.SiteSettings
import io.github.lazydroidhost.app.git.GitLogin
import io.github.lazydroidhost.design.Muted
import io.github.lazydroidhost.design.Section
import io.github.lazydroidhost.design.StateMark
import io.github.lazydroidhost.design.Symbol
import io.github.lazydroidhost.design.Wrong
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class Result(val text: String, val good: Boolean)

/** Saves the settings to a file, and reads them back, for example on another phone. */
@Composable
internal fun BackupCard(app: HostApp, settings: HostSettings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<Result?>(null) }
    var restoring by remember { mutableStateOf<HostSettings?>(null) }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { file ->
        if (file != null) scope.launch {
            result = try {
                withContext(Dispatchers.IO) { write(context, file, Backup.write(settings)) }
                Result("Saved.", good = true)
            } catch (e: Exception) {
                Result("Couldn't save the file: ${e.message ?: e.javaClass.simpleName}", good = false)
            }
        }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file ->
        if (file != null) scope.launch {
            result = null
            try {
                val backup = Backup.read(withContext(Dispatchers.IO) { read(context, file) })
                app.settings.values.value.restoreProblem(backup)?.let { throw BackupException(it) }
                restoring = backup
            } catch (e: BackupException) {
                result = Result(e.message.orEmpty(), good = false)
            } catch (e: Exception) {
                result = Result("Couldn't open the file: ${e.message ?: e.javaClass.simpleName}", good = false)
            }
        }
    }

    Section("Backup", Symbol.SAVE) {
        Muted(
            "A file with your websites, their ports and all settings, for example to move to another phone. " +
                "The token for your own domain, the logins for git servers, certificates and the admin page aren't in it.",
        )
        result?.let { if (it.good) StateMark(it.text, Symbol.GOOD) else Wrong(it.text) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            // runCatching: a phone without a file picker would otherwise crash the app.
            OutlinedButton(
                onClick = {
                    result = null
                    runCatching { save.launch("lazydroidhost-backup-${LocalDate.now()}.json") }
                },
            ) { Text("Save to a file") }
            // Any type: file managers disagree on what a .json file is.
            OutlinedButton(onClick = { runCatching { open.launch(arrayOf("*/*")) } }) { Text("Restore") }
        }
    }

    val backup = restoring ?: return
    AlertDialog(
        onDismissRequest = { restoring = null },
        title = { Text("Restore this backup?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val lost = settings.sites.filter { site -> site.repo != null && backup.site(site.id)?.repo != site.repo }
                Text("From the backup: ${names(backup.sites)}. The phone downloads their newest versions.")
                if (lost.isNotEmpty()) {
                    Text("Removed from this phone: ${names(lost)}.", color = MaterialTheme.colorScheme.error)
                }
                if (backup.ownDomain && settings.tunnelToken == null) {
                    Text("Your own domain needs its token again. If the old phone still runs, stop it first.")
                }
                val here = settings.gitServers.map { it.id }
                val logins = backup.gitServers.filter { it.login != GitLogin.NONE && it.id !in here && backup.sitesFrom(it.id).isNotEmpty() }
                if (logins.isNotEmpty()) Text("Then enter the login again for ${logins.joinToString { it.name }}, under Settings > Git servers. Until then, their websites can't be downloaded.")
                val bare = backup.sites.filter { it.https && app.certificates[it.certificate]?.material == null }
                if (bare.isNotEmpty()) Text("Choose a certificate for HTTPS again: ${names(bare)}. Until then, the local network can't open them.")
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    restoring = null
                    scope.launch {
                        withContext(Dispatchers.IO) { app.sites.restore(backup) }
                        result = Result("Restored.", good = true)
                    }
                },
            ) { Text("Restore") }
        },
        dismissButton = { TextButton(onClick = { restoring = null }) { Text("Cancel") } },
    )
}

private fun names(sites: List<SiteSettings>) = sites.joinToString { "${it.name} (port ${it.port})" }.ifEmpty { "no websites" }

private fun write(context: Context, file: Uri, text: String) {
    // "wt" also shortens a file that was there before.
    val output = context.contentResolver.openOutputStream(file, "wt") ?: throw IOException("Android gave no access to it.")
    output.use { it.write(text.toByteArray()) }
}

private fun read(context: Context, file: Uri): String {
    val input = context.contentResolver.openInputStream(file) ?: throw IOException("Android gave no access to it.")
    val text = StringBuilder()
    input.reader().use { reader ->
        val buffer = CharArray(8 * 1024)
        while (true) {
            val read = reader.read(buffer)
            if (read < 0) return text.toString()
            text.appendRange(buffer, 0, read)
            // Somebody picked a video.
            if (text.length > Backup.MAX_LENGTH) throw BackupException("This isn't a backup of LazyDroidHost.")
        }
    }
}
