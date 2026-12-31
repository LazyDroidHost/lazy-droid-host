package io.github.lazydroidhost.app.logs

import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.SiteSettings
import io.github.lazydroidhost.app.UpdateMode

/** What somebody changed in the settings. [site] is the ID of the website, or null if it's about the app. */
internal data class Change(val site: String?, val text: String)

/** Says in words what is different [after] a change. Never has the token or the key in it. */
internal fun changes(before: HostSettings, after: HostSettings): List<Change> = buildList {
    fun <T> app(old: T, new: T, text: (T) -> String) { if (old != new) add(Change(null, text(new))) }

    val old = before.sites.associateBy { it.id }
    for (site in before.sites) if (after.site(site.id) == null) add(Change(null, "The website ${site.name} was removed."))
    for (site in after.sites) {
        val was = old[site.id]
        if (was == null) add(Change(site.id, "Added, on port ${site.port}."))
        changes(was ?: SiteSettings(site.id, site.port), site).forEach { add(Change(site.id, it)) }
    }
    val stayed = after.sites.map { it.id }.filter { it in old }
    if (before.sites.map { it.id }.filter { it in stayed } != stayed) add(Change(null, "The websites have another order."))

    val servers = before.gitServers.associateBy { it.id }
    for (server in before.gitServers) if (after.gitServers.none { it.id == server.id }) add(Change(null, "The git server ${server.name} was removed."))
    for (server in after.gitServers) {
        val was = servers[server.id]
        when {
            was == null -> add(Change(null, "There is a new git server, ${server.name}."))
            was.name != server.name -> add(Change(null, "The git server ${was.name} is called ${server.name} now."))
            was != server -> add(Change(null, "The git server ${server.name} has another login, or another fingerprint."))
        }
    }

    app(before.ownDomain, after.ownDomain) { "Your own domain: ${onOff(it)}." }
    app(before.tunnelToken, after.tunnelToken) { if (it == null) "The tunnel token was removed." else "There is a new tunnel token." }
    app(before.startWithPhone, after.startWithPhone) { "Start with the phone: ${onOff(it)}." }
    app(before.appUpdates, after.appUpdates) { "New versions of the app: ${words(it)}." }
    app(before.statistics, after.statistics) { "Statistics: ${onOff(it)}." }
    app(before.appLogDays, after.appLogDays) { "The log of the app is kept for ${days(it)}." }
    app(before.siteLogDays, after.siteLogDays) { if (it == 0) "Logs of the websites: off." else "The logs of the websites are kept for ${days(it)}." }
    app(before.admin.enabled, after.admin.enabled) { "Admin page: ${onOff(it)}." }
    app(before.admin.port, after.admin.port) { "Admin page: port $it." }
    app(before.admin.localNetwork, after.admin.localNetwork) { "Admin page on the local network: ${onOff(it)}." }
    app(before.admin.https, after.admin.https) { "Admin page with HTTPS: ${onOff(it)}." }
    if (after.admin.https) {
        app(before.admin.httpsPort, after.admin.httpsPort) { "Admin page: port $it for HTTPS." }
        app(before.admin.certificate, after.admin.certificate) { "The admin page has another certificate." }
    }
    app(before.admin.keyHash, after.admin.keyHash) { "The admin page has a new key." }
    app(before.admin.readKeyHash, after.admin.readKeyHash) { if (it == null) "The read-only key was removed." else "There is a new read-only key." }
}

private fun changes(before: SiteSettings, after: SiteSettings): List<String> = buildList {
    if (after.repo != before.repo) add("Repository: ${after.repo}${after.repo?.git?.let { ", branch ${it.branch}" }.orEmpty()}.")
    if (after.displayName != before.displayName) add(if (after.displayName.isEmpty()) "It has the name of its repository again." else "It's called ${after.displayName} now.")
    if (after.port != before.port) add("Port: ${after.port} instead of ${before.port}.")
    if (after.updates != before.updates) add("New releases: ${words(after.updates)}.")
    if (after.singlePageApp != before.singlePageApp) add("Single-page app: ${onOff(after.singlePageApp)}.")
    if (after.localNetwork != before.localNetwork) add("Local network: ${onOff(after.localNetwork)}.")
    if (after.https != before.https) add("HTTPS: ${onOff(after.https)}.")
    if (after.https && after.httpsPort != before.httpsPort) add("Port for HTTPS: ${after.httpsPort}.")
    if (after.https && after.certificate != before.certificate) add("Another certificate for HTTPS.")
    if (after.allowUnsigned != before.allowUnsigned) add("Unsigned releases: ${if (after.allowUnsigned) "allowed" else "refused"}.")
    if (after.runner != before.runner && after.runner != 0) add("Runs in Runner ${after.runner}.")
    if (after.temporary != before.temporary) add("Temporary address: ${onOff(after.temporary)}.")
}

private fun onOff(on: Boolean) = if (on) "on" else "off"
internal fun days(count: Int) = if (count == 1) "1 day" else "$count days"
private fun words(mode: UpdateMode) = when (mode) {
    UpdateMode.AUTOMATIC -> "install automatically"
    UpdateMode.ASK -> "ask first"
    UpdateMode.OFF -> "don't check"
}
