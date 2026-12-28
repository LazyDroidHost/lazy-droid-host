package io.github.lazydroidhost.app

import android.content.Context
import androidx.core.content.edit
import io.github.lazydroidhost.app.deploy.Repo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class UpdateMode { AUTOMATIC, ASK, OFF }

enum class PublicMode { OFF, TEMPORARY, OWN_DOMAIN }

data class HostSettings(
    val repo: Repo? = null,
    val updates: UpdateMode = UpdateMode.AUTOMATIC,
    val public: PublicMode = PublicMode.OFF,
    val tunnelToken: String? = null,
    val port: Int = DEFAULT_PORT,
    /** Off: only this phone, and later the tunnel, can connect. */
    val localNetwork: Boolean = false,
    val singlePageApp: Boolean = false,
    val startWithPhone: Boolean = true,
) {
    /** The generated one would put the token in any log that prints the settings. */
    override fun toString() = "HostSettings(repo=$repo, updates=$updates, public=$public, port=$port)"

    companion object {
        /** Not 8080, which SMS Gateway uses: both apps suit the same spare phone. */
        const val DEFAULT_PORT = 8090

        /** Android doesn't let apps open the ports below 1024. */
        val PORTS = 1024..65535
    }
}

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("host", Context.MODE_PRIVATE)
    private val _values = MutableStateFlow(
        HostSettings(
            repo = prefs.getString(REPO, null)?.let(Repo::parse),
            updates = UpdateMode.entries.firstOrNull { it.name == prefs.getString(UPDATES, null) } ?: UpdateMode.AUTOMATIC,
            public = PublicMode.entries.firstOrNull { it.name == prefs.getString(PUBLIC, null) } ?: PublicMode.OFF,
            tunnelToken = prefs.getString(TUNNEL_TOKEN, null)?.let(SecretBox::decrypt),
            port = prefs.getInt(PORT, HostSettings.DEFAULT_PORT),
            localNetwork = prefs.getBoolean(LOCAL_NETWORK, false),
            singlePageApp = prefs.getBoolean(SINGLE_PAGE_APP, false),
            startWithPhone = prefs.getBoolean(START_WITH_PHONE, true),
        ),
    )
    val values: StateFlow<HostSettings> = _values.asStateFlow()

    /** Whether the server was started and not stopped since. Decides if it comes back after a restart. */
    var switchedOn: Boolean
        get() = prefs.getBoolean(SWITCHED_ON, false)
        set(value) = prefs.edit { putBoolean(SWITCHED_ON, value) }

    fun save(settings: HostSettings) {
        prefs.edit {
            putString(REPO, settings.repo?.toString())
            putString(UPDATES, settings.updates.name)
            putString(PUBLIC, settings.public.name)
            if (settings.tunnelToken != _values.value.tunnelToken) {
                putString(TUNNEL_TOKEN, settings.tunnelToken?.let(SecretBox::encrypt))
            }
            putInt(PORT, settings.port)
            putBoolean(LOCAL_NETWORK, settings.localNetwork)
            putBoolean(SINGLE_PAGE_APP, settings.singlePageApp)
            putBoolean(START_WITH_PHONE, settings.startWithPhone)
        }
        _values.value = settings
    }

    private companion object {
        const val REPO = "repo"
        const val UPDATES = "updates"
        const val PUBLIC = "public"
        const val TUNNEL_TOKEN = "tunnel_token"
        const val PORT = "port"
        const val LOCAL_NETWORK = "local_network"
        const val SINGLE_PAGE_APP = "single_page_app"
        const val START_WITH_PHONE = "start_with_phone"
        const val SWITCHED_ON = "switched_on"
    }
}
