package com.cliplist.app.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

@Immutable
data class NordicPalette(
    val isDark: Boolean,
    val background: Color,
    val card: Color,
    val cardAlt: Color,
    val border: Color,
    val divider: Color,
    val textPrimary: Color,
    val textMuted: Color,
    val coralPrimary: Color,
    val coralSoft: Color,
    val cobaltSecondary: Color,
    val cobaltSoft: Color,
    val badgeBg: Color,
    val offlineBg: Color,
    val offlineText: Color,
    val errorText: Color,
    val errorBg: Color,
    val dockBg: Color,
    val dockBorder: Color,
    val dockSecondaryBg: Color,
    val dockSecondaryFg: Color,
    val userBubble: Color,
)

val LightNordicPalette = NordicPalette(
    isDark = false,
    background = Color(0xFFF2F5FA),
    card = Color(0xFFFFFFFF),
    cardAlt = Color(0xFFE9EFF7),
    border = Color(0xFFDCE4EF),
    divider = Color(0xFFE8EEF6),
    textPrimary = Color(0xFF0F172A),
    textMuted = Color(0xFF64748B),
    coralPrimary = Color(0xFFE14D43),
    coralSoft = Color(0xFFFEECEB),
    cobaltSecondary = Color(0xFF2563EB),
    cobaltSoft = Color(0xFFDBEAFE),
    badgeBg = Color(0xFFEFF3F9),
    offlineBg = Color(0xFFDCFCE7),
    offlineText = Color(0xFF15803D),
    errorText = Color(0xFFDC2626),
    errorBg = Color(0xFFFEE2E2),
    dockBg = Color(0xFFFDFEFF),
    dockBorder = Color(0xFFCBD5E1),
    dockSecondaryBg = Color(0xFFEFF3F9),
    dockSecondaryFg = Color(0xFF0F172A),
    userBubble = Color(0xFF0F172A),
)

val DarkNordicPalette = NordicPalette(
    isDark = true,
    background = Color(0xFF0B1120),
    card = Color(0xFF131C31),
    cardAlt = Color(0xFF1A2540),
    border = Color(0xFF263352),
    divider = Color(0xFF1E293B),
    textPrimary = Color(0xFFF1F5F9),
    textMuted = Color(0xFF94A3B8),
    coralPrimary = Color(0xFFEF5A50),
    coralSoft = Color(0xFF3B1A1E),
    cobaltSecondary = Color(0xFF60A5FA),
    cobaltSoft = Color(0xFF172554),
    badgeBg = Color(0xFF1E293B),
    offlineBg = Color(0xFF113524),
    offlineText = Color(0xFF4ADE80),
    errorText = Color(0xFFF87171),
    errorBg = Color(0xFF3B1518),
    dockBg = Color(0xFF151E32),
    dockBorder = Color(0xFF334155),
    dockSecondaryBg = Color(0xFF23304D),
    dockSecondaryFg = Color(0xFFF8FAFC),
    userBubble = Color(0xFF23304D),
)

val LocalNordicPalette = staticCompositionLocalOf { LightNordicPalette }

// Dynamic theme-aware accessor preserving Nordic Slate & Coral palette across Light & Dark modes
object NordicColors {
    val isDark: Boolean @Composable @ReadOnlyComposable get() = LocalNordicPalette.current.isDark
    val Background: Color @Composable @ReadOnlyComposable get() = LocalNordicPalette.current.background
    val Card: Color @Composable @ReadOnlyComposable get() = LocalNordicPalette.current.card
    val CardAlt: Color @Composable @ReadOnlyComposable get() = LocalNordicPalette.current.cardAlt
    val Border: Color @Composable @ReadOnlyComposable get() = LocalNordicPalette.current.border
    val Divider: Color @Composable @ReadOnlyComposable get() = LocalNordicPalette.current.divider
    val TextPrimary: Color @Composable @ReadOnlyComposable get() = LocalNordicPalette.current.textPrimary
    val TextMuted: Color @Composable @ReadOnlyComposable get() = LocalNordicPalette.current.textMuted
    val CoralPrimary: Color @Composable @ReadOnlyComposable get() = LocalNordicPalette.current.coralPrimary
    val CoralSoft: Color @Composable @ReadOnlyComposable get() = LocalNordicPalette.current.coralSoft
    val CobaltSecondary: Color @Composable @ReadOnlyComposable get() = LocalNordicPalette.current.cobaltSecondary
    val CobaltSoft: Color @Composable @ReadOnlyComposable get() = LocalNordicPalette.current.cobaltSoft
    val BadgeBg: Color @Composable @ReadOnlyComposable get() = LocalNordicPalette.current.badgeBg
    val OfflineBg: Color @Composable @ReadOnlyComposable get() = LocalNordicPalette.current.offlineBg
    val OfflineText: Color @Composable @ReadOnlyComposable get() = LocalNordicPalette.current.offlineText
    val ErrorText: Color @Composable @ReadOnlyComposable get() = LocalNordicPalette.current.errorText
    val ErrorBg: Color @Composable @ReadOnlyComposable get() = LocalNordicPalette.current.errorBg
    val DockBg: Color @Composable @ReadOnlyComposable get() = LocalNordicPalette.current.dockBg
    val DockBorder: Color @Composable @ReadOnlyComposable get() = LocalNordicPalette.current.dockBorder
    val DockSecondaryBg: Color @Composable @ReadOnlyComposable get() = LocalNordicPalette.current.dockSecondaryBg
    val DockSecondaryFg: Color @Composable @ReadOnlyComposable get() = LocalNordicPalette.current.dockSecondaryFg
    val UserBubble: Color @Composable @ReadOnlyComposable get() = LocalNordicPalette.current.userBubble
}
