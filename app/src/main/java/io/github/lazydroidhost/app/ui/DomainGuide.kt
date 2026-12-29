package io.github.lazydroidhost.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import io.github.lazydroidhost.design.Muted
import io.github.lazydroidhost.design.Symbol
import io.github.lazydroidhost.design.SymbolButton

/** Opens the list of tunnels, after a login and the choice of an account if needed. */
private const val TUNNELS = "https://dash.cloudflare.com/?to=/:account/tunnels"

/** The same steps with more detail. Can be corrected without a new app when Cloudflare moves things. */
private const val GUIDE = "https://github.com/LazyDroidHost/lazy-droid-hosting/blob/main/docs/OWN-DOMAIN.md"

/** Cloudflare's own words for what to tap are in quotes, as they are on its pages. */
@Composable
internal fun TokenSteps() {
    Muted("You need a domain that is set up in a Cloudflare account. The free plan is enough.")
    Text("Step 1 of 2: get a token", style = MaterialTheme.typography.titleMedium)
    Steps(
        "Open Cloudflare and select \"Create Tunnel\". Any name will do.",
        "Pick any operating system. Cloudflare shows an install command with a long text that starts with eyJ. " +
            "That text is the token.",
        "Copy the command, but don't run it anywhere. Paste all of it here.",
    )
    CloudflareLinks()
    Muted("Is the tunnel there already? Then select it, and copy the token from its \"Overview\" tab.")
}

/** For a website that the tunnel doesn't lead to yet. */
@Composable
internal fun RouteSteps(port: Int) {
    Steps(
        "Open Cloudflare and select your tunnel.",
        "On its \"Routes\" tab, select \"Add route\", then \"Published application\".",
        "Choose your domain, and a subdomain such as www. Leave the path empty.",
        "As the \"Service URL\", enter this:",
    )
    ServiceUrl(port)
    Steps("Select \"Add route\". Your address then shows up here by itself.", first = 5)
    CloudflareLinks()
}

@Composable
internal fun ServiceUrl(port: Int) {
    val context = LocalContext.current
    val url = "http://localhost:$port"
    Row(verticalAlignment = Alignment.CenterVertically) {
        SelectionContainer(Modifier.weight(1f)) { Text(url, style = MaterialTheme.typography.bodyLarge) }
        SymbolButton("Copy", Symbol.COPY) { copy(context, "Service URL", url) }
    }
}

@Composable
internal fun CloudflareLinks() {
    val links = LocalUriHandler.current
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        // runCatching: a phone without a browser would otherwise crash the app.
        SymbolButton("Open Cloudflare", Symbol.OPEN) { runCatching { links.openUri(TUNNELS) } }
        TextButton(onClick = { runCatching { links.openUri(GUIDE) } }) { Text("Full guide") }
    }
}

@Composable
private fun Steps(vararg steps: String, first: Int = 1) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        steps.forEachIndexed { index, step ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${first + index}.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                Text(step, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** With [secret], Android doesn't show the text in its preview of the clipboard. */
internal fun copy(context: Context, label: String, text: String, secret: Boolean = false) {
    val clip = ClipData.newPlainText(label, text)
    // The constant for this name only exists since Android 13, but older versions don't mind it.
    if (secret) clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
}
