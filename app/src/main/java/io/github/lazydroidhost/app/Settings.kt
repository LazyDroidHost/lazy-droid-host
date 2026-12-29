package io.github.lazydroidhost.app

import android.content.Context
import android.provider.Settings
import androidx.core.content.edit
import io.github.lazydroidhost.app.deploy.Repo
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
) {
    val name get() = repo?.name ?: "New website"

    companion object {
        /** The website from before there could be several. Its files are in this folder. */
        const val FIRST = "main"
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
) {
    /** Without a key, nobody could open it. */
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

    /** Why the website with the ID [site] can't have [port], or null if it can. */
    fun portProblem(port: Int?, site: String?): String? {
        if (port == null || port !in PORTS) return "A port is a number from ${PORTS.first} to ${PORTS.last}."
        sites.firstOrNull { it.id != site && it.port == port }?.let { return "${it.name} uses this port." }
        return if (site != ADMIN && admin.enabled && admin.port == port) "The admin page uses this port." else null
    }

    /** The names of the web apps in the Runner with this [number]. */
    fun inRunner(number: Int): List<String> = sites.filter { it.runner == number }.map { it.name }

    /** Why [backup] can't be restored here, or null if it can. The admin page stays as it is, so its port has to be free. */
    fun restoreProblem(backup: HostSettings): String? = backup.copy(admin = admin).run {
        sites.firstOrNull { portProblem(it.port, it.id) != null }
            ?.let { "In this backup, ${it.name} has port ${it.port}, which the admin page uses here. Change the port of the admin page first." }
    }

    /** The generated one would put the token in any log that prints the settings. */
    override fun toString() = "HostSettings(sites=$sites, ownDomain=$ownDomain)"

    companion object {
        /** Not 8080, which SMS Gateway uses: both apps suit the same spare phone. */
        const val DEFAULT_PORT = 8090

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
            ),
            appUpdates = prefs.getString(APP_UPDATES, null).let { stored ->
                UpdateMode.entries.firstOrNull { it.name == stored } ?: UpdateMode.ASK
            },
            statistics = prefs.getBoolean(STATISTICS, true),
            appLogDays = prefs.getInt(APP_LOG_DAYS, HostSettings().appLogDays),
            siteLogDays = prefs.getInt(SITE_LOG_DAYS, HostSettings().siteLogDays),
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
        val settings = change(before)
        prefs.edit {
            putString(SITES, SitesCodec.encode(settings.sites))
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
        }
        _values.value = settings
        onChange(before, settings)
    }

    private companion object {
        const val SITES = "sites"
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
        const val SWITCHED_ON = "switched_on"
        const val SWITCHED_AT_BOOT = "switched_at_boot"
    }
}
