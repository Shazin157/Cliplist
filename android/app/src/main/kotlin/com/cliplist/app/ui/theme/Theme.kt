package com.cliplist.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import com.cliplist.app.data.ThemeMode

private val LightColorScheme = lightColorScheme(
    primary = LightNordicPalette.coralPrimary,
    onPrimary = Color.White,
    primaryContainer = LightNordicPalette.coralSoft,
    onPrimaryContainer = LightNordicPalette.coralPrimary,
    secondary = LightNordicPalette.cobaltSecondary,
    onSecondary = Color.White,
    secondaryContainer = LightNordicPalette.cobaltSoft,
    onSecondaryContainer = LightNordicPalette.cobaltSecondary,
    tertiary = LightNordicPalette.offlineText,
    onTertiary = Color.White,
    tertiaryContainer = LightNordicPalette.offlineBg,
    onTertiaryContainer = LightNordicPalette.offlineText,
    background = LightNordicPalette.background,
    onBackground = LightNordicPalette.textPrimary,
    surface = LightNordicPalette.card,
    onSurface = LightNordicPalette.textPrimary,
    surfaceVariant = LightNordicPalette.cardAlt,
    onSurfaceVariant = LightNordicPalette.textMuted,
    outline = LightNordicPalette.border,
    outlineVariant = LightNordicPalette.divider,
    error = LightNordicPalette.errorText,
    onError = Color.White,
    errorContainer = LightNordicPalette.errorBg,
    onErrorContainer = LightNordicPalette.errorText,
)

private val DarkColorScheme = darkColorScheme(
    primary = DarkNordicPalette.coralPrimary,
    onPrimary = Color.White,
    primaryContainer = DarkNordicPalette.coralSoft,
    onPrimaryContainer = DarkNordicPalette.coralPrimary,
    secondary = DarkNordicPalette.cobaltSecondary,
    onSecondary = Color(0xFF0B1120),
    secondaryContainer = DarkNordicPalette.cobaltSoft,
    onSecondaryContainer = DarkNordicPalette.cobaltSecondary,
    tertiary = DarkNordicPalette.offlineText,
    onTertiary = Color(0xFF052E16),
    tertiaryContainer = DarkNordicPalette.offlineBg,
    onTertiaryContainer = DarkNordicPalette.offlineText,
    background = DarkNordicPalette.background,
    onBackground = DarkNordicPalette.textPrimary,
    surface = DarkNordicPalette.card,
    onSurface = DarkNordicPalette.textPrimary,
    surfaceVariant = DarkNordicPalette.cardAlt,
    onSurfaceVariant = DarkNordicPalette.textMuted,
    outline = DarkNordicPalette.border,
    outlineVariant = DarkNordicPalette.divider,
    error = DarkNordicPalette.errorText,
    onError = Color(0xFF450A0A),
    errorContainer = DarkNordicPalette.errorBg,
    onErrorContainer = DarkNordicPalette.errorText,
)

@Composable
fun ClipListTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    val isDark = when (themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val palette = if (isDark) DarkNordicPalette else LightNordicPalette
    val colorScheme = if (isDark) DarkColorScheme else LightColorScheme

    CompositionLocalProvider(LocalNordicPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            content = content,
        )
    }
}
