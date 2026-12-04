package com.eshoes.companion.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val EShoeSDarkColorScheme = darkColorScheme(
    primary = NeonGreen,
    onPrimary = ObsidianBg,
    primaryContainer = Color(0xFF003D20),
    onPrimaryContainer = NeonGreen,
    secondary = ElectricCyan,
    onSecondary = ObsidianBg,
    secondaryContainer = Color(0xFF00354F),
    onSecondaryContainer = ElectricCyan,
    tertiary = AmberPulse,
    onTertiary = ObsidianBg,
    tertiaryContainer = Color(0xFF422E00),
    onTertiaryContainer = AmberPulse,
    error = CrimsonRed,
    onError = TextPrimary,
    errorContainer = Color(0xFF520816),
    onErrorContainer = Color(0xFFFFD9DF),
    background = ObsidianBg,
    onBackground = TextPrimary,
    surface = SurfaceDark,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceCard,
    onSurfaceVariant = TextSecondary,
    outline = SurfaceCardBorder,
    outlineVariant = Color(0xFF1F2B3A)
)

@Composable
fun EShoeSTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = EShoeSDarkColorScheme,
        typography = EShoeSTypography,
        content = content
    )
}
