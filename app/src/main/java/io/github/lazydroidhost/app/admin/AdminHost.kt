package io.github.lazydroidhost.app.admin

import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.StatFs
import android.util.Log
import io.github.lazydroidhost.app.BuildConfig
import io.github.lazydroidhost.app.HostApp
import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.Problem
import io.github.lazydroidhost.app.deploy.DeployStatus
import io.github.lazydroidhost.app.deploy.Repo
import io.github.lazydroidhost.app.logs.LogPage
import io.github.lazydroidhost.app.logs.LogQuery
import io.github.lazydroidhost.app.program.ProgramState
import io.github.lazydroidhost.app.service.HostService
import io.github.lazydroidhost.app.service.HostState
import io.github.lazydroidhost.app.service.ServerState
import io.github.lazydroidhost.app.service.localAddresses
import io.github.lazydroidhost.app.site.Asked
import io.github.lazydroidhost.app.stats.StatsJson
import io.github.lazydroidhost.app.stats.StatsRange
import io.github.lazydroidhost.app.stats.UsageJson
import io.github.lazydroidhost.app.tls.Certificate
import io.github.lazydroidhost.app.tunnel.TunnelState
import io.github.lazydroidhost.app.update.AppUpdateStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/** The parts of the app that the API works with. Apart from it, so the API can be tested without a phone. */
interface AdminHost {
    val version: String
    val settings: HostSettings
    val problems: List<Problem>
    val domain: TunnelState
    val appUpdate: AppUpdateStatus

    /** Whether the app can update itself without anybody at the phone. */
    val updatesAlone: Boolean

    /** Whether the websites are on. */
    val awake: Boolean

    /** Wakes the websites up, or puts them to sleep. Comes back when that's done. */
    fun switch(on: Boolean)

    fun change(edit: (HostSettings) -> HostSettings)
    fun phone(): PhoneJson
    /** The phone's own addresses on the local network. */
    fun localAddresses(): List<String>

    /** The repositories that this website had before, and whose web apps still have data of their own. */
    fun earlier(id: String): List<String>

    /** Null if there is no such website. */
    fun site(id: String): SiteStatus?
    fun addSite(): String
    fun removeSite(id: String)
    /** [allowUnsigned] is null if nobody said anything about it. */
    fun install(id: String, repo: Repo, allowUnsigned: Boolean? = null, keepData: Boolean? = null)
    fun allowUnsigned(id: String, on: Boolean)
    fun check(id: String, repo: Repo, install: Boolean)
    fun activate(id: String, versionId: String)

    /** What the app needs right now, or null if the phone doesn't say. */
    fun usage(): UsageJson?
    /** The size of each version of a website, by the ID of the version. */
    fun versionSizes(id: String): Map<String, Long>
    /** Of one website, or of all if [id] is null. */
    fun stats(id: String?, range: StatsRange): StatsJson
    fun clearStats(id: String?)

    /** The log of one website, or that of the app if [id] is null. With [output], what the web app has printed. */
    fun log(id: String?, query: LogQuery, output: Boolean = false): LogPage
    fun clearLog(id: String?, output: Boolean = false)

    val certificates: List<Certificate>

    /** The IDs of the git servers whose password or key is on this phone. */
    val gitLogins: Set<String>

    /** The version of each Runner on the phone, by its number. */
    val runners: Map<Int, Long>
    /** The one that is being updated right now. */
    val updatingRunner: Int?
    /** Why the last install of a Runner didn't work. */
    val runnerProblem: String?
    fun updateRunners()
    fun chooseRunner(id: String, number: Int)

    /** What the web app of a website wants to know, or null if there is nothing. */
    fun asked(id: String): Asked?
    /** Throws [IllegalArgumentException] if something doesn't fit. */
    fun fillIn(id: String, changes: Map<String, String>)

    fun restore(backup: HostSettings)
    fun checkApp()
    fun installApp()
}

class SiteStatus(val deploy: DeployStatus, val server: ServerState?, val temporary: TunnelState, val program: ProgramState = ProgramState.Off)

class AppAdminHost(private val app: HostApp) : AdminHost {
    override val version get() = BuildConfig.VERSION_NAME
    override val settings get() = app.settings.values.value
    override val problems get() = app.problems.problems.value
    override val domain get() = app.domainTunnel.state.value
    override val appUpdate get() = app.updater.status.value
    override val updatesAlone get() = app.installer.worksAlone

    override val awake get() = HostService.state.value is HostState.Running

    override fun switch(on: Boolean) {
        // Whoever asks has come through the admin page, so that's on, and a stop leaves it open.
        if (on) HostService.start(app, FROM_HERE) else HostService.stop(app, FROM_HERE)
        runBlocking { withTimeoutOrNull(SWITCH_MS) { HostService.state.first { (it is HostState.Running) == on } } }
    }

    /** Says in the log where a change came from. */
    private fun <T> remote(work: () -> T): T = app.logs.from(CLIENTS, work)

    override fun change(edit: (HostSettings) -> HostSettings) = remote { app.settings.update(edit) }

    override fun phone(): PhoneJson {
        // Android keeps the last one, so this only reads it.
        val battery = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        fun value(name: String) = battery?.getIntExtra(name, -1)?.takeIf { it >= 0 }
        val level = value(BatteryManager.EXTRA_LEVEL)
        val scale = value(BatteryManager.EXTRA_SCALE)?.takeIf { it > 0 }
        return PhoneJson(
            model = Build.MODEL,
            android = Build.VERSION.RELEASE,
            batteryPercent = if (level != null && scale != null) level * 100 / scale else null,
            charging = value(BatteryManager.EXTRA_PLUGGED)?.let { it > 0 },
            batteryCelsius = value(BatteryManager.EXTRA_TEMPERATURE)?.let { it / 10.0 },
            freeBytes = StatFs(app.filesDir.path).availableBytes,
        )
    }

    override fun localAddresses() = localAddresses(app)

    override fun site(id: String) = app.sites[id]?.let {
        SiteStatus(it.deployer.status.value, (HostService.state.value as? HostState.Running)?.servers?.get(id), it.tunnel.state.value, it.program.state.value)
    }

    override fun earlier(id: String) = app.sites.earlier(id)
    override fun addSite() = remote { app.sites.add() }
    override fun removeSite(id: String) = remote { app.sites.remove(id) }
    override fun install(id: String, repo: Repo, allowUnsigned: Boolean?, keepData: Boolean?) = remote { app.sites.install(id, repo, allowUnsigned, keepData) }
    override fun allowUnsigned(id: String, on: Boolean) = remote { app.sites.allowUnsigned(id, on) }
    override fun check(id: String, repo: Repo, install: Boolean) {
        app.sites[id]?.deployer?.check(repo, install, retry = install)
    }

    override fun activate(id: String, versionId: String) {
        val deployer = app.sites[id]?.deployer ?: return
        deployer.status.value.versions.firstOrNull { it.folder == versionId }?.let(deployer::switchTo)
    }

    override fun usage() = runCatching { app.usage() }.onFailure { Log.w("AdminHost", "Could not measure the app", it) }.getOrNull()
    override fun versionSizes(id: String) = app.sites[id]?.let { app.meters.versions(it.store) }.orEmpty()
    override fun stats(id: String?, range: StatsRange) = app.statistics.report(id, range)
    override fun clearStats(id: String?) = app.statistics.clear(id)
    override fun log(id: String?, query: LogQuery, output: Boolean) = app.logs.read(id, query, output)
    override fun clearLog(id: String?, output: Boolean) = remote { app.logs.clear(id, output) }

    override val certificates get() = app.certificates.all.value
    override val gitLogins get() = app.gitServers.known.value
    override val runners get() = app.runners.installed.value
    override val updatingRunner get() = app.runners.updating.value
    override val runnerProblem get() = app.runners.problem.value
    override fun updateRunners() = app.runners.updateAll(asked = false)
    override fun chooseRunner(id: String, number: Int) = remote { app.sites.chooseRunner(id, number) }

    override fun asked(id: String) = app.sites.asked(id)
    override fun fillIn(id: String, changes: Map<String, String>) = remote { app.sites.fillIn(id, changes) }

    override fun restore(backup: HostSettings) = remote { app.sites.restore(backup) }
    override fun checkApp() { app.updater.check(install = false) }
    override fun installApp() { app.updater.install() }

    private companion object {
        const val CLIENTS = "the admin page or ldh"
        const val FROM_HERE = "from $CLIENTS"
        const val SWITCH_MS = 10_000L
    }
}
