package io.github.lazydroidhost.app.admin

import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.Problem
import io.github.lazydroidhost.app.SiteSettings
import io.github.lazydroidhost.app.deploy.DeployStatus
import io.github.lazydroidhost.app.deploy.Repo
import io.github.lazydroidhost.app.logs.LogEntry
import io.github.lazydroidhost.app.logs.LogPage
import io.github.lazydroidhost.app.logs.LogQuery
import io.github.lazydroidhost.app.program.ProgramState
import io.github.lazydroidhost.app.service.Https
import io.github.lazydroidhost.app.service.ServerState
import io.github.lazydroidhost.app.site.Asked
import io.github.lazydroidhost.app.stats.Hit
import io.github.lazydroidhost.app.stats.StatsJson
import io.github.lazydroidhost.app.stats.StatsRange
import io.github.lazydroidhost.app.stats.Traffic
import io.github.lazydroidhost.app.stats.UsageJson
import io.github.lazydroidhost.app.stats.numbers
import io.github.lazydroidhost.app.stats.top
import io.github.lazydroidhost.app.tls.Certificate
import io.github.lazydroidhost.app.tunnel.TunnelState
import io.github.lazydroidhost.app.update.AppUpdateStatus

/** A phone that only writes down what it was told to do. */
class FakeAdminHost(override var settings: HostSettings) : AdminHost {
    override val version = "1.0.0"
    override var problems = listOf<Problem>()
    override var domain: TunnelState = TunnelState.Off
    override var appUpdate = AppUpdateStatus()
    override var updatesAlone = false
    val deploys = mutableMapOf<String, DeployStatus>()
    val servers = mutableMapOf<String, ServerState>()
    val temporary = mutableMapOf<String, TunnelState>()
    val sizes = mutableMapOf<String, Map<String, Long>>()
    val programs = mutableMapOf<String, ProgramState>()
    override var runners = mapOf<Int, Long>()
    override fun chooseRunner(id: String, number: Int) { settings = settings.withSite(id) { it.copy(runner = number) } }
    val asks = mutableMapOf<String, Asked>()
    override fun asked(id: String) = asks[id]
    override fun fillIn(id: String, changes: Map<String, String>) {
        changes.forEach { (name, text) -> require(asks.getValue(id).settings.any { it.name == name }) { "No $name." }; done += "fill in $id $name=$text" }
    }
    val visits = mutableMapOf<String?, Int>()
    var usage: UsageJson? = null
    val done = mutableListOf<String>()

    override var awake = true
    override fun switch(on: Boolean) { awake = on; done += if (on) "start" else "stop" }
    override fun change(edit: (HostSettings) -> HostSettings) { settings = edit(settings).withHttpsPorts(settings) }
    override fun phone() = PhoneJson("Pixel", "16", 80, true, 30.5, 1_000_000)
    override fun localAddresses() = listOf("192.0.2.5")

    override fun site(id: String) = settings.site(id)?.let {
        SiteStatus(deploys[id] ?: DeployStatus(), servers[id] ?: ServerState.Running(it.port, it.localNetwork, https = if (it.https) Https(it.httpsPort) else null), temporary[id] ?: TunnelState.Off, programs[id] ?: ProgramState.Off)
    }

    override fun addSite(): String {
        settings = settings.copy(sites = settings.sites + SiteSettings("new", settings.freePort()))
        return "new"
    }

    override fun removeSite(id: String) { settings = settings.copy(sites = settings.sites.filter { it.id != id }) }
    override fun earlier(id: String) = settings.site(id)!!.run { earlier("$repo") }
    override var updatingRunner: Int? = null
    override var runnerProblem: String? = null
    override fun updateRunners() { done += "update runners" }
    override fun install(id: String, repo: Repo, allowUnsigned: Boolean?, keepData: Boolean?) {
        done += "install $repo" + (if (allowUnsigned == null) "" else " unsigned $allowUnsigned") + if (keepData == null) "" else " keep $keepData"
        settings = settings.withSite(id) { it.copy(repo = repo) }
    }
    override fun allowUnsigned(id: String, on: Boolean) { settings = settings.withSite(id) { it.copy(allowUnsigned = on) } }
    override var certificates = listOf<Certificate>()
    override var gitLogins = setOf<String>()

    override fun check(id: String, repo: Repo, install: Boolean) { done += "check $id $repo $install" }
    override fun activate(id: String, versionId: String) { done += "activate $id $versionId" }
    override fun usage(): UsageJson? = usage
    override fun versionSizes(id: String) = sizes[id].orEmpty()
    override fun stats(id: String?, range: StatsRange) = Traffic().let { traffic ->
        repeat(visits[id] ?: 0) { traffic.add(Hit("GET", "/", 200, 1000, 2000, true, false, it.toLong() shl 52, null, null)) }
        StatsJson(id, range.id, true, traffic.numbers(), emptyList(), traffic.pages.top(), emptyList(), emptyList(), emptyList(), emptyList())
    }

    val logged = mutableListOf<LogEntry>()
    var asked: LogQuery? = null
    override fun log(id: String?, query: LogQuery, output: Boolean) = LogPage(logged.take(query.limit), more = logged.size > query.limit).also { asked = query; done += if (output) "output $id" else "log $id" }
    override fun clearLog(id: String?, output: Boolean) { done += if (output) "clear output $id" else "clear log $id" }
    override fun clearStats(id: String?) { done += "clear $id" }
    override fun restore(backup: HostSettings) { done += "restore ${backup.sites.size}" }
    override fun checkApp() { done += "check app" }
    override fun installApp() { done += "install app" }
}
