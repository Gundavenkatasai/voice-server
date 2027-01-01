package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val EchoV2LightColorScheme = lightColorScheme(
    primary = ForestGreen,
    onPrimary = Color.White,
    primaryContainer = SageTint,
    onPrimaryContainer = ForestGreen,
    secondary = ForestGreenMid,
    onSecondary = Color.White,
    secondaryContainer = SageTint,
    onSecondaryContainer = ForestGreenDark,
    tertiary = WarmAmber,
    onTertiary = Color.White,
    tertiaryContainer = AmberTint,
    onTertiaryContainer = EchoAmberDark,
    error = WarmCoral,
    onError = Color.White,
    errorContainer = CoralTint,
    onErrorContainer = CoralDark,
    background = CreamCanvas,
    onBackground = CharcoalInk,
    surface = PureCard,
    onSurface = CharcoalInk,
    surfaceVariant = CreamSurfaceVariant,
    onSurfaceVariant = MutedSlate,
    outline = WarmBorder,
    outlineVariant = WarmBorder,
)

private val EchoV2DarkColorScheme = darkColorScheme(
    primary = Color(0xFF74A88D),
    onPrimary = Color(0xFF0E2118),
    primaryContainer = Color(0xFF1F382B),
    onPrimaryContainer = Color(0xFFD6EAE0),
    secondary = Color(0xFF52B788),
    onSecondary = Color(0xFF082115),
    secondaryContainer = Color(0xFF1B3A2B),
    onSecondaryContainer = Color(0xFFB7E4C7),
    tertiary = WarmAmber,
    onTertiary = Color(0xFF3E2400),
    tertiaryContainer = EchoAmberContainerDark,
    onTertiaryContainer = Color(0xFFFDE68A),
    error = WarmCoral,
    onError = Color(0xFF3D140A),
    errorContainer = EchoCoralContainerDark,
    onErrorContainer = Color(0xFFFAC7BA),
    background = DarkForestBg,
    onBackground = DarkForestText,
    surface = DarkForestSurface,
    onSurface = DarkForestText,
    surfaceVariant = DarkForestVariant,
    onSurfaceVariant = DarkForestMuted,
    outline = DarkForestBorder,
    outlineVariant = DarkForestBorder,
)

val EchoShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(24.dp),
)

/**
 * Calm, warm, light-first Cream & Forest Green theme (UI.md v2).
 * Defaults to Light Mode regardless of system dark setting unless explicitly overridden.
 */
@Composable
fun EchoAssistTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) EchoV2DarkColorScheme else EchoV2LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = AppTypography,
        shapes = EchoShapes,
        content = content
    )
}
