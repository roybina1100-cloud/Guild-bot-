package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

private val TermHostColorScheme = darkColorScheme(
    primary = TermHostPalette.NeonCyan,
    onPrimary = TermHostPalette.BgDeep,
    primaryContainer = TermHostPalette.PillCyanFill,
    onPrimaryContainer = TermHostPalette.NeonCyan,
    secondary = TermHostPalette.NeonMagenta,
    onSecondary = TermHostPalette.TextPrimary,
    secondaryContainer = TermHostPalette.StopFill,
    onSecondaryContainer = TermHostPalette.NeonMagenta,
    tertiary = TermHostPalette.NeonGreen,
    onTertiary = TermHostPalette.BgDeep,
    tertiaryContainer = TermHostPalette.StartFill,
    onTertiaryContainer = TermHostPalette.NeonGreen,
    background = TermHostPalette.BgDeep,
    onBackground = TermHostPalette.TextPrimary,
    surface = TermHostPalette.BgCard,
    onSurface = TermHostPalette.TextPrimary,
    surfaceVariant = TermHostPalette.SurfaceElevated,
    onSurfaceVariant = TermHostPalette.TextSecondary,
    outline = TermHostPalette.BorderSubtle,
    error = TermHostPalette.NeonRed,
    onError = TermHostPalette.TextPrimary
)

private val TermHostShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun SRTermHostTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = TermHostColorScheme,
        typography = TermHostTypography,
        shapes = TermHostShapes,
        content = content
    )
}
