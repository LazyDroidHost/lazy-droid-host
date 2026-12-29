package io.github.lazydroidhost.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.lazydroidhost.app.BuildConfig

/**
 * Brings the websites or the admin page back after the phone restarted or the app was updated, but only if it was on before.
 * Android lets apps start a foreground service from the background on these two occasions.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            // An update closes the app, also under the hands of whoever just tapped the button for it.
            AppNotice.UPDATED.show(context, "LazyDroidHost was updated", "This is version ${BuildConfig.VERSION_NAME}.")
        }
        // Since Android 15, the other signal also comes when somebody opens the app after stopping it in Android's settings.
        Watchdog.revive(context, if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) "after the update of the app" else "by Android's signal for the start of the phone")
    }
}
