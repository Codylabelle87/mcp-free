package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val McpDarkColorScheme = darkColorScheme(
    primary = ElectricCyan,
    onPrimary = OnElectricCyan,
    primaryContainer = ElectricCyanContainer,
    onPrimaryContainer = OnElectricCyanContainer,
    secondary = ProtocolIndigo,
    onSecondary = OnProtocolIndigo,
    secondaryContainer = ProtocolIndigoContainer,
    onSecondaryContainer = OnProtocolIndigoContainer,
    tertiary = SignalEmerald,
    onTertiary = OnSignalEmerald,
    tertiaryContainer = SignalEmeraldContainer,
    onTertiaryContainer = OnSignalEmeraldContainer,
    error = CoralError,
    onError = OnCoralError,
    errorContainer = CoralErrorContainer,
    onErrorContainer = OnCoralErrorContainer,
    background = ObsidianBg,
    onBackground = InkLight,
    surface = SlateSurface,
    onSurface = InkLight,
    surfaceVariant = SlateSurfaceElevated,
    onSurfaceVariant = InkMuted,
    surfaceContainerLowest = ObsidianBg,
    surfaceContainerLow = SlateSurface,
    surfaceContainer = SlateSurfaceElevated,
    surfaceContainerHigh = SlateSurfaceHigh,
    surfaceContainerHighest = SlateSurfaceHigh,
    outline = SlateOutline,
    outlineVariant = SlateOutlineSubtle,
)

private val McpLightColorScheme = lightColorScheme(
    primary = LightCyan,
    onPrimary = Color.White,
    primaryContainer = LightCyanContainer,
    onPrimaryContainer = InkDark,
    secondary = LightIndigo,
    onSecondary = Color.White,
    secondaryContainer = LightIndigoContainer,
    onSecondaryContainer = InkDark,
    tertiary = LightEmerald,
    onTertiary = Color.White,
    tertiaryContainer = LightEmeraldContainer,
    onTertiaryContainer = InkDark,
    error = LightError,
    onError = Color.White,
    errorContainer = LightErrorContainer,
    onErrorContainer = InkDark,
    background = LightBg,
    onBackground = InkDark,
    surface = LightSurface,
    onSurface = InkDark,
    surfaceVariant = LightSurfaceElevated,
    onSurfaceVariant = InkDarkMuted,
    surfaceContainerLowest = LightSurface,
    surfaceContainerLow = LightBg,
    surfaceContainer = LightSurfaceElevated,
    surfaceContainerHigh = LightSurfaceElevated,
    surfaceContainerHighest = LightOutline,
    outline = LightOutline,
    outlineVariant = LightSurfaceElevated,
)

val McpShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun McpBridgeTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) McpDarkColorScheme else McpLightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = McpTypography,
        shapes = McpShapes,
        content = content,
    )
}
