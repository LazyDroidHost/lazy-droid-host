package io.github.lazydroidhost.design

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.core.content.edit
import androidx.core.graphics.drawable.toDrawable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What the user chose. [AUTO] follows the device. */
enum class Look(val title: String) { AUTO("Auto"), DARK("Dark"), LIGHT("Light") }

/** Remembers the [Look] on this device. */
class LookStore(context: Context) {
    private val prefs = context.getSharedPreferences("look", Context.MODE_PRIVATE)
    private val _look = MutableStateFlow(Look.entries.firstOrNull { it.name == prefs.getString("look", null) } ?: Look.AUTO)
    val look: StateFlow<Look> = _look.asStateFlow()

    fun choose(look: Look) {
        prefs.edit { putString("look", look.name) }
        _look.value = look
    }
}

/** The website's palette (site/style.css of LazyDroidHost): violet on almost black. */
private val Dark = darkColorScheme(
    primary = Color(0xFFA78BFA),
    onPrimary = Color(0xFF1E0B45),
    primaryContainer = Color(0xFF4C1D95),
    onPrimaryContainer = Color(0xFFEDE5FF),
    secondaryContainer = Color(0xFF4C1D95),
    onSecondaryContainer = Color(0xFFEDE5FF),
    background = Color(0xFF0A0812),
    onBackground = Color(0xFFECE8F6),
    surface = Color(0xFF0A0812),
    onSurface = Color(0xFFECE8F6),
    surfaceVariant = Color(0xFF332A4D),
    onSurfaceVariant = Color(0xFFB0A7C6),
    surfaceContainerLowest = Color(0xFF0A0812),
    surfaceContainerLow = Color(0xFF130F20),
    surfaceContainer = Color(0xFF141021),
    surfaceContainerHigh = Color(0xFF201A33),
    surfaceContainerHighest = Color(0xFF1B162B),
    outline = Color(0xFF6F668A),
    outlineVariant = Color(0xFF352C50),
    error = Color(0xFFFF8F8F),
)

/** The light side of the same palette. */
private val Light = lightColorScheme(
    primary = Color(0xFF6D28D9),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE2D6FF),
    onPrimaryContainer = Color(0xFF3B0F86),
    secondaryContainer = Color(0xFFE2D6FF),
    onSecondaryContainer = Color(0xFF3B0F86),
    background = Color(0xFFFAF9FD),
    onBackground = Color(0xFF1B1528),
    surface = Color(0xFFFAF9FD),
    onSurface = Color(0xFF1B1528),
    surfaceVariant = Color(0xFFE3DCF2),
    onSurfaceVariant = Color(0xFF554C69),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF4F1FB),
    surfaceContainer = Color(0xFFF1EEF9),
    surfaceContainerHigh = Color.White,
    surfaceContainerHighest = Color.White,
    outline = Color(0xFF8F86A6),
    outlineVariant = Color(0xFFD6CFE8),
    error = Color(0xFFB3261E),
)

/** The colors that Material has no name for. */
@Immutable
class Palette(
    val dark: Boolean,
    /** The header, and what is on it. */
    val head: Color, val onHead: Color, val onHeadMuted: Color, val droid: Color, val eyes: Color,
    /** The same while something sleeps or doesn't answer. Grey, because nothing is happening there. */
    val asleepHead: Color, val onAsleepMuted: Color, val asleepDroid: Color, val asleepEyes: Color,
    /** For small things that are asleep: icons, rings and lines. */
    val asleep: Color,
    /** One for each website, in this order. In a ring, the last one also stands out from the first. Checked for color blindness. */
    val series: List<Color>,
    /** The same websites as a tile with a white letter. */
    val tiles: List<Color>,
    /** What isn't singled out, and the empty part of a ring or bar. */
    val rest: Color, val track: Color,
    /** Only for good and bad news, always with a symbol and a word. */
    val good: Color, val warn: Color,
)

private val Tiles = listOf(Color(0xFF7C5CE8), Color(0xFFB87700), Color(0xFF2A78D6), Color(0xFF159A69))

private fun palette(dark: Boolean, companion: Boolean) = if (dark) Palette(
    dark = true,
    head = Color(0xFF3B1A78), onHead = Color(0xFFEDE5FF), onHeadMuted = Color(0xFFD3C5F3),
    droid = if (companion) Color(0xFFC4B0FF) else Color.White, eyes = if (companion) Color(0xFF1E0B45) else Color(0xFF4C1D95),
    asleepHead = Color(0xFF4A4A52), onAsleepMuted = Color(0xFFD0D0D6), asleepDroid = Color(0xFFB9B9C2), asleepEyes = Color(0xFF33333A),
    asleep = Color(0xFF6B6B75),
    series = listOf(Color(0xFF8B6CF0), Color(0xFFC98500), Color(0xFF3987E5), Color(0xFF1BAF7A)), tiles = Tiles,
    rest = Color(0xFF6F668A), track = Color(0xFF332A4D),
    good = Color(0xFF4ADE80), warn = Color(0xFFFBBF4A),
) else Palette(
    dark = false,
    head = Color(0xFF5B21B6), onHead = Color.White, onHeadMuted = Color(0xFFE4D9FF),
    droid = if (companion) Color(0xFFC9B6FF) else Color.White, eyes = if (companion) Color(0xFF2A0D63) else Color(0xFF5B21B6),
    asleepHead = Color(0xFF6B6B75), onAsleepMuted = Color(0xFFECECF0), asleepDroid = Color(0xFFDCDCE1), asleepEyes = Color(0xFF4A4A52),
    asleep = Color(0xFF74747E),
    series = Tiles, tiles = Tiles,
    rest = Color(0xFF8F86A6), track = Color(0xFFE3DCF2),
    good = Color(0xFF15803D), warn = Color(0xFFA16207),
)

/** Titles in the font of the website and the logo. Everything else is in the font of the device. */
@OptIn(ExperimentalTextApi::class)
private val Titles = FontFamily(listOf(FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).map { Font(R.font.space_grotesk, it, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight))) })

private val Type = Typography().run {
    copy(
        headlineSmall = headlineSmall.copy(fontFamily = Titles, fontWeight = FontWeight.SemiBold),
        titleLarge = titleLarge.copy(fontFamily = Titles, fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.copy(fontFamily = Titles, fontWeight = FontWeight.SemiBold),
    )
}

private val LocalPalette = staticCompositionLocalOf { palette(dark = true, companion = false) }

/** The [Palette] of the theme around it. */
val palette: Palette @Composable get() = LocalPalette.current

/** The color of the website at [place] in the list, from 0. All after the last color share one. */
@Composable
fun siteColor(place: Int): Color = palette.series.getOrNull(place) ?: palette.rest

@Composable
fun Look.isDark(): Boolean = when (this) {
    Look.AUTO -> isSystemInDarkTheme()
    Look.DARK -> true
    Look.LIGHT -> false
}

/** The whole look of an app. The [companion] has a violet droid instead of a white one. */
@Composable
fun LazyDroidTheme(dark: Boolean, companion: Boolean = false, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalPalette provides palette(dark, companion)) {
        MaterialTheme(colorScheme = if (dark) Dark else Light, typography = Type, content = content)
    }
}

/** [LazyDroidTheme] for a whole activity, with the bars of the system in fitting colors. */
@Composable
fun ComponentActivity.LazyDroidWindow(store: LookStore, companion: Boolean = false, content: @Composable () -> Unit) {
    val look by store.look.collectAsStateWithLifecycle()
    val dark = look.isDark()
    DisposableEffect(dark) {
        val clear = android.graphics.Color.TRANSPARENT
        enableEdgeToEdge(
            // Always white symbols at the top: the header under them is dark in both looks.
            statusBarStyle = SystemBarStyle.dark(clear),
            navigationBarStyle = if (dark) SystemBarStyle.dark(clear) else SystemBarStyle.light(clear, clear),
        )
        // What shows for a moment while the window changes its size.
        window.setBackgroundDrawable((if (dark) Dark else Light).background.toArgb().toDrawable())
        onDispose { }
    }
    LazyDroidTheme(dark, companion, content)
}
