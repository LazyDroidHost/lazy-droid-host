package io.github.lazydroidhost.app

import android.content.Context
import android.provider.Settings
import androidx.core.content.edit
import io.github.lazydroidhost.app.deploy.Repo
import io.github.lazydroidhost.app.git.GitServer
import io.github.lazydroidhost.app.stats.VisitorIds
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.SecureRandom
import java.util.Base64

enum class UpdateMode { AUTOMATIC, ASK, OFF }

/** What the user chose for one website. [id] names its folder on disk and never changes. */
@Serializable
data class SiteSettings(
    val id: String,
    val port: Int,
    val repo: Repo? = null,
    val updates: UpdateMode = UpdateMode.AUTOMATIC,
    val singlePageApp: Boolean = false,
    /** Off: only this phone and the tunnels can connect. */
    val localNetwork: Boolean = false,
    /** Whether this website has a temporary address, through a tunnel of its own. */
    val temporary: Boolean = false,
    /** What was typed as the repository, but not installed yet. */
    val typedRepo: String = "",
    /** Which Runner a web app is in, from 1. It has the web app's data, so it stays the same. 0 until there is one. */
    val runner: Int = 0,
    /** Whether the local network has to use HTTPS. The tunnels don't need it: Cloudflare has its own. */
    val https: Boolean = false,
    /** For HTTPS, next to [port]. 0 until it was on for the first time. */
    val httpsPort: Int = 0,
    /** The ID of the certificate for HTTPS. Websites can share one. */
    val certificate: String? = null,
    /** Whether a web app may come without a signature. Only for the repository it was switched on for. */
    val allowUnsigned: Boolean = false,
    /** What the user calls it. If it's empty, it has the name of its repository. */
    val displayName: String = "",
    /**
     * Which data belongs to the web app of a repository, by the name of that in small letters. So a repository can get another name
     * without losing anything. One that isn't in here has its data under its own name, as all of them did up to version 1.2.
     */
    val data: Map<String, String> = emptyMap(),
    /** What [data] was before [repo] came, for as long as nothing from it was installed. */
    val dataBefore: Map<String, String>? = null,
) {
    val name get() = displayName.ifEmpty { repo?.name ?: "New website" }

    /** What the data and the settings of a web app from [repo] are kept under, on this phone and in its Runner. */
    fun dataOf(repo: String): String = repo.lowercase().let { data[it] ?: it }

    /**
     * Makes [new] the source of this website. With [keep], it's the same web app as the one from [before], and goes on with its data.
     * Without, it's another one and starts empty, with [free] as the name for its data. If nobody said, it gets what it had here before.
     * [installed] says whether there is a version from the repository of now.
     */
    fun withRepo(new: Repo, keep: Boolean?, before: String?, free: String, installed: Boolean = true): SiteSettings =
        if (repo == new) choose(new, keep, before, free) else withoutTrace(installed).run { copy(dataBefore = data).choose(new, keep, before, free) }

    /**
     * A repository of which nothing was [installed], for example because it has another key, must not keep a claim to the data of
     * another web app. Otherwise it would seem to be its own when somebody enters it again later.
     */
    fun withoutTrace(installed: Boolean): SiteSettings = copy(data = dataBefore.takeIf { !installed } ?: data, dataBefore = null)

    private fun choose(new: Repo, keep: Boolean?, before: String?, free: String): SiteSettings {
        val key = "$new".lowercase()
        val same = before?.lowercase() == key
        val own = when {
            same -> null
            keep == true && before != null -> dataOf(before)
            keep == false || (repo == null && key !in data) -> free
            else -> null
        }
        // Also the one that leaves is written down, so that it finds its data when it comes back.
        val known = if (before == null) data else data + (before.lowercase() to dataOf(before))
        return copy(repo = new, typedRepo = "", data = if (own == null) known else known + (key to own))
    }

    /** The repositories that were here before, and whose data here is another one than that of [live]. */
    fun earlier(live: String): List<String> = dataOf(live).let { now -> data.filter { (repo, own) -> own != now && repo != this.repo?.toString()?.lowercase() }.keys.sorted() }

    companion object {
        /** The website from before there could be several. Its files are in this folder. */
        const val FIRST = "main"

        const val LONGEST_NAME = 60

        /** Why a website can't be called [name], or null if it can. */
        fun nameProblem(name: String): String? = when {
            name.length > LONGEST_NAME -> "A name has up to $LONGEST_NAME characters."
            // Some of those turn the direction of text around. The one that joins emojis is fine.
            name.any { it.isISOControl() || (it != '\u200d' && Character.getType(it) == Character.FORMAT.toInt()) } -> "This name has a character that can't be used."
            else -> null
        }
    }
}

/** The admin page, for managing this phone from a browser or the command line. */
data class AdminSettings(
    val enabled: Boolean = false,
    /** Below the ports of the websites, which count up from [HostSettings.DEFAULT_PORT]. */
    val port: Int = 8089,
    val localNetwork: Boolean = false,
    /** Of the key that opens it. Nobody can read the key itself from here. */
    val keyHash: String? = null,
    /** Of a second key, for programs that only look. Null without one. */
    val readKeyHash: String? = null,
    /** The same as for a website. */
    val https: Boolean = false,
    val httpsPort: Int = 0,
    val certificate: String? = null,
) {
    /** Without a key, nobody could open it. The one that only looks isn't enough. */
    val open get() = enabled && keyHash != null
}

data class HostSettings(
    /** In the order the user wants to see them. */
    val sites: List<SiteSettings> = listOf(SiteSettings(SiteSettings.FIRST, DEFAULT_PORT)),
    /** Whether the tunnel for the user's own domain is on. All websites share it. */
    val ownDomain: Boolean = false,
    val tunnelToken: String? = null,
    val startWithPhone: Boolean = true,
    /** For new versions of this app. Not automatic at first: that needs a permission, and changes temporary addresses. */
    val appUpdates: UpdateMode = UpdateMode.ASK,
    /** Whether visits and the use of the phone are counted while the server runs. */
    val statistics: Boolean = true,
    /** How many days the log of the app goes back. */
    val appLogDays: Int = 30,
    /** The same for the logs of the websites. With 0, there are none. */
    val siteLogDays: Int = 7,
    val admin: AdminSettings = AdminSettings(),
    /** Where websites can come from, next to GitHub's releases. Without the passwords and keys. */
    val gitServers: List<GitServer> = emptyList(),
) {
    fun site(id: String) = sites.firstOrNull { it.id == id }

    fun withSite(id: String, change: (SiteSettings) -> SiteSettings) =
        copy(sites = sites.map { if (it.id == id) change(it) else it })

    /** Moves a website to [index], and the ones between by one place. Beyond the ends, it's the first or the last. */
    fun moved(id: String, index: Int): HostSettings {
        val site = site(id) ?: return this
        val others = sites - site
        return copy(sites = others.toMutableList().apply { add(index.coerceIn(0, others.size), site) })
    }

    /** The first port from [DEFAULT_PORT] up that no website has yet. */
    fun freePort(): Int = (DEFAULT_PORT..PORTS.last).first { portProblem(it, null) == null }

    /** A port in use: who has it, and whether it's the one for HTTPS. */
    private class Taken(val by: String, val name: String, val https: Boolean, val port: Int)

    private fun taken(): List<Taken> = sites.flatMap { site ->
        listOfNotNull(Taken(site.id, site.name, false, site.port), if (site.https) Taken(site.id, site.name, true, site.httpsPort) else null)
    } + if (!admin.enabled) emptyList() else listOfNotNull(
        Taken(ADMIN, "The admin page", false, admin.port), if (admin.https) Taken(ADMIN, "The admin page", true, admin.httpsPort) else null,
    )

    /** Why the website with the ID [site] can't have [port], or null if it can. With [https], it's about its second one. */
    fun portProblem(port: Int?, site: String?, https: Boolean = false): String? {
        if (port == null || port !in PORTS) return "A port is a number from ${PORTS.first} to ${PORTS.last}."
        val other = taken().firstOrNull { it.port == port && (it.by != site || it.https != https) } ?: return null
        return if (other.by == site) "It needs two ports, one for HTTPS and one for this phone and the tunnels." else "${other.name} uses this port."
    }

    /** A port for HTTPS, close to 8443, which many know. With the default ports, that of 8090 is 8490. */
    fun freeHttpsPort(port: Int, site: String?): Int =
        (sequenceOf(port + HTTPS_STEP) + (DEFAULT_PORT + HTTPS_STEP..PORTS.last).asSequence()).first { portProblem(it, site, https = true) == null }

    /** Gives everything a port for HTTPS that has just been switched on, if it has none yet or somebody else took it since [before]. */
    internal fun withHttpsPorts(before: HostSettings): HostSettings {
        var all = this
        for (site in sites) {
            if (!site.https || before.site(site.id)?.https == true && site.httpsPort != 0) continue
            if (all.portProblem(site.httpsPort, site.id, https = true) != null) all = all.withSite(site.id) { it.copy(httpsPort = all.freeHttpsPort(site.port, site.id)) }
        }
        val on = admin.enabled && admin.https
        if (on && (!before.admin.enabled || !before.admin.https || admin.httpsPort == 0) && all.portProblem(admin.httpsPort, ADMIN, https = true) != null) {
            all = all.copy(admin = admin.copy(httpsPort = all.freeHttpsPort(admin.port, ADMIN)))
        }
        return all
    }

    /** What uses the certificate with this [id]: the names of the websites, and the admin page. */
    fun usersOf(id: String): List<String> =
        sites.filter { it.certificate == id }.map { it.name } + if (admin.certificate == id) listOf("the admin page") else emptyList()

    /** The websites that come from the git server with this [id]. */
    fun sitesFrom(id: String): List<SiteSettings> = sites.filter { it.repo?.git?.server == id }

    /** The names of the web apps in the Runner with this [number]. */
    fun inRunner(number: Int): List<String> = sites.filter { it.runner == number }.map { it.name }

    /** Why [backup] can't be restored here, or null if it can. The admin page stays as it is, so its port has to be free. */
    fun restoreProblem(backup: HostSettings): String? = backup.copy(admin = admin).run {
        sites.firstNotNullOfOrNull { site ->
            val port = if (portProblem(site.port, site.id) != null) site.port else if (site.https && portProblem(site.httpsPort, site.id, https = true) != null) site.httpsPort else return@firstNotNullOfOrNull null
            "In this backup, ${site.name} has port $port, which the admin page uses here. Change the port of the admin page first."
        }
    }

    /** The generated one would put the token in any log that prints the settings. */
    override fun toString() = "HostSettings(sites=$sites, ownDomain=$ownDomain)"

    companion object {
        /** Not 8080, which SMS Gateway uses: both apps suit the same spare phone. */
        const val DEFAULT_PORT = 8090

        private const val HTTPS_STEP = 400

        /** Android doesn't let apps open the ports below 1024. */
        val PORTS = 1024..65535

        val APP_LOG_DAYS = 1..365
        val SITE_LOG_DAYS = 0..365

        /** Stands for the admin page where otherwise the ID of a website goes. No ID has a slash. */
        const val ADMIN = "/admin"
    }
}

/** Reads and writes the list of websites, also as versions up to beta 6 stored their only one. */
internal object SitesCodec {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    fun encode(sites: List<SiteSettings>): String = json.encodeToString(sites)

    fun decode(text: String): List<SiteSettings>? = runCatching { json.decodeFromString<List<SiteSettings>>(text) }.getOrNull()

    fun encodeServers(servers: List<GitServer>): String = json.encodeToString(servers)

    fun decodeServers(text: String): List<GitServer>? = runCatching { json.decodeFromString<List<GitServer>>(text) }.getOrNull()

    /** Hands the old switch for all websites on to each of them. */
    fun withLocalNetwork(sites: List<SiteSettings>, all: Boolean) = if (all) sites.map { it.copy(localNetwork = true) } else sites

    fun legacy(repo: String?, updates: String?, public: String?, port: Int, singlePageApp: Boolean) = SiteSettings(
        id = SiteSettings.FIRST,
        port = port,
        repo = repo?.let(Repo::parse),
        updates = UpdateMode.entries.firstOrNull { it.name == updates } ?: UpdateMode.AUTOMATIC,
        singlePageApp = singlePageApp,
        temporary = public == "TEMPORARY",
    )
}

/**
 * Whether the server should be running, with the websites if they are [awake], or else only for the admin page. A phone that
 * restarted since the last start is up to [startWithPhone]. Without a restart, it only stops when the user says so: Android
 * or an update may have ended the app.
 */
internal fun shouldRun(awake: Boolean, adminOpen: Boolean, restarted: Boolean, startWithPhone: Boolean) =
    (awake || adminOpen) && (!restarted || startWithPhone)

class SettingsStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("host", Context.MODE_PRIVATE)
    private val _values = MutableStateFlow(
        HostSettings(
            sites = (prefs.getString(SITES, null)?.let(SitesCodec::decode) ?: listOf(
                SitesCodec.legacy(
                    repo = prefs.getString("repo", null),
                    updates = prefs.getString("updates", null),
                    public = prefs.getString("public", null),
                    port = prefs.getInt("port", HostSettings.DEFAULT_PORT),
                    singlePageApp = prefs.getBoolean("single_page_app", false),
                ),
            )).let { SitesCodec.withLocalNetwork(it, prefs.getBoolean(OLD_LOCAL_NETWORK, false)) },
            ownDomain = prefs.getBoolean(OWN_DOMAIN, prefs.getString("public", null) == "OWN_DOMAIN"),
            tunnelToken = prefs.getString(TUNNEL_TOKEN, null)?.let(SecretBox::decrypt),
            startWithPhone = prefs.getBoolean(START_WITH_PHONE, true),
            admin = AdminSettings(
                enabled = prefs.getBoolean(ADMIN, false),
                port = prefs.getInt(ADMIN_PORT, AdminSettings().port),
                localNetwork = prefs.getBoolean(ADMIN_LOCAL_NETWORK, false),
                keyHash = prefs.getString(ADMIN_KEY_HASH, null),
                readKeyHash = prefs.getString(ADMIN_READ_KEY_HASH, null),
                https = prefs.getBoolean(ADMIN_HTTPS, false),
                httpsPort = prefs.getInt(ADMIN_HTTPS_PORT, 0),
                certificate = prefs.getString(ADMIN_CERTIFICATE, null),
            ),
            appUpdates = prefs.getString(APP_UPDATES, null).let { stored ->
                UpdateMode.entries.firstOrNull { it.name == stored } ?: UpdateMode.ASK
            },
            statistics = prefs.getBoolean(STATISTICS, true),
            appLogDays = prefs.getInt(APP_LOG_DAYS, HostSettings().appLogDays),
            siteLogDays = prefs.getInt(SITE_LOG_DAYS, HostSettings().siteLogDays),
            gitServers = prefs.getString(GIT_SERVERS, null)?.let(SitesCodec::decodeServers).orEmpty(),
        ),
    )
    val values: StateFlow<HostSettings> = _values.asStateFlow()

    /** Hears about every change, with the settings before and after it. */
    var onChange: (HostSettings, HostSettings) -> Unit = { _, _ -> }

    /** Whether the user wants the websites to be awake. Android can end the app at any time, and then it comes back like this. */
    val awake: Boolean get() = prefs.getBoolean(SWITCHED_ON, false)

    /** The user or the phone woke the websites up, or put them to sleep. Decides what comes back by itself. */
    fun switched(on: Boolean) = prefs.edit {
        putBoolean(SWITCHED_ON, on)
        putInt(SWITCHED_AT_BOOT, bootCount())
    }

    val shouldRun: Boolean
        get() = shouldRun(
            awake = awake,
            adminOpen = values.value.admin.open,
            // Versions up to beta 11 didn't store it. For them, the phone counts as not restarted.
            restarted = prefs.contains(SWITCHED_AT_BOOT) && prefs.getInt(SWITCHED_AT_BOOT, 0) != bootCount(),
            startWithPhone = values.value.startWithPhone,
        )

    /**
     * Makes numbers out of the addresses of visitors. Created once, and never in a backup: with it, somebody could try all
     * addresses and find out whose number it is. If the phone lost it, visitors from before count again as new ones.
     */
    val visitorSalt: ByteArray by lazy {
        val stored = prefs.getString(VISITOR_SALT, null)?.let(SecretBox::decrypt)
            ?.let { runCatching { Base64.getDecoder().decode(it) }.getOrNull() }
        stored ?: ByteArray(VisitorIds.SALT_BYTES).also { salt ->
            SecureRandom().nextBytes(salt)
            // If the Keystore doesn't work, this one lasts until the app ends.
            runCatching { prefs.edit { putString(VISITOR_SALT, SecretBox.encrypt(Base64.getEncoder().encodeToString(salt))) } }
        }
    }

    /** How often this phone was started. */
    fun bootCount() = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)

    /** Changes the newest settings, so two changes at the same time don't undo each other. */
    @Synchronized
    fun update(change: (HostSettings) -> HostSettings) {
        val before = _values.value
        val settings = change(before).withHttpsPorts(before)
        prefs.edit {
            putString(SITES, SitesCodec.encode(settings.sites))
            putString(GIT_SERVERS, SitesCodec.encodeServers(settings.gitServers))
            putBoolean(OWN_DOMAIN, settings.ownDomain)
            if (settings.tunnelToken != before.tunnelToken) {
                putString(TUNNEL_TOKEN, settings.tunnelToken?.let(SecretBox::encrypt))
            }
            remove(OLD_LOCAL_NETWORK) // Now stored with each website.
            putBoolean(START_WITH_PHONE, settings.startWithPhone)
            putString(APP_UPDATES, settings.appUpdates.name)
            putBoolean(STATISTICS, settings.statistics)
            putInt(APP_LOG_DAYS, settings.appLogDays)
            putInt(SITE_LOG_DAYS, settings.siteLogDays)
            putBoolean(ADMIN, settings.admin.enabled)
            putInt(ADMIN_PORT, settings.admin.port)
            putBoolean(ADMIN_LOCAL_NETWORK, settings.admin.localNetwork)
            putString(ADMIN_KEY_HASH, settings.admin.keyHash)
            putString(ADMIN_READ_KEY_HASH, settings.admin.readKeyHash)
            putBoolean(ADMIN_HTTPS, settings.admin.https)
            putInt(ADMIN_HTTPS_PORT, settings.admin.httpsPort)
            putString(ADMIN_CERTIFICATE, settings.admin.certificate)
        }
        _values.value = settings
        onChange(before, settings)
    }

    private companion object {
        const val SITES = "sites"
        const val GIT_SERVERS = "git_servers"
        const val OWN_DOMAIN = "own_domain"
        const val TUNNEL_TOKEN = "tunnel_token"

        /** Up to beta 8, one switch for all websites. */
        const val OLD_LOCAL_NETWORK = "local_network"

        const val START_WITH_PHONE = "start_with_phone"
        const val APP_UPDATES = "app_updates"
        const val STATISTICS = "statistics"
        const val APP_LOG_DAYS = "app_log_days"
        const val SITE_LOG_DAYS = "site_log_days"
        const val VISITOR_SALT = "visitor_salt"
        const val ADMIN = "admin"
        const val ADMIN_PORT = "admin_port"
        const val ADMIN_LOCAL_NETWORK = "admin_local_network"
        const val ADMIN_KEY_HASH = "admin_key_hash"
        const val ADMIN_READ_KEY_HASH = "admin_read_key_hash"
        const val ADMIN_HTTPS = "admin_https"
        const val ADMIN_HTTPS_PORT = "admin_https_port"
        const val ADMIN_CERTIFICATE = "admin_certificate"
        const val SWITCHED_ON = "switched_on"
        const val SWITCHED_AT_BOOT = "switched_at_boot"
    }
}
