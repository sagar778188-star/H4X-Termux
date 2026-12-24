package com.h4x.assistant.ui.theme

import android.app.Activity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

@Immutable
data class H4XPalette(
    val background: Color,
    val primary: Color,
    val secondary: Color,
    val divider: Color,
    val isDark: Boolean,
    val surface: Color = if (isDark) Color(0xFF0A1120) else Color(0xFFFFFFFF),
    val surfaceElevated: Color = if (isDark) Color(0xFF111C32) else Color(0xFFEEF3FA),
    val cardBorder: Color = if (isDark) Color(0xFF1D3557) else Color(0xFFD0DCEB),
    val accentCyan: Color = if (isDark) Color(0xFF00E5FF) else Color(0xFF007C91),
    val accentViolet: Color = if (isDark) Color(0xFF9B5CFF) else Color(0xFF5E3CE0),
    val accentMagenta: Color = if (isDark) Color(0xFFFF3D81) else Color(0xFFC2185B),
    val success: Color = if (isDark) Color(0xFF00F5A0) else Color(0xFF0B8A55),
    val warning: Color = if (isDark) Color(0xFFFFB020) else Color(0xFFB45309),
    val danger: Color = if (isDark) Color(0xFFFF4D6D) else Color(0xFFDC2626)
)

val DarkH4XPalette = H4XPalette(
    background = Color(0xFF04070E),
    primary = Color(0xFFEAF4FF),
    secondary = Color(0xFF7B95B5),
    divider = Color(0xFF192B45),
    isDark = true,
    surface = Color(0xFF0A1221),
    surfaceElevated = Color(0xFF101D33),
    cardBorder = Color(0xFF1E3A5F),
    accentCyan = Color(0xFF00E5FF),
    accentViolet = Color(0xFF9B5CFF),
    accentMagenta = Color(0xFFFF3D81),
    success = Color(0xFF00F5A0),
    warning = Color(0xFFFFB020),
    danger = Color(0xFFFF4D6D)
)

val LightH4XPalette = H4XPalette(
    background = Color(0xFFF3F7FC),
    primary = Color(0xFF0B1426),
    secondary = Color(0xFF516682),
    divider = Color(0xFFD2DFEE),
    isDark = false,
    surface = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFE6EEF8),
    cardBorder = Color(0xFFC7D8EC),
    accentCyan = Color(0xFF007C91),
    accentViolet = Color(0xFF5B3FE0),
    accentMagenta = Color(0xFFC2185B),
    success = Color(0xFF0B8A55),
    warning = Color(0xFFB45309),
    danger = Color(0xFFDC2626)
)

val LocalH4XPalette = staticCompositionLocalOf { DarkH4XPalette }

object H4XTypography {
    val bodyLight = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.1.sp
    )

    val bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 15.sp,
        lineHeight = 21.sp,
        letterSpacing = 0.1.sp
    )

    val titleLight = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = 0.3.sp
    )

    val statusMono = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        letterSpacing = 1.6.sp
    )

    val captionMono = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Normal,
        fontSize = 10.sp,
        letterSpacing = 1.2.sp
    )
}

@Composable
fun H4XTheme(
    isDark: Boolean,
    content: @Composable () -> Unit
) {
    val palette = if (isDark) DarkH4XPalette else LightH4XPalette
    val view = LocalView.current

    if (!view.isInEditMode) {
        SideEffect {
            val activity = view.context as? Activity ?: return@SideEffect
            val window = activity.window
            val bgArgb = palette.background.toArgb()
            window.statusBarColor = bgArgb
            window.navigationBarColor = bgArgb
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !isDark
            controller.isAppearanceLightNavigationBars = !isDark
        }
    }

    val materialColors = if (isDark) {
        darkColorScheme(
            primary = palette.accentCyan,
            onPrimary = Color(0xFF021018),
            background = palette.background,
            onBackground = palette.primary,
            surface = palette.surface,
            onSurface = palette.primary,
            secondary = palette.accentViolet,
            onSecondary = Color.White,
            outline = palette.cardBorder,
            error = palette.danger
        )
    } else {
        lightColorScheme(
            primary = palette.accentCyan,
            onPrimary = Color.White,
            background = palette.background,
            onBackground = palette.primary,
            surface = palette.surface,
            onSurface = palette.primary,
            secondary = palette.accentViolet,
            onSecondary = Color.White,
            outline = palette.cardBorder,
            error = palette.danger
        )
    }

    CompositionLocalProvider(LocalH4XPalette provides palette) {
        MaterialTheme(
            colorScheme = materialColors,
            content = content
        )
    }
}
