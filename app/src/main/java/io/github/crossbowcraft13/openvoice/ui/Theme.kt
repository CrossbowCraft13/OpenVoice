package io.github.crossbowcraft13.openvoice.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Orange = Color(0xFFFF6D00)
private val Ink = Color(0xFF121212)

private val colors = darkColorScheme(
    primary = Orange,
    onPrimary = Ink,
    primaryContainer = Color(0xFF4A2300),
    onPrimaryContainer = Color(0xFFFFDBC8),
    secondaryContainer = Color(0xFF3A2A20),
    onSecondaryContainer = Color(0xFFFFDBC8),
    background = Ink,
    onBackground = Color(0xFFEDE6E2),
    surface = Ink,
    onSurface = Color(0xFFEDE6E2),
    surfaceVariant = Color(0xFF2A2624),
    onSurfaceVariant = Color(0xFFCFC4BD),
    surfaceContainerLow = Color(0xFF1A1817),
    surfaceContainer = Color(0xFF1F1C1B),
    surfaceContainerHigh = Color(0xFF2A2624),
    surfaceContainerHighest = Color(0xFF35302D),
    outline = Color(0xFF8C817A),
    outlineVariant = Color(0xFF453E3A),
)

@Composable
fun OpenVoiceTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = colors, content = content)
