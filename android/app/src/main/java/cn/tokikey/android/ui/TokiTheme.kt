package cn.tokikey.android.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

data class BlinkAccent(val name: String, val hex: String, val color: Color)

val BLINK_ACCENTS = listOf(
    BlinkAccent("Fluent Sky", "#4A9EFF", Color(0xFF4A9EFF)),
    BlinkAccent("Iris Violet", "#8F70FA", Color(0xFF8F70FA)),
    BlinkAccent("Mint Teal", "#29C29E", Color(0xFF29C29E)),
    BlinkAccent("Warm Amber", "#F58F3D", Color(0xFFF58F3D)),
    BlinkAccent("Rose Coral", "#ED5C8A", Color(0xFFED5C8A)),
)

fun parseAccentColor(hex: String): Color =
    BLINK_ACCENTS.firstOrNull { it.hex.equals(hex, ignoreCase = true) }?.color ?: Color(0xFF4A9EFF)

data class BlinkPalette(
    val isDark: Boolean,
    val bg: Color,
    val card: Color,
    val cardBorder: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accent: Color,
    val accentSubtle: Color,
    val danger: Color,
    val ok: Color,
)

@Composable
fun rememberBlinkPalette(colorMode: String, accentHex: String, hasWallpaper: Boolean): BlinkPalette {
    val isDark = when (colorMode) {
        "dark" -> true
        "light" -> false
        else -> isSystemInDarkTheme()
    }
    val accent = parseAccentColor(accentHex)
    return if (isDark) {
        BlinkPalette(
            isDark = true,
            bg = Color(0xFF141518),
            card = if (hasWallpaper) Color(0xB820232C) else Color(0xFF1E212A),
            cardBorder = Color(0x22FFFFFF),
            textPrimary = Color(0xFFF7FAFF),
            textSecondary = Color(0xFFADB8C9),
            accent = accent,
            accentSubtle = accent.copy(alpha = 0.24f),
            danger = Color(0xFFE84545),
            ok = Color(0xFF34D399),
        )
    } else {
        BlinkPalette(
            isDark = false,
            bg = Color(0xFFF4F6FA),
            card = if (hasWallpaper) Color(0xCCFFFFFF) else Color(0xFFFFFFFF),
            cardBorder = Color(0x1A000000),
            textPrimary = Color(0xFF171C24),
            textSecondary = Color(0xFF5C6675),
            accent = accent,
            accentSubtle = accent.copy(alpha = 0.16f),
            danger = Color(0xFFD9384A),
            ok = Color(0xFF158F65),
        )
    }
}

@Composable
fun TokiKeyTheme(palette: BlinkPalette, content: @Composable () -> Unit) {
    val scheme = if (palette.isDark) {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = Color.White,
            background = palette.bg,
            surface = Color(0xFF1C1F27),
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary,
            error = palette.danger,
        )
    } else {
        lightColorScheme(
            primary = palette.accent,
            onPrimary = Color.White,
            background = palette.bg,
            surface = Color.White,
            onBackground = palette.textPrimary,
            onSurface = palette.textPrimary,
            error = palette.danger,
        )
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
