package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.example.model.AppLanguage
import com.example.model.ThemeMode
import com.example.ui.i18n.LocalAppLanguage

data class LiquidGlassColors(
    val isDark: Boolean,
    val glassFill: Color,
    val glassFillStrong: Color,
    val glassHighlightTop: Color,
    val glassHighlightBottom: Color,
    val glassShadow: Color,
    val subtleText: Color,
    val safe: Color,
    val suspicious: Color,
    val danger: Color,
    val listening: Color
)

val LocalLiquidGlass = staticCompositionLocalOf {
    LiquidGlassColors(
        isDark = true,
        glassFill = Color(0xCC161618),
        glassFillStrong = Color(0xE61C1C1E),
        glassHighlightTop = Color(0x26FFFFFF),
        glassHighlightBottom = Color(0x0AFFFFFF),
        glassShadow = Color(0x88000000),
        subtleText = InkDarkSecondary,
        safe = AmanSafeGreen,
        suspicious = AmanSuspiciousAmber,
        danger = AmanDangerRed,
        listening = Color(0xFFE5E5EA)
    )
}

private val AmanDarkScheme = darkColorScheme(
    primary = AmanCyan,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF1C2430),
    onPrimaryContainer = Color(0xFFE5F0FF),
    secondary = AmanSafeGreen,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF142419),
    onSecondaryContainer = Color(0xFFD5F5DD),
    tertiary = AmanSuspiciousAmber,
    onTertiary = Color.Black,
    error = AmanDangerRed,
    onError = Color.White,
    background = DarkBgBase,
    onBackground = InkDarkPrimary,
    surface = DarkBgElevated,
    onSurface = InkDarkPrimary,
    surfaceVariant = DarkObsidianCard,
    onSurfaceVariant = InkDarkSecondary,
    outline = Color(0x24FFFFFF)
)

private val AmanLightScheme = lightColorScheme(
    primary = AmanCyanDeep,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCEBFF),
    onPrimaryContainer = Color(0xFF002D66),
    secondary = Color(0xFF248A3D),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD8F5DF),
    onSecondaryContainer = Color(0xFF0A3D17),
    tertiary = Color(0xFFD97706),
    onTertiary = Color.White,
    error = AmanDangerRed,
    onError = Color.White,
    background = LightBgBase,
    onBackground = InkLightPrimary,
    surface = LightBgElevated,
    onSurface = InkLightPrimary,
    surfaceVariant = Color(0xFFE5E5EA),
    onSurfaceVariant = InkLightSecondary,
    outline = Color(0x24000000)
)

@Composable
fun AmanTheme(
    themeMode: ThemeMode = ThemeMode.DARK,
    language: AppLanguage = AppLanguage.AR,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val colorScheme = if (isDark) AmanDarkScheme else AmanLightScheme
    val glass = if (isDark) {
        LiquidGlassColors(
            isDark = true,
            glassFill = Color(0xCC161618),
            glassFillStrong = Color(0xEB1C1C1E),
            glassHighlightTop = Color(0x24FFFFFF),
            glassHighlightBottom = Color(0x08FFFFFF),
            glassShadow = Color(0x99000000),
            subtleText = InkDarkSecondary,
            safe = AmanSafeGreen,
            suspicious = AmanSuspiciousAmber,
            danger = AmanDangerRed,
            listening = Color(0xFFE5E5EA)
        )
    } else {
        LiquidGlassColors(
            isDark = false,
            glassFill = Color(0xD9FFFFFF),
            glassFillStrong = Color(0xF2FFFFFF),
            glassHighlightTop = Color(0xFFFFFFFF),
            glassHighlightBottom = Color(0x18000000),
            glassShadow = Color(0x14000000),
            subtleText = InkLightSecondary,
            safe = Color(0xFF248A3D),
            suspicious = Color(0xFFD97706),
            danger = AmanDangerRed,
            listening = Color(0xFF1C1C1E)
        )
    }

    val direction = if (language == AppLanguage.AR) LayoutDirection.Rtl else LayoutDirection.Ltr

    CompositionLocalProvider(
        LocalAppLanguage provides language,
        LocalLayoutDirection provides direction,
        LocalLiquidGlass provides glass
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = amanTypography(language == AppLanguage.AR),
            content = content
        )
    }
}
