package io.github.lazydroidhost.app

import android.content.Context
import androidx.core.content.edit
import io.github.lazydroidhost.app.deploy.Repo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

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
) {
    val name get() = repo?.name ?: "New website"

    companion object {
        /** The website from before there could be several. Its files are in this folder. */
        const val FIRST = "main"
    }
}

data class HostSettings(
    val sites: List<SiteSettings> = listOf(SiteSettings(SiteSettings.FIRST, DEFAULT_PORT)),
    /** Whether the tunnel for the user's own domain is on. All websites share it. */
    val ownDomain: Boolean = false,
    val tunnelToken: String? = null,
    val startWithPhone: Boolean = true,
    /** For new versions of this app. Not automatic at first: that needs a permission, and changes temporary addresses. */
    val appUpdates: UpdateMode = UpdateMode.ASK,
) {
    fun site(id: String) = sites.firstOrNull { it.id == id }

    fun withSite(id: String, change: (SiteSettings) -> SiteSettings) =
        copy(sites = sites.map { if (it.id == id) change(it) else it })

    /** The first port from [DEFAULT_PORT] up that no website has yet. */
    fun freePort(): Int = (DEFAULT_PORT..PORTS.last).first { port -> sites.none { it.port == port } }

    /** The generated one would put the token in any log that prints the settings. */
    override fun toString() = "HostSettings(sites=$sites, ownDomain=$ownDomain)"

    companion object {
        /** Not 8080, which SMS Gateway uses: both apps suit the same spare phone. */
        const val DEFAULT_PORT = 8090

        /** Android doesn't let apps open the ports below 1024. */
        val PORTS = 1024..65535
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

class SettingsStore(context: Context) {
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
            appUpdates = prefs.getString(APP_UPDATES, null).let { stored ->
                UpdateMode.entries.firstOrNull { it.name == stored } ?: UpdateMode.ASK
            },
        ),
    )
    val values: StateFlow<HostSettings> = _values.asStateFlow()

    /** Whether the server was started and not stopped since. Decides if it comes back after a restart. */
    var switchedOn: Boolean
        get() = prefs.getBoolean(SWITCHED_ON, false)
        set(value) = prefs.edit { putBoolean(SWITCHED_ON, value) }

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
        }
        _values.value = settings
    }

    private companion object {
        const val SITES = "sites"
        const val OWN_DOMAIN = "own_domain"
        const val TUNNEL_TOKEN = "tunnel_token"

        /** Up to beta 8, one switch for all websites. */
        const val OLD_LOCAL_NETWORK = "local_network"

        const val START_WITH_PHONE = "start_with_phone"
        const val APP_UPDATES = "app_updates"
        const val SWITCHED_ON = "switched_on"
    }
}
