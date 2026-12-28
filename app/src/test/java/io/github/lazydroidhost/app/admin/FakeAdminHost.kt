package io.github.lazydroidhost.app.admin

import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.Problem
import io.github.lazydroidhost.app.SiteSettings
import io.github.lazydroidhost.app.deploy.DeployStatus
import io.github.lazydroidhost.app.deploy.Repo
import io.github.lazydroidhost.app.service.ServerState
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
    val done = mutableListOf<String>()

    override fun change(edit: (HostSettings) -> HostSettings) { settings = edit(settings) }
    override fun phone() = PhoneJson("Pixel", "16", 80, true, 30.5, 1_000_000)
    override fun localAddresses() = listOf("192.0.2.5")

    override fun site(id: String) = settings.site(id)?.let {
        SiteStatus(deploys[id] ?: DeployStatus(), servers[id] ?: ServerState.Running(it.port, it.localNetwork), temporary[id] ?: TunnelState.Off)
    }

    override fun addSite(): String {
        settings = settings.copy(sites = settings.sites + SiteSettings("new", settings.freePort()))
        return "new"
    }

    override fun removeSite(id: String) { settings = settings.copy(sites = settings.sites.filter { it.id != id }) }
    override fun install(id: String, repo: Repo) {
        done += "install $repo"
        settings = settings.withSite(id) { it.copy(repo = repo) }
    }

    override fun check(id: String, repo: Repo, install: Boolean) { done += "check $id $repo $install" }
    override fun activate(id: String, versionId: String) { done += "activate $id $versionId" }
    override fun restore(backup: HostSettings) { done += "restore ${backup.sites.size}" }
    override fun checkApp() { done += "check app" }
    override fun installApp() { done += "install app" }
}
