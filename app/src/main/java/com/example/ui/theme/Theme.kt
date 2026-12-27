package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val DarkStudioColorScheme =
  darkColorScheme(
    primary = CyanPulse,
    onPrimary = CyanInk,
    primaryContainer = CyanMuted,
    onPrimaryContainer = CyanBright,
    secondary = SkyVideo,
    onSecondary = Obsidian,
    secondaryContainer = SkyVideoSoft,
    onSecondaryContainer = TextPrimary,
    tertiary = AmberGlow,
    onTertiary = AmberSoft,
    tertiaryContainer = AmberSoft,
    onTertiaryContainer = AmberGlow,
    background = Obsidian,
    onBackground = TextPrimary,
    surface = SlateDeep,
    onSurface = TextPrimary,
    surfaceVariant = SlateElevated,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = Obsidian,
    surfaceContainerLow = SlateDeep,
    surfaceContainer = SlateElevated,
    surfaceContainerHigh = SlateCard,
    surfaceContainerHighest = SlateBorder,
    outline = OutlineSubtle,
    outlineVariant = SlateBorder,
    error = CoralError,
    onError = Obsidian,
  )

val AppShapes =
  Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
  )

@Composable
fun ClearFrameTheme(content: @Composable () -> Unit) {
  MaterialTheme(
    colorScheme = DarkStudioColorScheme,
    typography = Typography,
    shapes = AppShapes,
    content = content,
  )
}
