package io.github.lazydroidhost.app.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import io.github.lazydroidhost.app.HostApp

/**
 * Starts the server again if it should run but doesn't. Normally [BootReceiver] and Android itself take care of that.
 * But some phones keep apps from starting by themselves, and then nobody tells this one that it was updated.
 *
 * It looks when the app is opened, and about every 15 minutes, in two ways: an alarm, which also wakes a sleeping phone,
 * but is forgotten when the phone restarts, and a job, which isn't. Both survive an update of the app.
 */
object Watchdog {
    private const val TAG = "Watchdog"
    private const val JOB = 1
    private const val EVERY_MS = 15 * 60 * 1000L // Android doesn't allow less for a job.
    private const val SOON_MS = 60 * 1000L

    /** Looks regularly from now on. */
    fun watch(context: Context) {
        setAlarm(context, EVERY_MS)
        val scheduler = context.getSystemService(JobScheduler::class.java)
        // Planning it again would start the wait over.
        if (scheduler.getPendingJob(JOB) != null) return
        val job = JobInfo.Builder(JOB, ComponentName(context, WatchdogJob::class.java)).setPeriodic(EVERY_MS).setPersisted(true)
        // The server works without it.
        runCatching { scheduler.schedule(job.build()) }.onFailure { Log.e(TAG, "Can't plan the next look", it) }
    }

    /** Looks in a minute or two instead of 15. For right before an update, which ends the app. */
    fun lookSoon(context: Context) = setAlarm(context, SOON_MS)

    fun rest(context: Context) {
        context.getSystemService(AlarmManager::class.java).cancel(alarm(context))
        context.getSystemService(JobScheduler::class.java).cancel(JOB)
    }

    /** Starts the server if it's down, but only if the user wants it to run. Websites that were asleep stay asleep. [why] is for the log. */
    fun revive(context: Context, why: String) {
        val settings = (context.applicationContext as HostApp).settings
        if (HostService.state.value != HostState.Stopped || !settings.shouldRun) return
        try {
            HostService.resume(context, why)
        } catch (e: IllegalStateException) {
            // Since Android 12, only apps without battery saving may do this in the background.
            Log.w(TAG, "Android doesn't let the server start", e)
            (context.applicationContext as HostApp).logs.tell("server", "Android doesn't let the app start the server while nobody looks at the phone.", error = true)
            AppNotice.STOPPED.show(context, if (settings.awake) "Your websites are offline" else "The admin page is closed", "Android stopped the app. Tap to start it again.")
        }
    }

    /** An alarm only rings once, so each one sets the next. */
    internal fun onAlarm(context: Context) {
        if (!(context.applicationContext as HostApp).settings.shouldRun) return
        setAlarm(context, EVERY_MS)
        revive(context, "by the regular look at it, because it wasn't running")
    }

    private fun setAlarm(context: Context, inMs: Long) {
        // Not to the second, which would need another permission.
        context.getSystemService(AlarmManager::class.java)
            .setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + inMs, alarm(context))
    }

    private fun alarm(context: Context) =
        PendingIntent.getBroadcast(context, 0, Intent(context, WatchdogAlarm::class.java), PendingIntent.FLAG_IMMUTABLE)
}

class WatchdogAlarm : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Watchdog.onAlarm(context)
}

class WatchdogJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Watchdog.onAlarm(this)
        return false
    }

    override fun onStopJob(params: JobParameters) = false
}
