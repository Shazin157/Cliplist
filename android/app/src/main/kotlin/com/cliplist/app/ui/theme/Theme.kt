package com.cliplist.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val NordicColorScheme = lightColorScheme(
    primary = NordicColors.CoralPrimary,
    onPrimary = Color.White,
    primaryContainer = NordicColors.CoralSoft,
    onPrimaryContainer = NordicColors.CoralPrimary,
    secondary = NordicColors.CobaltSecondary,
    onSecondary = Color.White,
    secondaryContainer = NordicColors.CobaltSoft,
    onSecondaryContainer = NordicColors.CobaltSecondary,
    tertiary = NordicColors.OfflineText,
    onTertiary = Color.White,
    tertiaryContainer = NordicColors.OfflineBg,
    onTertiaryContainer = NordicColors.OfflineText,
    background = NordicColors.Background,
    onBackground = NordicColors.TextPrimary,
    surface = NordicColors.Card,
    onSurface = NordicColors.TextPrimary,
    surfaceVariant = NordicColors.CardAlt,
    onSurfaceVariant = NordicColors.TextMuted,
    outline = NordicColors.Border,
    outlineVariant = NordicColors.Divider,
    error = NordicColors.ErrorText,
    onError = Color.White,
    errorContainer = NordicColors.ErrorBg,
    onErrorContainer = NordicColors.ErrorText,
)

@Composable
fun ClipListTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = NordicColorScheme,
        typography = Typography,
        content = content,
    )
}
