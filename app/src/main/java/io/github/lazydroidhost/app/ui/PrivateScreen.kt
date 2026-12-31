package io.github.lazydroidhost.app.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.Window
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import java.util.WeakHashMap

/** How many parts of each window want it private. Only used on the main thread. */
private val wanted = WeakHashMap<Window, Int>()

/**
 * While this is shown, Android keeps the screen out of screenshots, recordings and the list of recent apps. For everything that
 * shows a secret or asks for one. Several can be on the screen at once: it stays private until the last one is gone.
 */
@Composable
internal fun KeepScreenPrivate() {
    val window = LocalContext.current.findActivity()?.window ?: return
    DisposableEffect(window) {
        val before = wanted[window] ?: 0
        wanted[window] = before + 1
        if (before == 0) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            val left = (wanted[window] ?: 1) - 1
            if (left > 0) {
                wanted[window] = left
            } else {
                wanted.remove(window)
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
