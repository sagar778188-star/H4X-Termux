package com.h4x.assistant.ui.theme

import android.app.Activity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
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
    val surface: Color = Color.Transparent,
    val surfaceElevated: Color = Color.Transparent,
    val cardBorder: Color = Color.Transparent,
    val accentCyan: Color = if (isDark) Color(0xFF00E5FF) else Color(0xFF007C91),
    val accentViolet: Color = if (isDark) Color(0xFFB388FF) else Color(0xFF5E3CE0),
    val accentMagenta: Color = if (isDark) Color(0xFFFF6B9D) else Color(0xFFC2185B),
    val success: Color = if (isDark) Color(0xFF00F5A0) else Color(0xFF0B8A55),
    val warning: Color = if (isDark) Color(0xFFFFC857) else Color(0xFFB45309),
    val danger: Color = if (isDark) Color(0xFFFF5C77) else Color(0xFFDC2626)
)

val DarkH4XPalette = H4XPalette(
    background = Color(0xFF000000),
    primary = Color(0xFFFFFFFF),
    secondary = Color(0xFFF0F4FA),
    divider = Color(0x33FFFFFF),
    isDark = true,
    surface = Color.Transparent,
    surfaceElevated = Color.Transparent,
    cardBorder = Color.Transparent,
    accentCyan = Color(0xFF4CF0FF),
    accentViolet = Color(0xFFC4A1FF),
    accentMagenta = Color(0xFFFF75A8),
    success = Color(0xFF4DFFB8),
    warning = Color(0xFFFFD166),
    danger = Color(0xFFFF6B81)
)

val LightH4XPalette = H4XPalette(
    background = Color(0xFFFFFFFF),
    primary = Color(0xFFFFFFFF),
    secondary = Color(0xFFF2F5FA),
    divider = Color(0x33FFFFFF),
    isDark = false,
    surface = Color.Transparent,
    surfaceElevated = Color.Transparent,
    cardBorder = Color.Transparent,
    accentCyan = Color(0xFF4CF0FF),
    accentViolet = Color(0xFFC4A1FF),
    accentMagenta = Color(0xFFFF75A8),
    success = Color(0xFF4DFFB8),
    warning = Color(0xFFFFD166),
    danger = Color(0xFFFF6B81)
)

val LocalH4XPalette = staticCompositionLocalOf { DarkH4XPalette }

/** Crisp double-strength shadow keeps floating text super readable over bright anime wallpapers with zero boxes. */
val TextDropShadow = Shadow(
    color = Color(0xE6000000),
    offset = Offset(0f, 1.5f),
    blurRadius = 11f
)

object H4XTypography {
    /** Default is false (clean normal sans-serif). Users can toggle Cursive in Settings anytime. */
    var useCursive by mutableStateOf(false)

    val activeFamily: FontFamily
        get() = if (useCursive) FontFamily.Cursive else FontFamily.SansSerif

    val bodyLight: TextStyle
        get() = if (useCursive) {
            TextStyle(
                fontFamily = activeFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 19.sp,
                lineHeight = 25.sp,
                letterSpacing = 0.2.sp,
                shadow = TextDropShadow
            )
        } else {
            TextStyle(
                fontFamily = activeFamily,
                fontWeight = FontWeight.Normal,
                fontSize = 15.sp,
                lineHeight = 21.sp,
                letterSpacing = 0.1.sp,
                shadow = TextDropShadow
            )
        }

    val bodyMedium: TextStyle
        get() = if (useCursive) {
            TextStyle(
                fontFamily = activeFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 20.sp,
                lineHeight = 26.sp,
                letterSpacing = 0.2.sp,
                shadow = TextDropShadow
            )
        } else {
            TextStyle(
                fontFamily = activeFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.5.sp,
                lineHeight = 21.sp,
                letterSpacing = 0.1.sp,
                shadow = TextDropShadow
            )
        }

    val titleLight: TextStyle
        get() = if (useCursive) {
            TextStyle(
                fontFamily = activeFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 26.sp,
                lineHeight = 32.sp,
                letterSpacing = 0.4.sp,
                shadow = TextDropShadow
            )
        } else {
            TextStyle(
                fontFamily = activeFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 21.sp,
                lineHeight = 27.sp,
                letterSpacing = 0.sp,
                shadow = TextDropShadow
            )
        }

    val statusMono: TextStyle
        get() = if (useCursive) {
            TextStyle(
                fontFamily = activeFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
                lineHeight = 20.sp,
                letterSpacing = 0.3.sp,
                shadow = TextDropShadow
            )
        } else {
            TextStyle(
                fontFamily = activeFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 13.5.sp,
                lineHeight = 18.sp,
                letterSpacing = 0.15.sp,
                shadow = TextDropShadow
            )
        }

    val captionMono: TextStyle
        get() = if (useCursive) {
            TextStyle(
                fontFamily = activeFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 14.sp,
                lineHeight = 18.sp,
                letterSpacing = 0.2.sp,
                shadow = TextDropShadow
            )
        } else {
            TextStyle(
                fontFamily = activeFamily,
                fontWeight = FontWeight.Normal,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                letterSpacing = 0.15.sp,
                shadow = TextDropShadow
            )
        }
}

private fun buildMaterialTypography(useCursive: Boolean): Typography {
    val family = if (useCursive) FontFamily.Cursive else FontFamily.SansSerif
    val base = Typography()
    return Typography(
        displayLarge = base.displayLarge.copy(fontFamily = family),
        displayMedium = base.displayMedium.copy(fontFamily = family),
        displaySmall = base.displaySmall.copy(fontFamily = family),
        headlineLarge = base.headlineLarge.copy(fontFamily = family),
        headlineMedium = base.headlineMedium.copy(fontFamily = family),
        headlineSmall = base.headlineSmall.copy(fontFamily = family),
        titleLarge = base.titleLarge.copy(fontFamily = family),
        titleMedium = base.titleMedium.copy(fontFamily = family),
        titleSmall = base.titleSmall.copy(fontFamily = family),
        bodyLarge = base.bodyLarge.copy(fontFamily = family),
        bodyMedium = base.bodyMedium.copy(fontFamily = family),
        bodySmall = base.bodySmall.copy(fontFamily = family),
        labelLarge = base.labelLarge.copy(fontFamily = family),
        labelMedium = base.labelMedium.copy(fontFamily = family),
        labelSmall = base.labelSmall.copy(fontFamily = family)
    )
}

@Composable
fun H4XTheme(
    isDark: Boolean,
    useCursive: Boolean = false,
    content: @Composable () -> Unit
) {
    H4XTypography.useCursive = useCursive
    val palette = if (isDark) DarkH4XPalette else LightH4XPalette
    val view = LocalView.current

    if (!view.isInEditMode) {
        SideEffect {
            val activity = view.context as? Activity ?: return@SideEffect
            val window = activity.window
            val bgArgb = Color.Transparent.toArgb()
            window.statusBarColor = bgArgb
            window.navigationBarColor = bgArgb
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = false
            controller.isAppearanceLightNavigationBars = false
        }
    }

    val materialColors = if (isDark) {
        darkColorScheme(
            primary = palette.accentCyan,
            onPrimary = Color.White,
            background = Color.Transparent,
            onBackground = palette.primary,
            surface = Color.Transparent,
            onSurface = palette.primary,
            secondary = palette.accentViolet,
            onSecondary = Color.White,
            outline = palette.divider,
            error = palette.danger
        )
    } else {
        lightColorScheme(
            primary = palette.accentCyan,
            onPrimary = Color.White,
            background = Color.Transparent,
            onBackground = palette.primary,
            surface = Color.Transparent,
            onSurface = palette.primary,
            secondary = palette.accentViolet,
            onSecondary = Color.White,
            outline = palette.divider,
            error = palette.danger
        )
    }

    val materialTypography = buildMaterialTypography(useCursive)

    CompositionLocalProvider(LocalH4XPalette provides palette) {
        MaterialTheme(
            colorScheme = materialColors,
            typography = materialTypography
        ) {
            // Re-key on font style change so every screen & cached TextStyle updates instantly.
            key(useCursive) {
                content()
            }
        }
    }
}
