package com.mikrotik.manager.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val LightScheme = lightColorScheme(
    primary = Color(0xFF0A6C9B),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCDE5FF),
    onPrimaryContainer = Color(0xFF001E31),
    secondary = Color(0xFF4F6070),
    secondaryContainer = Color(0xFFD2E4F7),
    onSecondaryContainer = Color(0xFF0B1D2B),
    tertiary = Color(0xFF00794F),
    tertiaryContainer = Color(0xFFB4F1D3),
    onTertiaryContainer = Color(0xFF002114),
    background = Color(0xFFF7F9FC),
    surface = Color(0xFFF7F9FC),
    surfaceVariant = Color(0xFFDEE3EB),
    errorContainer = Color(0xFFFFDAD6)
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF8FCDFF),
    onPrimary = Color(0xFF00344F),
    primaryContainer = Color(0xFF004B71),
    onPrimaryContainer = Color(0xFFCDE5FF),
    secondary = Color(0xFFB7C8DB),
    secondaryContainer = Color(0xFF384859),
    onSecondaryContainer = Color(0xFFD2E4F7),
    tertiary = Color(0xFF98D5B7),
    tertiaryContainer = Color(0xFF00522F),
    onTertiaryContainer = Color(0xFFB4F1D3),
    background = Color(0xFF0F1418),
    surface = Color(0xFF0F1418),
    surfaceVariant = Color(0xFF41484F),
    errorContainer = Color(0xFF93000A)
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun MikroTikTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkScheme else LightScheme,
        shapes = AppShapes,
        content = content
    )
}
