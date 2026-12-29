package io.github.lazydroidhost.app.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import io.github.lazydroidhost.app.HostApp
import io.github.lazydroidhost.app.service.Watchdog
import io.github.lazydroidhost.design.LazyDroidWindow

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as HostApp
        setContent {
            LazyDroidWindow(app.look) { AppScreen(app) }
        }
    }

    override fun onResume() {
        super.onResume()
        // With the app on the screen, Android always allows it.
        Watchdog.revive(this, "because somebody opened the app")
    }
}
