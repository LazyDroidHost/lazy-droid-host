package io.github.lazydroidhost.app.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.provider.Settings
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import io.github.lazydroidhost.app.HostApp
import java.io.File

/**
 * Hands new versions of this app and its Runners to Android, which only accepts them with the same signature.
 * [InstallReceiver] gets the answer.
 */
class ApkInstaller(private val context: Context) {
    /** Android's "Install unknown apps", which the user has to allow for this app once. */
    val allowed get() = context.packageManager.canRequestPackageInstalls()

    /** Whether an update works without anybody at the phone. */
    val worksAlone get() = POSSIBLE_ALONE && allowed

    fun settings() = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri())

    /** Installs [apk], which has to be the app [name]. With [asked], somebody is watching. */
    fun install(apk: File, asked: Boolean, name: String = context.packageName) {
        val installer = context.packageManager.packageInstaller
        // Left over from a question that nobody answered. Each one holds a copy of the app.
        installer.mySessions.filter { it.appPackageName == name }.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            // Refuses the file if it's another app.
            setAppPackageName(name)
            setSize(apk.length())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("base.apk", 0, apk.length()).use { output ->
                    apk.inputStream().use { it.copyTo(output) }
                    session.fsync(output)
                }
                val answer = Intent(context, InstallReceiver::class.java).putExtra(InstallReceiver.ASKED, asked)
                    .putExtra(InstallReceiver.RUNNER, name != context.packageName)
                // Mutable, because Android adds the result to it.
                val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or mutable
                session.commit(PendingIntent.getBroadcast(context, id, answer, flags).intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }

    companion object {
        /** Before Android 12, it always asks. */
        val POSSIBLE_ALONE = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    }
}

/** Android's answer. After a success this app no longer runs, so [HostApp] mostly hears about the rest. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as HostApp
        val finished: (String?) -> Unit = if (intent.getBooleanExtra(RUNNER, false)) app.runners::finished else { problem -> app.updater.finished(problem) }
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> finished(null)
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                finished(null)
                val question = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return
                // With nobody watching, the notification about the new version is enough.
                if (intent.getBooleanExtra(ASKED, false)) {
                    runCatching { context.startActivity(question.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
            }
            else -> finished(explain(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)))
        }
    }

    private fun explain(status: Int, message: String?) = "Android didn't install it. " + when (status) {
        PackageInstaller.STATUS_FAILURE_CONFLICT -> "It's signed with another key than this app."
        PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "It doesn't run on this phone."
        PackageInstaller.STATUS_FAILURE_STORAGE -> "There isn't enough free space."
        PackageInstaller.STATUS_FAILURE_BLOCKED -> "Something on this phone blocked it."
        else -> message ?: "It didn't say why."
    }

    companion object {
        const val ASKED = "asked"
        const val RUNNER = "runner"
    }
}
