package io.github.lazydroidhost.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** The website's dark violet palette (site/style.css). */
private val Colors = darkColorScheme(
    primary = Color(0xFFA78BFA),
    onPrimary = Color(0xFF1E0B45),
    primaryContainer = Color(0xFF4C1D95),
    onPrimaryContainer = Color(0xFFEDE5FF),
    background = Color(0xFF0A0812),
    onBackground = Color(0xFFECE8F6),
    surface = Color(0xFF0A0812),
    onSurface = Color(0xFFECE8F6),
    onSurfaceVariant = Color(0xFFB0A7C6),
    surfaceContainerLow = Color(0xFF120E1E),
    surfaceContainer = Color(0xFF1B162B),
    surfaceContainerHigh = Color(0xFF201A33),
    surfaceContainerHighest = Color(0xFF201A33),
    outline = Color(0xFF5D5088),
    outlineVariant = Color(0xFF40365F),
)

/** Always dark, whatever the wallpaper or system theme. */
@Composable
fun LazyDroidTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Colors, content = content)
}
