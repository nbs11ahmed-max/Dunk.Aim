package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val DunkGuideColorScheme = darkColorScheme(
    primary = NeonOrange,
    onPrimary = Color(0xFF1A0900),
    primaryContainer = NeonOrangeDim,
    onPrimaryContainer = TextPrimary,
    secondary = CyberCyan,
    onSecondary = Color(0xFF002026),
    secondaryContainer = Color(0xFF073642),
    onSecondaryContainer = CyberCyan,
    tertiary = MatrixGreen,
    onTertiary = Color(0xFF002210),
    background = MidnightCourt,
    onBackground = TextPrimary,
    surface = CourtSurface,
    onSurface = TextPrimary,
    surfaceVariant = CourtCard,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLow = CourtSurface,
    surfaceContainer = CourtCard,
    surfaceContainerHigh = CourtCardElevated,
    outline = CourtOutline,
    outlineVariant = Color(0xFF232C3D),
    error = AlertRose,
    onError = Color.White
)

private val DunkGuideShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun DunkGuideTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = DunkGuideColorScheme,
        typography = DunkGuideTypography,
        shapes = DunkGuideShapes,
        content = content
    )
}
