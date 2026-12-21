package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val SkyPilotDarkScheme = darkColorScheme(
    primary = SkyCyan,
    onPrimary = Color(0xFF041A29),
    primaryContainer = SkyCyanContainer,
    onPrimaryContainer = SkyCyanBright,
    secondary = EmeraldReady,
    onSecondary = Color(0xFF032319),
    secondaryContainer = EmeraldContainer,
    onSecondaryContainer = EmeraldReady,
    tertiary = VioletAccent,
    onTertiary = Color(0xFF170F35),
    tertiaryContainer = VioletContainer,
    onTertiaryContainer = VioletAccent,
    background = ObsidianBg,
    onBackground = TextPrimaryDark,
    surface = SlateSurface,
    onSurface = TextPrimaryDark,
    surfaceVariant = SlateSurfaceVariant,
    onSurfaceVariant = TextSecondaryDark,
    surfaceContainerLowest = ObsidianBg,
    surfaceContainerLow = Color(0xFF0B111E),
    surfaceContainer = SlateSurface,
    surfaceContainerHigh = SlateSurfaceVariant,
    surfaceContainerHighest = SlateSurfaceHigh,
    outline = SlateOutline,
    outlineVariant = SlateOutlineSubtle,
    error = CoralStop,
    onError = Color(0xFF2B0812),
    errorContainer = CoralContainer,
    onErrorContainer = CoralStop,
)

private val SkyPilotLightScheme = lightColorScheme(
    primary = SkyBlueLight,
    onPrimary = Color.White,
    primaryContainer = SkyBlueLightContainer,
    onPrimaryContainer = Color(0xFF063759),
    secondary = Color(0xFF059669),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD1FAE5),
    onSecondaryContainer = Color(0xFF064E3B),
    tertiary = Color(0xFF7C3AED),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFEDE9FE),
    onTertiaryContainer = Color(0xFF4C1D95),
    background = MistBg,
    onBackground = TextPrimaryLight,
    surface = MistSurface,
    onSurface = TextPrimaryLight,
    surfaceVariant = MistSurfaceVariant,
    onSurfaceVariant = TextSecondaryLight,
    surfaceContainerLowest = MistSurface,
    surfaceContainerLow = Color(0xFFF8FAFC),
    surfaceContainer = MistSurface,
    surfaceContainerHigh = MistSurfaceVariant,
    surfaceContainerHighest = Color(0xFFDCE4F0),
    outline = MistOutline,
    outlineVariant = Color(0xFFE2E8F0),
    error = Color(0xFFE11D48),
    onError = Color.White,
    errorContainer = Color(0xFFFFE4E6),
    onErrorContainer = Color(0xFF881337),
)

val SkyPilotShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

enum class ThemeMode(val label: String) {
    DARK("Sombre"),
    LIGHT("Clair"),
    SYSTEM("Système"),
}

@Composable
fun SkyPilotTheme(
    themeMode: ThemeMode = ThemeMode.DARK,
    content: @Composable () -> Unit,
) {
    val isDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    MaterialTheme(
        colorScheme = if (isDark) SkyPilotDarkScheme else SkyPilotLightScheme,
        typography = SkyPilotTypography,
        shapes = SkyPilotShapes,
        content = content,
    )
}
