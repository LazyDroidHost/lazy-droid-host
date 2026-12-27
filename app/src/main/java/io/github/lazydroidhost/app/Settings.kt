package io.github.lazydroidhost.app

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class HostSettings(
    val port: Int = DEFAULT_PORT,
    /** Off: only this phone, and later the tunnel, can connect. */
    val localNetwork: Boolean = false,
    val singlePageApp: Boolean = false,
) {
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
            port = prefs.getInt(PORT, HostSettings.DEFAULT_PORT),
            localNetwork = prefs.getBoolean(LOCAL_NETWORK, false),
            singlePageApp = prefs.getBoolean(SINGLE_PAGE_APP, false),
        ),
    )
    val values: StateFlow<HostSettings> = _values.asStateFlow()

    fun save(settings: HostSettings) {
        prefs.edit {
            putInt(PORT, settings.port)
            putBoolean(LOCAL_NETWORK, settings.localNetwork)
            putBoolean(SINGLE_PAGE_APP, settings.singlePageApp)
        }
        _values.value = settings
    }

    private companion object {
        const val PORT = "port"
        const val LOCAL_NETWORK = "local_network"
        const val SINGLE_PAGE_APP = "single_page_app"
    }
}
