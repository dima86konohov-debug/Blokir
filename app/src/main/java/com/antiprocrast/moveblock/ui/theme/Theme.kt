package com.antiprocrast.moveblock.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val MbBackground = Color(0xFF0F172A)
val MbSurface = Color(0xFF1E293B)
val MbSurfaceVariant = Color(0xFF283548)
val MbPrimary = Color(0xFF10B981)
val MbPrimaryDark = Color(0xFF065F46)
val MbAccentBlue = Color(0xFF38BDF8)
val MbWarning = Color(0xFFF59E0B)
val MbError = Color(0xFFEF4444)
val MbTextPrimary = Color(0xFFF8FAFC)
val MbTextSecondary = Color(0xFF94A3B8)

private val MoveBlockDarkScheme = darkColorScheme(
    primary = MbPrimary,
    onPrimary = Color(0xFF052E1C),
    primaryContainer = MbPrimaryDark,
    onPrimaryContainer = Color(0xFFD1FAE5),
    secondary = MbAccentBlue,
    onSecondary = Color(0xFF082F49),
    secondaryContainer = MbSurfaceVariant,
    onSecondaryContainer = MbPrimary,
    tertiary = MbWarning,
    onTertiary = Color(0xFF451A03),
    background = MbBackground,
    onBackground = MbTextPrimary,
    surface = MbSurface,
    onSurface = MbTextPrimary,
    surfaceVariant = MbSurfaceVariant,
    onSurfaceVariant = MbTextSecondary,
    surfaceContainerLowest = MbBackground,
    surfaceContainerLow = Color(0xFF162033),
    surfaceContainer = MbSurface,
    surfaceContainerHigh = MbSurfaceVariant,
    surfaceContainerHighest = Color(0xFF334155),
    outline = Color(0xFF475569),
    outlineVariant = Color(0xFF334155),
    error = MbError,
    onError = Color.White
)

@Composable
fun MoveBlockTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MoveBlockDarkScheme,
        content = content
    )
}
