package com.moyang.e4.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColorScheme = darkColorScheme(
    primary = NightAccent,
    onPrimary = Night,
    secondary = Fern,
    onSecondary = Night,
    tertiary = BurntOrange,
    background = Night,
    onBackground = Paper,
    surface = NightSurface,
    onSurface = Paper,
    surfaceVariant = DeepTeal,
    onSurfaceVariant = Clay,
    primaryContainer = Moss,
    onPrimaryContainer = Paper,
    secondaryContainer = DeepTeal,
    onSecondaryContainer = Paper,
    tertiaryContainer = Color(0xFF5C3524),
    onTertiaryContainer = Clay,
    errorContainer = Color(0xFF8A3D32),
    onErrorContainer = Paper,
)

private val LightColorScheme = lightColorScheme(
    primary = DeepTeal,
    onPrimary = Mist,
    secondary = Moss,
    onSecondary = Mist,
    tertiary = BurntOrange,
    onTertiary = Mist,
    background = Paper,
    onBackground = Ink,
    surface = Mist,
    onSurface = Ink,
    surfaceVariant = Sand,
    onSurfaceVariant = Smoke,
    primaryContainer = Fern,
    onPrimaryContainer = DeepTeal,
    secondaryContainer = Color(0xFFE2ECE4),
    onSecondaryContainer = Ink,
    tertiaryContainer = Clay,
    onTertiaryContainer = Color(0xFF6A341A),
    errorContainer = Color(0xFFF5D3CF),
    onErrorContainer = Color(0xFF74291E),
)

@Composable
fun 英语记单词Theme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
