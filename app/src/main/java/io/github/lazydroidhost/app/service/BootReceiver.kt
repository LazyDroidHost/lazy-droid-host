package io.github.lazydroidhost.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.github.lazydroidhost.app.BuildConfig
import io.github.lazydroidhost.app.HostApp

/**
 * Brings the site back after the phone restarted or the app was updated, but only if it was on before.
 * Android lets apps start a foreground service from the background on these two occasions.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val settings = (context.applicationContext as HostApp).settings
        val start = when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> settings.values.value.startWithPhone
            Intent.ACTION_MY_PACKAGE_REPLACED -> true
            else -> false
        }
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            // An update closes the app, also under the hands of whoever just tapped the button for it.
            AppNotice.UPDATED.show(context, "LazyDroidHost was updated", "This is version ${BuildConfig.VERSION_NAME}.")
        }
        if (start && settings.switchedOn) HostService.start(context)
    }
}
