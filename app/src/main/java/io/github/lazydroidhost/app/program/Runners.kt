package io.github.lazydroidhost.app.program

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import io.github.lazydroidhost.app.BuildConfig
import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.update.ApkInstaller
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * The Runners on this phone: small apps in which web apps run, so Android keeps them apart from this app and from each
 * other. They come inside of this app. See `runner/`.
 */
class Runners(private val context: Context, private val installer: ApkInstaller, scope: CoroutineScope) {
    private val _installed = MutableStateFlow(look())

    /** The version of each Runner that is on the phone, by its number. */
    val installed: StateFlow<Map<Int, Long>> = _installed.asStateFlow()

    private val _problem = MutableStateFlow<String?>(null)
    /** Why the last install didn't work. */
    val problem: StateFlow<String?> = _problem.asStateFlow()

    private val round = UpdateRound(scope, ::outdated, ::install, wanted = { _problem.value = null })

    /** The one that is being updated right now. */
    val updating: StateFlow<Int?> = round.updating

    init {
        val changes = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = refresh()
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        }
        // These come from Android itself, which may always send them.
        context.registerReceiver(changes, filter)
    }

    fun refresh() { _installed.value = look() }

    private fun look(): Map<Int, Long> = ALL.mapNotNull { number ->
        val name = packageName(number)
        val manager = context.packageManager
        // Anybody can publish an app with this name, but not with this signature.
        if (manager.checkSignatures(context.packageName, name) != PackageManager.SIGNATURE_MATCH) return@mapNotNull null
        runCatching { number to manager.getPackageInfo(name, 0).longVersionCode }.getOrNull()
    }.toMap()

    /** Asks Android to install or update a Runner. Installing always needs somebody at the phone. */
    fun install(number: Int, asked: Boolean) {
        // Whoever is far away wants to know at the end what went wrong with any of them.
        if (!round.isRemote(number)) _problem.value = null
        val apk = File(context.cacheDir, "runner$number.apk")
        try {
            context.assets.open("runners/runner$number.apk").use { input -> apk.outputStream().use { input.copyTo(it) } }
            installer.install(apk, asked, packageName(number))
        } catch (e: Exception) {
            answered(number, RunnerAnswer.FAILED, "Couldn't hand the Runner to Android: ${e.message ?: e.javaClass.simpleName}")
        } finally {
            apk.delete()
        }
    }

    /** What Android made of it. */
    fun answered(number: Int, answer: RunnerAnswer, problem: String? = null) {
        val remote = round.isRemote(number)
        if (answer != RunnerAnswer.ASKING) _problem.value = problem ?: _problem.value.takeIf { remote }
        else if (remote) _problem.value = "Android wants to ask somebody at the phone first. Tap Update there, at the top of Websites."
        refresh()
        round.answered(number, answer)
    }

    /** Those that are older than the ones in this app. */
    fun outdated(): List<Int> = installed.value.filterValues { it < NEWEST }.keys.sorted()

    /** Brings Runners up to date, each one once. Only where that works without a question. The rest waits for [updateAll]. */
    fun updateAlone() { if (installer.worksAlone) round.start(RoundKind.ALONE) }

    /** Updates all that are older, one after the other. With [asked], somebody is at the phone and can answer Android. */
    fun updateAll(asked: Boolean) {
        _problem.value = null
        round.start(if (asked) RoundKind.WATCHED else RoundKind.REMOTE)
    }

    companion object {
        val ALL = 1..BuildConfig.RUNNERS

        /** The version of the Runners in this app. */
        val NEWEST = BuildConfig.RUNNER_VERSION.toLong()

        fun packageName(number: Int) = "io.github.lazydroidhost.runner$number" + if (BuildConfig.DEBUG) ".debug" else ""

        /** Null if it's another app. */
        fun numberOf(packageName: String): Int? = ALL.firstOrNull { packageName(it) == packageName }

        /** The Runner for a new web app: one of its own, best one that is already there. Null if all of them are taken. */
        fun free(settings: HostSettings, installed: Set<Int>, all: IntRange = ALL): Int? {
            val free = all.filter { settings.inRunner(it).isEmpty() }
            return free.firstOrNull { it in installed } ?: free.firstOrNull()
        }
    }
}
