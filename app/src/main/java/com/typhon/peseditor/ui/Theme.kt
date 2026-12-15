package com.typhon.peseditor.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.material3.LocalContentColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp

/** Every colour the editor draws comes from one of these. */
data class AppTheme(
    val id: String,
    val name: String,
    val background: Color,
    val backgroundAlt: Color,
    val surface: Color,
    val panel: Color,
    val panelHigh: Color,
    val border: Color,
    val accent: Color,
    val accentAlt: Color,
    val text: Color,
    val textMuted: Color,
    val textFaint: Color,
    val isLight: Boolean = false
) {
    /** A readable ink for text drawn on top of [accent]. */
    val onAccent: Color
        get() = if (luminance(accent) > 0.55f) Color(0xFF0A0A0A) else Color.White

    private fun luminance(c: Color): Float = 0.299f * c.red + 0.587f * c.green + 0.114f * c.blue
}

/**
 * The six football palettes. Pitch Emerald is the default.
 *
 * Each one is a night-match palette: a very dark background, a brighter panel layer for the
 * cards, and two accents. The text colours keep a high contrast against every panel.
 */
object Themes {

    /** Default: deep stadium turf, crisp pitch-line borders, emerald and gold accents. */
    val pitchEmerald = AppTheme(
        id = "pitch_emerald",
        name = "Pitch Emerald",
        background = Color(0xFF05100B),
        backgroundAlt = Color(0xFF081810),
        surface = Color(0xFF0A1C14),
        panel = Color(0xFF0C241A),
        panelHigh = Color(0xFF113020),
        border = Color(0xFF2A6047),
        accent = Color(0xFF2BE07F),
        accentAlt = Color(0xFFE8C25A),
        text = Color(0xFFE9FFF3),
        textMuted = Color(0xFFA6C9B7),
        textFaint = Color(0xFF6E9481)
    )

    /** Midnight indigo with royal purple and electric cyan accents. */
    val championsNight = AppTheme(
        id = "champions_night",
        name = "Champions Night",
        background = Color(0xFF070A1E),
        backgroundAlt = Color(0xFF0B0F2C),
        surface = Color(0xFF10143A),
        panel = Color(0xFF141A44),
        panelHigh = Color(0xFF1C2356),
        border = Color(0xFF3A3F86),
        accent = Color(0xFF8B5CFF),
        accentAlt = Color(0xFF22E6FF),
        text = Color(0xFFEDF0FF),
        textMuted = Color(0xFFAFB6E0),
        textFaint = Color(0xFF7B83B5)
    )

    /** Dark carbon panels with crimson stadium-flare accents. */
    val derbyCrimson = AppTheme(
        id = "derby_crimson",
        name = "Derby Crimson",
        background = Color(0xFF0A0708),
        backgroundAlt = Color(0xFF110D0E),
        surface = Color(0xFF161213),
        panel = Color(0xFF1C1718),
        panelHigh = Color(0xFF241D1E),
        border = Color(0xFF4A2B2F),
        accent = Color(0xFFFF3B4E),
        accentAlt = Color(0xFFFF8A3D),
        text = Color(0xFFFFF1F1),
        textMuted = Color(0xFFCFA9AC),
        textFaint = Color(0xFF96797C)
    )

    /** Deep navy, stadium white and championship gold: a World Cup final under lights. */
    val worldCupNight = AppTheme(
        id = "world_cup_night",
        name = "World Cup Night",
        background = Color(0xFF050B1C),
        backgroundAlt = Color(0xFF08122B),
        surface = Color(0xFF0C1834),
        panel = Color(0xFF102040),
        panelHigh = Color(0xFF16294F),
        border = Color(0xFF2C4670),
        accent = Color(0xFFF2C14E),
        accentAlt = Color(0xFFE9F1FF),
        text = Color(0xFFF3F7FF),
        textMuted = Color(0xFFB4C4DE),
        textFaint = Color(0xFF7E90AE)
    )

    /** Dark graphite with electric blue light beams and bright white pitch lines. */
    val stadiumLights = AppTheme(
        id = "stadium_lights",
        name = "Stadium Lights",
        background = Color(0xFF0A0C0F),
        backgroundAlt = Color(0xFF101418),
        surface = Color(0xFF151A20),
        panel = Color(0xFF1A2028),
        panelHigh = Color(0xFF212932),
        border = Color(0xFF33404E),
        accent = Color(0xFF3FA9FF),
        accentAlt = Color(0xFFEAF6FF),
        text = Color(0xFFF2F7FC),
        textMuted = Color(0xFFAEBECD),
        textFaint = Color(0xFF7A8B9B)
    )

    /** Black panels, championship gold and warm amber: the trophy room. */
    val legendaryGold = AppTheme(
        id = "legendary_gold",
        name = "Legendary Gold",
        background = Color(0xFF0B0906),
        backgroundAlt = Color(0xFF131009),
        surface = Color(0xFF181410),
        panel = Color(0xFF201A12),
        panelHigh = Color(0xFF2A2216),
        border = Color(0xFF4E3E22),
        accent = Color(0xFFE7B84B),
        accentAlt = Color(0xFFFF9E3D),
        text = Color(0xFFFFF7E8),
        textMuted = Color(0xFFD6C3A0),
        textFaint = Color(0xFF9C8A6C)
    )

    /** The six themes, in the order the switcher shows them. */
    val all = listOf(
        pitchEmerald,
        championsNight,
        derbyCrimson,
        worldCupNight,
        stadiumLights,
        legendaryGold
    )

    val default = pitchEmerald

    fun byId(id: String?): AppTheme = all.firstOrNull { it.id == id } ?: default
}

val LocalPalette = staticCompositionLocalOf { Themes.default }

/**
 * The accent of the selected game: blue for PES 2017, red for PES 2018, green for PES 2013.
 * The theme keeps the atmosphere; this accent marks the workspace.
 */
val LocalGameAccent = staticCompositionLocalOf { Color(0xFF2BE07F) }

private val DisplayFamily = FontFamily.SansSerif
private val MonoFamily = FontFamily.Monospace

val CyberTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = DisplayFamily, fontWeight = FontWeight.Black, fontSize = 42.sp,
        letterSpacing = (-0.5).sp
    ),
    headlineLarge = TextStyle(
        fontFamily = DisplayFamily, fontWeight = FontWeight.Bold, fontSize = 26.sp,
        letterSpacing = 0.2.sp
    ),
    headlineMedium = TextStyle(
        fontFamily = DisplayFamily, fontWeight = FontWeight.Bold, fontSize = 20.sp
    ),
    titleLarge = TextStyle(
        fontFamily = DisplayFamily, fontWeight = FontWeight.SemiBold, fontSize = 16.sp
    ),
    titleMedium = TextStyle(
        fontFamily = DisplayFamily, fontWeight = FontWeight.Medium, fontSize = 14.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = DisplayFamily, fontWeight = FontWeight.Normal, fontSize = 14.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = DisplayFamily, fontWeight = FontWeight.Normal, fontSize = 12.sp
    ),
    bodySmall = TextStyle(
        fontFamily = DisplayFamily, fontWeight = FontWeight.Normal, fontSize = 11.sp
    ),
    labelLarge = TextStyle(
        fontFamily = DisplayFamily, fontWeight = FontWeight.Bold, fontSize = 12.sp,
        letterSpacing = 1.4.sp
    ),
    labelMedium = TextStyle(
        fontFamily = MonoFamily, fontWeight = FontWeight.Medium, fontSize = 11.sp,
        letterSpacing = 0.8.sp, textAlign = TextAlign.Start
    ),
    labelSmall = TextStyle(
        fontFamily = MonoFamily, fontWeight = FontWeight.Normal, fontSize = 9.sp,
        letterSpacing = 1.sp
    )
)

val NumberStyle = TextStyle(fontFamily = MonoFamily, fontWeight = FontWeight.Bold, letterSpacing = 0.sp)

@Composable
fun TyphonTheme(theme: AppTheme = Themes.default, content: @Composable () -> Unit) {
    @Suppress("UNUSED_EXPRESSION")
    isSystemInDarkTheme()
    val scheme = if (theme.isLight) {
        lightColorScheme(
            primary = theme.accent,
            onPrimary = theme.onAccent,
            secondary = theme.accentAlt,
            background = theme.background,
            onBackground = theme.text,
            surface = theme.surface,
            onSurface = theme.text,
            surfaceVariant = theme.panel,
            onSurfaceVariant = theme.textMuted,
            error = Color(0xFFD32F2F)
        )
    } else {
        darkColorScheme(
            primary = theme.accent,
            onPrimary = theme.onAccent,
            secondary = theme.accentAlt,
            background = theme.background,
            onBackground = theme.text,
            surface = theme.surface,
            onSurface = theme.text,
            surfaceVariant = theme.panel,
            onSurfaceVariant = theme.textMuted,
            error = Color(0xFFFF3D71)
        )
    }
    CompositionLocalProvider(
        LocalPalette provides theme,
        LocalContentColor provides theme.text
    ) {
        MaterialTheme(colorScheme = scheme, typography = CyberTypography, content = content)
    }
}
