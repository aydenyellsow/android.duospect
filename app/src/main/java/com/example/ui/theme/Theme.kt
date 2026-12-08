package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

private val MonochromeDarkScheme = darkColorScheme(
    primary = DuospectColors.PrimaryFill,
    onPrimary = DuospectColors.OnPrimaryFill,
    primaryContainer = DuospectColors.SurfaceHover,
    onPrimaryContainer = DuospectColors.TextPrimary,
    secondary = DuospectColors.TextSecondary,
    onSecondary = DuospectColors.Background,
    secondaryContainer = DuospectColors.SurfaceElevated,
    onSecondaryContainer = DuospectColors.TextPrimary,
    tertiary = DuospectColors.TextMuted,
    onTertiary = DuospectColors.Background,
    background = DuospectColors.Background,
    onBackground = DuospectColors.TextPrimary,
    surface = DuospectColors.Surface,
    onSurface = DuospectColors.TextPrimary,
    surfaceVariant = DuospectColors.SurfaceElevated,
    onSurfaceVariant = DuospectColors.TextSecondary,
    surfaceContainerLowest = DuospectColors.Background,
    surfaceContainerLow = DuospectColors.Surface,
    surfaceContainer = DuospectColors.SurfaceElevated,
    surfaceContainerHigh = DuospectColors.SurfaceHover,
    outline = DuospectColors.BorderMuted,
    outlineVariant = DuospectColors.Hairline,
    error = DuospectColors.ErrorText,
    onError = DuospectColors.Background,
    errorContainer = DuospectColors.ErrorSurface,
    onErrorContainer = DuospectColors.ErrorText
)

private val DuospectShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun DuospectTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MonochromeDarkScheme,
        typography = DuospectTypography,
        shapes = DuospectShapes,
        content = content
    )
}
