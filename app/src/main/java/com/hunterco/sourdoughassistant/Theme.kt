package com.hunterco.sourdoughassistant

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Bread palette: crust browns, oven oranges, golden yellows.
val Crust = Color(0xFF7B4A2A)
val CrustDark = Color(0xFF4E2E18)
val Oven = Color(0xFFD9822B)
val Honey = Color(0xFFF2B84B)
val Crumb = Color(0xFFFFF6E5)
val Dough = Color(0xFFFBE3B8)
val Toast = Color(0xFFC96A1B)

private val Light = lightColorScheme(
    primary = Crust,
    onPrimary = Color.White,
    primaryContainer = Dough,
    onPrimaryContainer = CrustDark,
    secondary = Oven,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFDDB3),
    onSecondaryContainer = Color(0xFF5A2E00),
    tertiary = Honey,
    onTertiary = CrustDark,
    background = Crumb,
    onBackground = CrustDark,
    surface = Crumb,
    onSurface = CrustDark,
    surfaceVariant = Dough,
    onSurfaceVariant = Crust,
    error = Color(0xFFB3411E),
)

private val Dark = darkColorScheme(
    primary = Honey,
    onPrimary = CrustDark,
    primaryContainer = Crust,
    onPrimaryContainer = Dough,
    secondary = Oven,
    onSecondary = CrustDark,
    secondaryContainer = Color(0xFF6B3A12),
    onSecondaryContainer = Color(0xFFFFDDB3),
    tertiary = Honey,
    onTertiary = CrustDark,
    background = Color(0xFF2A1A0E),
    onBackground = Dough,
    surface = Color(0xFF2A1A0E),
    onSurface = Dough,
    surfaceVariant = Color(0xFF4A2F1B),
    onSurfaceVariant = Color(0xFFE8C99A),
    error = Color(0xFFFF8A65),
)

@Composable
fun SourdoughTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) Dark else Light,
        content = content,
    )
}
