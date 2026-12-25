package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val PulseDeckDarkColorScheme = darkColorScheme(
    primary = NeonCyan,
    onPrimary = OnNeonCyan,
    primaryContainer = NeonCyanContainer,
    onPrimaryContainer = NeonCyan,
    secondary = ElectricLime,
    onSecondary = OnElectricLime,
    secondaryContainer = ElectricLimeContainer,
    onSecondaryContainer = ElectricLime,
    tertiary = NeonPurple,
    onTertiary = OnNeonPurple,
    tertiaryContainer = NeonPurpleContainer,
    onTertiaryContainer = NeonPurple,
    background = ObsidianBg,
    onBackground = IceWhite,
    surface = GraphiteSurface,
    onSurface = IceWhite,
    surfaceVariant = GraphiteSurfaceVariant,
    onSurfaceVariant = SteelMuted,
    surfaceContainerLowest = ObsidianBg,
    surfaceContainerLow = ObsidianBgElevated,
    surfaceContainer = GraphiteSurface,
    surfaceContainerHigh = GraphiteSurfaceVariant,
    surfaceContainerHighest = GraphiteSurfaceBright,
    outline = GraphiteOutline,
    outlineVariant = GraphiteOutlineGlow,
    error = CoralError,
    onError = ObsidianBg,
    errorContainer = CoralErrorContainer,
    onErrorContainer = CoralError
)

private val PulseDeckShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun PulseDeckTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = PulseDeckDarkColorScheme,
        typography = PulseDeckTypography,
        shapes = PulseDeckShapes,
        content = content
    )
}
