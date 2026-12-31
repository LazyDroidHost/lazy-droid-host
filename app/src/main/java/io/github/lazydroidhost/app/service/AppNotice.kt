package io.github.lazydroidhost.app.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.github.lazydroidhost.app.R
import io.github.lazydroidhost.app.ui.MainActivity

/** The notifications about the app itself. A tap opens the app. */
internal enum class AppNotice(private val id: Int, private val channel: String, private val channelName: Int) {
    AVAILABLE(3, "app_updates", R.string.notification_channel_app),
    UPDATED(4, "app_updates", R.string.notification_channel_app),
    RUNNERS(6, "app_updates", R.string.notification_channel_app),
    STOPPED(5, "stopped", R.string.notification_channel_stopped);

    fun show(context: Context, title: String, text: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(channel, context.getString(channelName), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(context, R.color.brand_violet))
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        manager.notify(id, notification)
    }

    fun cancel(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(id)
}
