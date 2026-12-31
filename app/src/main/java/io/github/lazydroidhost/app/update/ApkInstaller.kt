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
import io.github.lazydroidhost.app.program.RunnerAnswer
import io.github.lazydroidhost.app.program.Runners
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Hands new versions of this app and its Runners to Android, which only accepts them with the same signature.
 * [InstallReceiver] gets the answer.
 */
class ApkInstaller(private val context: Context) {
    /** The number that Android gave to the last install of each app. */
    private val last = ConcurrentHashMap<String, Int>()

    /** Whether an answer is about the last install of the app [name]. One that is given up also gets an answer, but later. */
    fun isLast(name: String, session: Int) = last[name].let { it == null || it == session }

    /** Android's "Install unknown apps", which the user has to allow for this app once. */
    val allowed get() = context.packageManager.canRequestPackageInstalls()

    /** Whether an update works without anybody at the phone. */
    val worksAlone get() = POSSIBLE_ALONE && allowed

    fun settings() = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri())

    /** Installs [apk], which has to be the app [name]. With [asked], somebody is watching. */
    fun install(apk: File, asked: Boolean, name: String = context.packageName) {
        val installer = context.packageManager.packageInstaller
        last[name] = NONE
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
        last[name] = id
        try {
            installer.openSession(id).use { session ->
                session.openWrite("base.apk", 0, apk.length()).use { output ->
                    apk.inputStream().use { it.copyTo(output) }
                    session.fsync(output)
                }
                val answer = Intent(context, InstallReceiver::class.java).putExtra(InstallReceiver.ASKED, asked)
                    .putExtra(InstallReceiver.RUNNER, Runners.numberOf(name) ?: 0)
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
        private const val NONE = -1

        /** Before Android 12, it always asks. */
        val POSSIBLE_ALONE = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    }
}

/** Android's answer. After a success this app no longer runs, so [HostApp] mostly hears about the rest. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as HostApp
        val runner = intent.getIntExtra(RUNNER, 0)
        val asked = intent.getBooleanExtra(ASKED, false)
        val name = if (runner == 0) context.packageName else Runners.packageName(runner)
        if (intent.hasExtra(PackageInstaller.EXTRA_SESSION_ID) && !app.installer.isLast(name, intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, 0))) return
        fun answer(answer: RunnerAnswer, problem: String? = null) {
            if (runner != 0) app.runners.answered(runner, answer, problem) else app.updater.finished(problem)
        }
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS -> answer(RunnerAnswer.DONE)
            PackageInstaller.STATUS_FAILURE_ABORTED -> answer(RunnerAnswer.REFUSED)
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                answer(RunnerAnswer.ASKING)
                val question = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return
                // With nobody watching, the notification about the new version is enough.
                if (asked) {
                    runCatching { context.startActivity(question.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }
            }
            else -> answer(RunnerAnswer.FAILED, explain(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)))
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
