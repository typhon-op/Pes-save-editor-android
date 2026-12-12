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

object Themes {
    val midnightBlue = AppTheme(
        id = "midnight_blue",
        name = "Midnight Blue",
        background = Color(0xFF060A18),
        backgroundAlt = Color(0xFF0A1026),
        surface = Color(0xFF0C1430),
        panel = Color(0xFF101B3A),
        panelHigh = Color(0xFF16244A),
        border = Color(0xFF24365F),
        accent = Color(0xFF4F8CFF),
        accentAlt = Color(0xFF8A6BFF),
        text = Color(0xFFE8EEFF),
        textMuted = Color(0xFF93A5C8),
        textFaint = Color(0xFF5B6E92)
    )

    val emeraldGreen = AppTheme(
        id = "emerald_green",
        name = "Emerald Green",
        background = Color(0xFF04100B),
        backgroundAlt = Color(0xFF071812),
        surface = Color(0xFF081B14),
        panel = Color(0xFF0B2119),
        panelHigh = Color(0xFF0F2B21),
        border = Color(0xFF1E4A39),
        accent = Color(0xFF22E07A),
        accentAlt = Color(0xFF22B8CF),
        text = Color(0xFFE6FFF3),
        textMuted = Color(0xFF8FBBA8),
        textFaint = Color(0xFF5B8474)
    )

    val crimsonRed = AppTheme(
        id = "crimson_red",
        name = "Crimson Red",
        background = Color(0xFF120406),
        backgroundAlt = Color(0xFF1A070A),
        surface = Color(0xFF200A0E),
        panel = Color(0xFF280D13),
        panelHigh = Color(0xFF331117),
        border = Color(0xFF5A2028),
        accent = Color(0xFFFF3B5C),
        accentAlt = Color(0xFFFF8A3D),
        text = Color(0xFFFFEDF0),
        textMuted = Color(0xFFC79AA3),
        textFaint = Color(0xFF8E6570)
    )

    val royalPurple = AppTheme(
        id = "royal_purple",
        name = "Royal Purple",
        background = Color(0xFF0C0617),
        backgroundAlt = Color(0xFF120A22),
        surface = Color(0xFF160C2A),
        panel = Color(0xFF1C1035),
        panelHigh = Color(0xFF261545),
        border = Color(0xFF3E2A66),
        accent = Color(0xFFB06BFF),
        accentAlt = Color(0xFFFF6BD6),
        text = Color(0xFFF3ECFF),
        textMuted = Color(0xFFA995C7),
        textFaint = Color(0xFF746193)
    )

    val cyberCyan = AppTheme(
        id = "cyber_cyan",
        name = "Cyber Cyan",
        background = Color(0xFF05070C),
        backgroundAlt = Color(0xFF080C14),
        surface = Color(0xFF0B1119),
        panel = Color(0xFF0E1620),
        panelHigh = Color(0xFF121C28),
        border = Color(0xFF1B2A3A),
        accent = Color(0xFF00E5FF),
        accentAlt = Color(0xFF7C4DFF),
        text = Color(0xFFE7F1FF),
        textMuted = Color(0xFF7E90A6),
        textFaint = Color(0xFF4A5A6E)
    )

    val sunsetOrange = AppTheme(
        id = "sunset_orange",
        name = "Sunset Orange",
        background = Color(0xFF140704),
        backgroundAlt = Color(0xFF1D0B06),
        surface = Color(0xFF22100A),
        panel = Color(0xFF2A140C),
        panelHigh = Color(0xFF351A10),
        border = Color(0xFF5A2C18),
        accent = Color(0xFFFF8A3D),
        accentAlt = Color(0xFFFF4D6D),
        text = Color(0xFFFFF0E6),
        textMuted = Color(0xFFD3A38A),
        textFaint = Color(0xFF96684F)
    )

    val graphiteDark = AppTheme(
        id = "graphite_dark",
        name = "Graphite Dark",
        background = Color(0xFF0A0B0C),
        backgroundAlt = Color(0xFF101214),
        surface = Color(0xFF141618),
        panel = Color(0xFF191C1F),
        panelHigh = Color(0xFF212529),
        border = Color(0xFF2E343A),
        accent = Color(0xFFC3CBD6),
        accentAlt = Color(0xFF7E8894),
        text = Color(0xFFF2F5F8),
        textMuted = Color(0xFF9AA4AF),
        textFaint = Color(0xFF6A747F)
    )

    val pureBlack = AppTheme(
        id = "pure_black",
        name = "Pure Black",
        background = Color(0xFF000000),
        backgroundAlt = Color(0xFF050505),
        surface = Color(0xFF0A0A0A),
        panel = Color(0xFF0D0D0D),
        panelHigh = Color(0xFF141414),
        border = Color(0xFF262626),
        accent = Color(0xFFFFFFFF),
        accentAlt = Color(0xFFB3B3B3),
        text = Color(0xFFFFFFFF),
        textMuted = Color(0xFFA6A6A6),
        textFaint = Color(0xFF6E6E6E)
    )

    val silverLight = AppTheme(
        id = "silver_light",
        name = "Silver Light",
        background = Color(0xFFF2F5FA),
        backgroundAlt = Color(0xFFE9EEF6),
        surface = Color(0xFFFFFFFF),
        panel = Color(0xFFFFFFFF),
        panelHigh = Color(0xFFF1F5FB),
        border = Color(0xFFD3DDEA),
        accent = Color(0xFF1F6FEB),
        accentAlt = Color(0xFF6E56CF),
        text = Color(0xFF0F172A),
        textMuted = Color(0xFF4B5A70),
        textFaint = Color(0xFF8492A6),
        isLight = true
    )

    val goldEdition = AppTheme(
        id = "gold_edition",
        name = "Gold Edition",
        background = Color(0xFF0D0A03),
        backgroundAlt = Color(0xFF141006),
        surface = Color(0xFF171204),
        panel = Color(0xFF1D1707),
        panelHigh = Color(0xFF26200C),
        border = Color(0xFF4A3C14),
        accent = Color(0xFFE7B84B),
        accentAlt = Color(0xFFFFD98A),
        text = Color(0xFFFFF6DD),
        textMuted = Color(0xFFC9B98C),
        textFaint = Color(0xFF8C7C52)
    )

    val all = listOf(
        midnightBlue,
        emeraldGreen,
        crimsonRed,
        royalPurple,
        cyberCyan,
        sunsetOrange,
        graphiteDark,
        pureBlack,
        silverLight,
        goldEdition
    )

    val default = cyberCyan

    fun byId(id: String?): AppTheme = all.firstOrNull { it.id == id } ?: default
}

val LocalPalette = staticCompositionLocalOf { Themes.default }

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
