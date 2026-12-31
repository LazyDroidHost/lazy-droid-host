package io.github.lazydroidhost.app.admin

import io.github.lazydroidhost.app.Backup
import io.github.lazydroidhost.app.BackupException
import io.github.lazydroidhost.app.HostSettings
import io.github.lazydroidhost.app.SiteSettings
import io.github.lazydroidhost.app.UpdateMode
import io.github.lazydroidhost.app.deploy.Activity
import io.github.lazydroidhost.app.deploy.GitPlace
import io.github.lazydroidhost.app.deploy.Repo
import io.github.lazydroidhost.app.git.GitAddress
import io.github.lazydroidhost.app.git.GitLogin
import io.github.lazydroidhost.app.git.GitServer
import io.github.lazydroidhost.app.logs.LogQuery
import io.github.lazydroidhost.app.program.ProgramState
import io.github.lazydroidhost.app.program.Runners
import io.github.lazydroidhost.app.service.ServerState
import io.github.lazydroidhost.app.service.problem
import io.github.lazydroidhost.app.site.Asked
import io.github.lazydroidhost.app.stats.StatsRange
import io.github.lazydroidhost.app.tunnel.TunnelState
import io.github.lazydroidhost.app.tunnel.TunnelToken
import io.github.lazydroidhost.app.tunnel.addressOf
import io.github.lazydroidhost.app.update.AppUpdateStep
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

/** A request with a valid key. [path] is what follows `/api/v1/`, in its parts. */
class AdminRequest(
    val method: String,
    val path: List<String>,
    val body: String = "",
    val connection: ConnectionJson = ConnectionJson(cloudflare = false, access = false),
    /** What follows a "?". */
    val query: Map<String, String> = emptyMap(),
    /** Whether the phone itself encrypted the way here. Not so through Cloudflare, see [ConnectionJson.cloudflare]. */
    val https: Boolean = false,
)

class AdminResponse(val status: Int, val json: String)

/** The request can't be done. The [message] is for the person who sent it. */
class AdminException(val status: Int, message: String) : Exception(message)

/**
 * What the admin page and the command line client can do. Documented in docs/API.md.
 *
 * The settings of the admin page itself are missing on purpose. Whoever finds a key can't use it to open further
 * doors, and nobody locks themselves out from far away. That's also why "stop" only puts the websites to sleep.
 */
class AdminApi(private val host: AdminHost, private val now: () -> Long = System::currentTimeMillis) {
    private val json = Json { encodeDefaults = true }

    fun handle(request: AdminRequest): AdminResponse = try {
        answer(request)
    } catch (e: AdminException) {
        failure(e.status, e.message.orEmpty())
    }

    fun failure(status: Int, message: String) = AdminResponse(status, json.encodeToString(ErrorJson(message)))

    private fun answer(request: AdminRequest): AdminResponse {
        // Before anything else, so that no address can forget it. A GET never changes anything.
        if (request.connection.readOnly && request.method != "GET") throw AdminException(403, "The read-only key can't change anything.")
        val path = request.path
        val id = path.getOrNull(1).orEmpty()
        return when (path.firstOrNull()) {
            "status" -> request.only(path.size == 1, "GET" to { ok(status(request.connection)) })
            "start", "stop" -> request.only(path.size == 1, "POST" to { host.switch(on = path[0] == "start"); ok(status(request.connection)) })
            "settings" -> request.only(
                path.size == 1,
                "GET" to { ok(settings()) },
                "PATCH" to { changeSettings(request); ok(settings()) },
            )
            "sites" -> when (path.size) {
                1 -> request.only(true, "GET" to { ok(sites()) }, "POST" to { AdminResponse(201, encode(add(request))) })
                2 -> request.only(
                    true,
                    "GET" to { ok(site(id)) },
                    "PATCH" to { changeSite(id, fields(request)); ok(site(id)) },
                    "DELETE" to { site(id); host.removeSite(id); AdminResponse(204, "") },
                )
                3 if path[2] == "stats" -> request.only(
                    true,
                    "GET" to { site(id); ok(host.stats(id, range(request))) },
                    "DELETE" to { site(id); host.clearStats(id); AdminResponse(204, "") },
                )
                3 if path[2] == "log" -> request.only(
                    true,
                    "GET" to { site(id); ok(host.log(id, logQuery(request))) },
                    "DELETE" to { site(id); host.clearLog(id); AdminResponse(204, "") },
                )
                3 if path[2] == "output" -> request.only(
                    true,
                    "GET" to {
                        // Programs like to print their first password or a link to log in. That would be a way to change something.
                        if (request.connection.readOnly) throw AdminException(403, "The read-only key can't see what a program printed.")
                        site(id)
                        ok(host.log(id, logQuery(request), output = true))
                    },
                    "DELETE" to { site(id); host.clearLog(id, output = true); AdminResponse(204, "") },
                )
                3 if path[2] == "app-settings" -> request.only(true, "PATCH" to { fillIn(id, fields(request)); ok(site(id)) })
                3 -> request.only(
                    path[2] in setOf("check", "install"),
                    "POST" to { host.check(id, repoOf(id), install = path[2] == "install"); accepted(site(id)) },
                )
                5 -> request.only(
                    path[2] == "versions" && path[4] == "activate",
                    "POST" to {
                        if (site(id).versions.none { it.id == path[3] }) throw AdminException(404, "This version isn't on the phone.")
                        host.activate(id, path[3])
                        accepted(site(id))
                    },
                )
                else -> throw notFound()
            }
            "stats" -> request.only(
                path.size == 1,
                "GET" to { ok(host.stats(null, range(request))) },
                "DELETE" to { host.clearStats(null); AdminResponse(204, "") },
            )
            "log" -> request.only(
                path.size == 1,
                "GET" to { ok(host.log(null, logQuery(request))) },
                "DELETE" to { host.clearLog(null); AdminResponse(204, "") },
            )
            "app" -> request.only(
                path.size == 2 && path[1] in setOf("check", "install"),
                "POST" to { if (path[1] == "install") installApp() else host.checkApp(); accepted(app()) },
            )
            "runners" -> request.only(path.size == 2 && path[1] == "update", "POST" to { updateRunners(); accepted(runnerUpdates()) })
            "backup" -> request.only(
                path.size == 1,
                "GET" to { AdminResponse(200, Backup.write(host.settings)) },
                "PUT" to { restore(request); ok(sites()) },
            )
            else -> throw notFound()
        }
    }

    private fun range(request: AdminRequest): StatsRange = request.query["range"].let { given ->
        if (given == null) StatsRange.DAY
        else StatsRange.of(given) ?: throw AdminException(400, "\"range\" has to be ${StatsRange.entries.joinToString(" or ") { it.id }}.")
    }

    private fun logQuery(request: AdminRequest): LogQuery {
        fun yesNo(name: String, otherwise: Boolean) = request.query[name]?.let {
            it.toBooleanStrictOrNull() ?: throw AdminException(400, "\"$name\" has to be true or false.")
        } ?: otherwise

        fun number(name: String, range: LongRange) = request.query[name]?.let {
            it.toLongOrNull()?.takeIf { given -> given in range } ?: throw AdminException(400, "\"$name\" has to be a number from ${range.first}" + if (range.last < Long.MAX_VALUE) " to ${range.last}." else ".")
        }
        return LogQuery(
            errors = yesNo("errors", false),
            bots = yesNo("bots", true),
            before = number("before", 1..Long.MAX_VALUE),
            after = number("after", 0..Long.MAX_VALUE) ?: 0,
            limit = number("limit", 1..1000L)?.toInt() ?: 100,
        )
    }

    private fun AdminRequest.only(exists: Boolean, vararg methods: Pair<String, () -> AdminResponse>): AdminResponse {
        if (!exists) throw notFound()
        val answer = methods.toMap()[method] ?: throw AdminException(405, "Use ${methods.joinToString(" or ") { it.first }} here.")
        return answer()
    }

    private fun notFound() = AdminException(404, "There is nothing at this address.")

    private inline fun <reified T> encode(value: T) = json.encodeToString(value)
    private inline fun <reified T> ok(value: T) = AdminResponse(200, encode(value))

    /** It has started, but goes on for a while. */
    private inline fun <reified T> accepted(value: T) = AdminResponse(202, encode(value))

    // Reading

    private fun status(connection: ConnectionJson) = StatusJson(
        time = now(),
        awake = host.awake,
        app = app(),
        phone = host.phone(),
        connection = connection,
        domain = domain(),
        settings = settings(),
        sites = sites(),
        problems = host.problems.map { ProblemJson(it.source.name.lowercase(), it.site, it.message, it.since, it.until) },
        runners = host.runners.toSortedMap().map { (number, version) -> RunnerJson(number, version, host.settings.sites.filter { it.runner == number }.map { it.id }) },
        runnerUpdates = runnerUpdates(),
        certificates = host.certificates.map { one ->
            CertificateJson(
                one.id, one.name, one.kind.id, one.material?.names.orEmpty(), one.expiresAt, one.material?.sha256Fingerprint,
                sites = host.settings.sites.filter { it.certificate == one.id }.map { it.id }, admin = host.settings.admin.certificate == one.id,
            )
        },
        gitServers = host.settings.gitServers.map { one ->
            GitServerJson(
                one.id, one.name, one.address, one.host, one.login.id, one.publicKey, ready = one.login == GitLogin.NONE || one.id in host.gitLogins,
                sites = host.settings.sitesFrom(one.id).map { it.id },
            )
        },
        usage = host.usage(),
    )

    private fun runnerUpdates() = RunnerUpdatesJson(
        Runners.NEWEST, host.runners.filterValues { it < Runners.NEWEST }.keys.sorted(), host.updatesAlone, host.updatingRunner, host.runnerProblem,
    )

    private fun app() = host.appUpdate.let { (step, record) ->
        AppJson(
            host.version,
            AppUpdateJson(
                available = record.available,
                alone = host.updatesAlone,
                activity = when (step) {
                    AppUpdateStep.Idle -> "idle"
                    AppUpdateStep.Checking -> "checking"
                    is AppUpdateStep.Downloading -> "downloading"
                    is AppUpdateStep.Installing -> "installing"
                },
                percent = (step as? AppUpdateStep.Downloading)?.percent,
                problem = record.problem,
                checkedAt = record.checkedAt,
            ),
        )
    }

    /** The tunnel takes a moment to follow the switch. What it says until then is no longer true. */
    private val domainState get() = if (host.settings.run { ownDomain && tunnelToken != null }) host.domain else TunnelState.Off
    private val routes get() = (domainState as? TunnelState.Connected)?.routes.orEmpty()

    private fun domain(): DomainJson {
        val settings = host.settings
        val state = domainState
        if (!settings.ownDomain || settings.tunnelToken == null) return DomainJson("off", null, emptyList())
        val routes = routes.map { route ->
            RouteJson("https://${route.hostname}", route.service, settings.sites.firstOrNull { route.leadsTo(it.port) }?.id)
        }
        val problem = problemOf(state)
        return DomainJson(
            when {
                state is TunnelState.Connected -> "connected"
                problem != null -> "problem"
                else -> "connecting"
            },
            problem, routes,
        )
    }

    private fun problemOf(state: TunnelState) = when (state) {
        TunnelState.Off, TunnelState.Connecting, is TunnelState.Connected -> null
        TunnelState.NotBundled -> "This phone's processor isn't supported."
        TunnelState.WaitingForNetwork -> "Waiting for a network."
        is TunnelState.Reconnecting -> state.reason ?: "Lost the connection to Cloudflare. Trying again."
    }

    private fun settings() = host.settings.let {
        SettingsJson(it.startWithPhone, nameOf(it.appUpdates), it.ownDomain, it.tunnelToken != null, it.statistics, it.appLogDays, it.siteLogDays)
    }

    private fun sites(): List<SiteJson> {
        val local = host.localAddresses()
        return host.settings.sites.mapNotNull { site(it, local) }
    }

    private fun site(id: String): SiteJson =
        host.settings.site(id)?.let { site(it, host.localAddresses()) } ?: throw AdminException(404, "There is no website with the ID $id.")

    private fun site(settings: SiteSettings, local: List<String>): SiteJson? {
        val status = host.site(settings.id) ?: return null
        val deploy = status.deploy
        // The record of another repository says nothing about this one.
        val record = deploy.record.takeIf { it.repo == settings.repo?.toString() }
        val activity = deploy.activity
        val runs = status.server is ServerState.Running
        val sizes = host.versionSizes(settings.id)
        val recent = host.stats(settings.id, StatsRange.DAY).total
        return SiteJson(
            id = settings.id,
            name = settings.name,
            displayName = settings.displayName.ifEmpty { null },
            position = host.settings.sites.indexOfFirst { it.id == settings.id } + 1,
            repo = settings.repo?.toString(),
            gitServer = settings.repo?.git?.server,
            branch = settings.repo?.git?.branch,
            movedTo = record?.movedTo,
            earlierRepos = host.earlier(settings.id),
            port = settings.port,
            updates = nameOf(settings.updates),
            singlePageApp = settings.singlePageApp,
            localNetwork = settings.localNetwork,
            temporaryAddress = settings.temporary,
            https = settings.https,
            httpsPort = settings.httpsPort.takeIf { it != 0 },
            certificate = settings.certificate,
            allowUnsigned = settings.allowUnsigned,
            unsigned = record?.unsignedTag,
            live = deploy.live?.tag,
            available = record?.available,
            versions = deploy.versions.map { VersionJson(it.folder, it.tag, it.repo, it.installedAt, it == deploy.live, sizes[it.folder], it.warning) },
            addresses = if (!runs) emptyList() else listOfNotNull(
                routes.addressOf(settings.port)?.let { AddressJson("domain", it) },
                (status.temporary as? TunnelState.Connected)?.url?.let { AddressJson("temporary", it) },
            ) + local.mapNotNull { (status.server as ServerState.Running).url(it) }.map { AddressJson("local", it) },
            activity = when (activity) {
                Activity.Idle -> "idle"
                Activity.Checking -> "checking"
                is Activity.Downloading -> "downloading"
                is Activity.Unpacking -> "unpacking"
            },
            percent = (activity as? Activity.Downloading)?.percent,
            checkedAt = record?.checkedAt,
            problems = listOfNotNull(
                status.server?.problem,
                if (settings.https && settings.localNetwork) host.certificates.firstOrNull { it.id == settings.certificate }?.problem(now()) else null,
                record?.problem,
                if (settings.temporary && runs) problemOf(status.temporary) else null,
                problemOf(status.program),
            ),
            last24h = RecentJson(recent.requests, recent.visitors, recent.views, recent.bytes),
            diskBytes = sizes.values.sum(),
            program = deploy.live?.takeIf { it.isProgram }?.let { program(status.program, settings, it.signer, deploy.trial?.back == false) },
            appSettings = host.asked(settings.id)?.let(::appSettings),
        )
    }

    private fun appSettings(asked: Asked) = AppSettingsJson(
        asked.version.tag, asked.waiting,
        asked.settings.map {
            AppSettingJson(
                it.name, it.label, it.help, it.type, it.choices, it.required, it.isSecret, it.generate, it.fallback,
                filled = it.name in asked.filled, value = if (it.isSecret) null else asked.values[it.name],
            )
        },
    )

    private fun program(state: ProgramState, settings: SiteSettings, signer: String?, trial: Boolean) = ProgramJson(
        state = when (state) {
            ProgramState.Off -> "off"
            is ProgramState.NeedsRunner -> "needs-runner"
            is ProgramState.NeedsSettings -> "needs-settings"
            ProgramState.Starting -> "starting"
            is ProgramState.Running -> "running"
            is ProgramState.Resting -> "resting"
        },
        runner = settings.runner.takeIf { it != 0 } ?: (state as? ProgramState.NeedsRunner)?.number,
        runnerVersion = settings.runner.takeIf { it != 0 }?.let(host.runners::get),
        canChooseRunner = settings.runner == 0,
        signer = signer,
        trial = trial,
    )

    private fun problemOf(state: ProgramState) = when (state) {
        ProgramState.Off, ProgramState.Starting, is ProgramState.Running -> null
        is ProgramState.NeedsRunner ->
            if (state.number == null) "All Runners are taken. Choose one that this web app shares with another one."
            else "This web app needs Runner ${state.number}. Somebody has to install it on the phone."
        is ProgramState.NeedsSettings -> "This web app can't start yet. Fill in its settings: ${state.missing.joinToString()}."
        is ProgramState.Resting -> "${state.reason} It starts again by itself."
    }

    // Changing

    private fun add(request: AdminRequest): SiteJson {
        val fields = fields(request)
        if ("repo" !in fields) throw AdminException(400, "\"repo\" is missing.")
        edits(null, fields) // Fails here, before there is half a website.
        val id = host.addSite()
        changeSite(id, fields)
        return site(id)
    }

    private fun changeSite(id: String, fields: JsonObject) {
        if (host.settings.site(id) == null) site(id)
        val edits = edits(id, fields)
        val position = fields["position"]?.let { position(it, id) }
        val before = host.settings.site(id)
        val after = before?.let { edits.fold(it) { site, edit -> edit(site) } }
        if (after != null && after.https && host.certificates.none { it.id == after.certificate } && (!before.https || after.certificate != before.certificate)) {
            throw AdminException(409, "HTTPS needs a certificate. Choose one of those on the phone, or add one there first, under Connect.")
        }
        host.change { all ->
            val changed = all.withSite(id) { site -> edits.fold(site) { before, edit -> edit(before) } }
            if (position == null) changed else changed.moved(id, position - 1)
        }
        fields["runner"]?.let { host.chooseRunner(id, runner(it, id)) }
        // Last, because this uses the settings.
        val allowUnsigned = fields["allowUnsigned"]?.let { yesNo("allowUnsigned", it) }
        val repo = repo(id, fields)
        val keepData = fields["keepData"]?.let { yesNo("keepData", it) }
        if (repo != null) host.install(id, repo, allowUnsigned, keepData) else if (allowUnsigned != null) host.allowUnsigned(id, allowUnsigned)
    }

    /** The answers can be numbers and the like, because that's how somebody may think of them. Null takes one back. */
    private fun fillIn(id: String, fields: JsonObject) {
        site(id)
        if (host.asked(id) == null) throw AdminException(409, "This website has no web app with settings.")
        val changes = fields.mapValues { (name, value) ->
            if (value is JsonNull) "" else (value as? JsonPrimitive)?.content ?: throw AdminException(400, "\"$name\" has to be text.")
        }
        try {
            host.fillIn(id, changes)
        } catch (e: IllegalArgumentException) {
            throw AdminException(400, e.message.orEmpty())
        }
    }

    /** Checks all fields first, so a request with a mistake changes nothing. */
    private fun edits(id: String?, fields: JsonObject): List<(SiteSettings) -> SiteSettings> = fields.map { (name, value) ->
        when (name) {
            "repo", "gitServer", "branch" -> { repo(id, fields); { site -> site } }
            "position" -> { position(value, id); { site -> site } }
            "runner" -> { runner(value, id); { site -> site } }
            "allowUnsigned" -> { yesNo(name, value); { site -> site } }
            "keepData" -> {
                yesNo(name, value)
                if ("repo" !in fields) throw AdminException(400, "\"keepData\" only goes together with \"repo\".");
                { site -> site }
            }
            "displayName" -> name(value).let { new -> { site -> site.copy(displayName = new) } }
            "https" -> yesNo(name, value).let { on -> { site -> site.copy(https = on) } }
            "httpsPort" -> {
                val port = (value as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
                host.settings.portProblem(port, id, https = true)?.let { throw AdminException(400, it) };
                { site -> site.copy(httpsPort = port!!) }
            }
            "certificate" -> certificate(value).let { certificate -> { site -> site.copy(certificate = certificate) } }
            "port" -> {
                val port = (value as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
                host.settings.portProblem(port, id)?.let { throw AdminException(400, it) };
                { site -> site.copy(port = port!!) }
            }
            "updates" -> mode(name, value).let { mode -> { site -> site.copy(updates = mode) } }
            "singlePageApp" -> yesNo(name, value).let { on -> { site -> site.copy(singlePageApp = on) } }
            "localNetwork" -> yesNo(name, value).let { on -> { site -> site.copy(localNetwork = on) } }
            "temporaryAddress" -> yesNo(name, value).let { on -> { site -> site.copy(temporary = on) } }
            else -> throw AdminException(400, "\"$name\" isn't a setting of a website.")
        }
    }

    private fun changeSettings(request: AdminRequest) {
        val edits = fields(request).map { (name, value) ->
            val edit: (HostSettings) -> HostSettings = when (name) {
                "startWithPhone" -> yesNo(name, value).let { on -> { all -> all.copy(startWithPhone = on) } }
                "appUpdates" -> mode(name, value).let { mode -> { all -> all.copy(appUpdates = mode) } }
                "statistics" -> yesNo(name, value).let { on -> { all -> all.copy(statistics = on) } }
                "appLogDays" -> days(name, value, HostSettings.APP_LOG_DAYS).let { days -> { all -> all.copy(appLogDays = days) } }
                "siteLogDays" -> days(name, value, HostSettings.SITE_LOG_DAYS).let { days -> { all -> all.copy(siteLogDays = days) } }
                "ownDomain" -> yesNo(name, value).let { on ->
                    if (!on) keepConnection(request);
                    { all -> all.copy(ownDomain = on) }
                }
                "tunnelToken" -> {
                    keepConnection(request)
                    // Without encryption, anybody on the network could read the key and the token.
                    if (!request.https) throw AdminException(403, "Changing the tunnel token needs HTTPS on the local network, or the phone itself.")
                    val token = if (value is JsonNull) null else {
                        TunnelToken.find(text(name, value)) ?: throw AdminException(400, "This isn't a complete tunnel token.")
                    };
                    { all -> all.copy(tunnelToken = token) }
                }
                else -> throw AdminException(400, "\"$name\" isn't a setting.")
            }
            edit
        }
        host.change { all -> edits.fold(all) { before, edit -> edit(before) } }
    }

    private fun restore(request: AdminRequest) {
        val backup = try {
            Backup.read(request.body)
        } catch (e: BackupException) {
            throw AdminException(400, e.message.orEmpty())
        }
        if (!backup.ownDomain && host.settings.ownDomain) keepConnection(request)
        host.settings.restoreProblem(backup)?.let { throw AdminException(400, it) }
        host.restore(backup)
    }

    private fun installApp() {
        if (host.appUpdate.record.available == null) throw AdminException(409, "There is no newer version. Check first.")
        if (!host.updatesAlone) {
            throw AdminException(
                409,
                "Somebody has to tap Update on the phone. It works from here with Android 12 or newer, once the app may install apps.",
            )
        }
        host.installApp()
    }

    private fun updateRunners() {
        if (runnerUpdates().outdated.isEmpty()) throw AdminException(409, "All Runners are up to date.")
        if (!host.updatesAlone) {
            throw AdminException(
                409,
                "Somebody has to tap Update on the phone, at the top of Websites. It works from here with Android 12 or newer, once the app may install apps.",
            )
        }
        host.updateRunners()
    }

    /** Whoever comes through the tunnel would cut themselves off, with no way back but the phone. */
    private fun keepConnection(request: AdminRequest) {
        if (request.connection.cloudflare) {
            throw AdminException(409, "This would cut the connection you're using. Do it on the phone, or from its local network.")
        }
    }

    private fun repoOf(id: String): Repo {
        site(id)
        return host.settings.site(id)?.repo ?: throw AdminException(409, "This website has no repository yet.")
    }

    private fun fields(request: AdminRequest): JsonObject = try {
        json.parseToJsonElement(request.body) as? JsonObject
    } catch (_: SerializationException) {
        null
    } ?: throw AdminException(400, "The request needs a JSON object.")

    /**
     * The repository that a website gets, or null if the [fields] say nothing about it. Without "gitServer", an address leads to the one
     * with that host, and "owner/repo" to GitHub's releases.
     */
    private fun repo(id: String?, fields: JsonObject): Repo? {
        if (listOf("repo", "gitServer", "branch").none { it in fields }) return null
        val now = id?.let(host.settings::site)?.repo
        val typed = fields["repo"]?.let { text("repo", it) }?.trim() ?: now?.toString() ?: throw AdminException(400, "\"repo\" is missing.")
        val given = fields["gitServer"]
        val branch = fields["branch"]?.let { text("branch", it) }?.trim()
        val same = typed == now?.toString()
        val address = GitAddress.parse(typed)?.takeIf { it.path.isNotEmpty() }
        val server = when {
            given is JsonNull -> null
            given != null -> gitServer(text("gitServer", given))
            same -> now?.git?.server?.let(::gitServer)
            address == null || Repo.parse(typed) != null -> null
            else -> host.settings.gitServers.firstOrNull { it.id == now?.git?.server && it.host == address.host } ?: host.settings.gitServers.firstOrNull { it.host == address.host }
                ?: throw AdminException(400, "There is no git server ${address.host} on the phone. Add it there first, under Settings.")
        }
        if (server == null) {
            if (branch != null) throw AdminException(400, "\"branch\" is only for a git server. GitHub's releases have none.")
            return Repo.parse(if (same && now?.git != null) now.path else typed) ?: throw AdminException(400, "\"repo\" has to look like owner/repo.")
        }
        if (address != null && address.host != server.host) throw AdminException(400, "$typed isn't on ${server.host}.")
        val place = GitPlace(server.id, server.host, branch ?: now?.takeIf { it.git != null && same }?.git?.branch ?: GitPlace.BRANCH)
        if (!GitPlace.isBranch(place.branch)) throw AdminException(400, "\"branch\" has to be the name of a branch.")
        return Repo.parse(address?.path ?: typed, place) ?: throw AdminException(400, "\"repo\" has to look like owner/repo.")
    }

    /** By its ID, or by its name, which people know better. */
    private fun gitServer(wanted: String): GitServer = host.settings.gitServers.run {
        firstOrNull { it.id == wanted } ?: firstOrNull { it.name.equals(wanted, ignoreCase = true) }
            ?: throw AdminException(400, "There is no git server \"$wanted\" on the phone. " + if (isEmpty()) "Add it there first, under Settings." else "There is ${joinToString(" and ") { it.name }}.")
    }

    private fun days(name: String, value: JsonElement, range: IntRange) =
        (value as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull?.takeIf { it in range }
            ?: throw AdminException(400, "\"$name\" has to be a number from ${range.first} to ${range.last}.")

    private fun position(value: JsonElement, id: String?): Int {
        // One that is still to be added counts too.
        val last = host.settings.sites.size + if (id == null) 1 else 0
        return (value as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull?.takeIf { it in 1..last }
            ?: throw AdminException(400, "\"position\" has to be a number from 1 to $last.")
    }

    private fun runner(value: JsonElement, id: String?): Int {
        val number = (value as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull?.takeIf { it in Runners.ALL }
            ?: throw AdminException(400, "\"runner\" has to be a number from ${Runners.ALL.first} to ${Runners.ALL.last}.")
        val now = id?.let(host.settings::site)?.runner ?: 0
        if (now != 0 && now != number) {
            throw AdminException(409, "The data of this web app is in Runner $now. For another one, remove it and add it again, which deletes its data.")
        }
        return number
    }

    /** By its ID, or by its name, which people know better. */
    private fun certificate(value: JsonElement): String {
        val wanted = text("certificate", value)
        return (host.certificates.firstOrNull { it.id == wanted } ?: host.certificates.firstOrNull { it.name.equals(wanted, ignoreCase = true) })?.id
            ?: throw AdminException(400, "There is no certificate \"$wanted\" on the phone." + if (host.certificates.isEmpty()) "" else " There is ${host.certificates.joinToString(" and ") { it.name }}.")
    }

    /** Null or an empty text goes back to the name of the repository. */
    private fun name(value: JsonElement): String {
        val name = if (value is JsonNull) "" else text("displayName", value).trim()
        SiteSettings.nameProblem(name)?.let { throw AdminException(400, it) }
        return name
    }

    private fun text(name: String, value: JsonElement) =
        (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: throw AdminException(400, "\"$name\" has to be text.")

    private fun yesNo(name: String, value: JsonElement) =
        (value as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull ?: throw AdminException(400, "\"$name\" has to be true or false.")

    private fun mode(name: String, value: JsonElement) = UpdateMode.entries.firstOrNull { nameOf(it) == text(name, value) }
        ?: throw AdminException(400, "\"$name\" has to be ${UpdateMode.entries.joinToString(" or ", transform = ::nameOf)}.")

    private fun nameOf(mode: UpdateMode) = mode.name.lowercase()
}
