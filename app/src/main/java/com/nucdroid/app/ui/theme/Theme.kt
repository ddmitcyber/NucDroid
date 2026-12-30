package com.nucdroid.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val NucDroidColors = darkColorScheme(
    primary = NeonGreen,
    onPrimary = Color(0xFF001A00),
    primaryContainer = Color(0xFF103D17),
    onPrimaryContainer = NeonGreenBright,
    secondary = NeonTeal,
    onSecondary = Color(0xFF002014),
    secondaryContainer = Color(0xFF0B3528),
    onSecondaryContainer = Color(0xFF9EFFD9),
    tertiary = Color(0xFFB6FF7A),
    onTertiary = Color(0xFF0B2600),
    tertiaryContainer = Color(0xFF1B3D0B),
    onTertiaryContainer = Color(0xFFD6FFB8),
    background = BackgroundBlack,
    onBackground = TextPrimary,
    surface = SurfaceDark,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceVariantDark,
    onSurfaceVariant = TextSecondary,
    surfaceContainer = SurfaceDark,
    surfaceContainerHigh = SurfaceElevated,
    surfaceContainerHighest = SurfaceElevated,
    outline = BorderGreen,
    outlineVariant = BorderGreen,
    error = CriticalRed,
    onError = Color(0xFF2A0000),
    errorContainer = Color(0xFF4A1010),
    onErrorContainer = Color(0xFFFFDAD6),
    scrim = Color(0xCC000000)
)

@Composable
fun NucDroidTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = NucDroidColors,
        typography = NucDroidTypography,
        content = content
    )
}
