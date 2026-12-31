package com.shengji.asr.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val RecordRed = Color(0xFFD9483B)

private val Light = lightColorScheme(
    primary = Color(0xFF0E7C66), onPrimary = Color.White,
    primaryContainer = Color(0xFFD3EEE6), onPrimaryContainer = Color(0xFF073F33),
    secondary = Color(0xFF55625E), secondaryContainer = Color(0xFFE2E8E4), onSecondaryContainer = Color(0xFF1C2724),
    background = Color(0xFFF7F6F2), onBackground = Color(0xFF1B1F1D),
    surface = Color(0xFFF7F6F2), onSurface = Color(0xFF1B1F1D),
    surfaceVariant = Color(0xFFEAE8E2), onSurfaceVariant = Color(0xFF5D635F),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White,
    surfaceContainer = Color(0xFFEFEDE7), surfaceContainerHigh = Color(0xFFEAE8E2), surfaceContainerHighest = Color(0xFFE4E2DB),
    outline = Color(0xFF8A8F8B), outlineVariant = Color(0xFFDDDBD4),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF6FD3B8), onPrimary = Color(0xFF00382C),
    primaryContainer = Color(0xFF0F4F41), onPrimaryContainer = Color(0xFFC6F0E3),
    secondary = Color(0xFFB4C2BD), secondaryContainer = Color(0xFF2C3633), onSecondaryContainer = Color(0xFFD9E4E0),
    background = Color(0xFF121413), onBackground = Color(0xFFE6E8E6),
    surface = Color(0xFF121413), onSurface = Color(0xFFE6E8E6),
    surfaceVariant = Color(0xFF2A2E2C), onSurfaceVariant = Color(0xFFA9B0AC),
    surfaceContainerLowest = Color(0xFF0E100F), surfaceContainerLow = Color(0xFF1B1E1D),
    surfaceContainer = Color(0xFF1F2321), surfaceContainerHigh = Color(0xFF272B29), surfaceContainerHighest = Color(0xFF303533),
    outline = Color(0xFF7D8480), outlineVariant = Color(0xFF343936),
)

@Composable
fun ShengJiTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
