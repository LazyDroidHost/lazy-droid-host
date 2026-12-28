package io.github.lazydroidhost.app.logs

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi

/** How the app ended, as Android remembers it. */
class Ending(val time: Long, val text: String, val error: Boolean)

/** Every time the app ended after [since], from the oldest to the newest. Android only says so since version 11. */
internal fun endings(context: Context, since: Long): List<Ending> {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return emptyList()
    val all = context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 10)
    return all.filter { it.timestamp > since && it.processName == context.packageName }.sortedBy { it.timestamp }.map(::explain)
}

@RequiresApi(Build.VERSION_CODES.R)
private fun explain(exit: ApplicationExitInfo): Ending {
    val (text, error) = explainEnding(exit.reason, exit.status, exit.description.orEmpty())
    return Ending(exit.timestamp, text, error)
}

/**
 * [reason] and [status] are those of Android's ApplicationExitInfo. [description] is Android's own note, which often says
 * more, but isn't made for people.
 */
@RequiresApi(Build.VERSION_CODES.R)
internal fun explainEnding(reason: Int, status: Int, description: String): Pair<String, Boolean> {
    // Before Android 14, an update looks like any other stop.
    val update = "installPackage" in description
    val (text, error) = when (reason) {
        ApplicationExitInfo.REASON_LOW_MEMORY -> "Android ended the app, because the phone ran out of memory." to true
        ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE -> "The app crashed." to true
        ApplicationExitInfo.REASON_ANR -> "Android ended the app, because it didn't react anymore." to true
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "Android ended the app, because it used too much of the phone." to true
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "Android ended the app, because a permission was taken away." to true
        ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "The app ended for its update." to false
        ApplicationExitInfo.REASON_USER_REQUESTED ->
            if (update) "The app ended for its update." to false
            else "The app was ended by hand, or by the phone's battery settings." to true
        ApplicationExitInfo.REASON_EXIT_SELF -> "The app ended by itself." to (status != 0)
        ApplicationExitInfo.REASON_SIGNALED -> "Android ended the app without a reason (signal $status)." to true
        else -> "Android ended the app (reason $reason)." to true
    }
    val note = description.filter { it in ' '..'~' }.take(200).trim()
    return (if (note.isEmpty() || !error) text else "$text Android's note: $note") to error
}
