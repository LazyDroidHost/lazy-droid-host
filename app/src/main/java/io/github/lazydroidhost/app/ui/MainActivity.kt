package io.github.lazydroidhost.app.ui

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import io.github.lazydroidhost.app.HostApp
import io.github.lazydroidhost.app.service.Watchdog

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Light system bar icons always, since the app is always dark.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        val app = application as HostApp
        setContent {
            LazyDroidTheme { AppScreen(app) }
        }
    }

    override fun onResume() {
        super.onResume()
        // With the app on the screen, Android always allows it.
        Watchdog.revive(this, "because somebody opened the app")
    }
}
