package com.ppsuite.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val dark = darkColorScheme(
    primary = Color(0xFF5FE0A8), onPrimary = Color(0xFF00301F), primaryContainer = Color(0xFF1D4434), onPrimaryContainer = Color(0xFFC4F5DD),
    secondary = Color(0xFFA9CDBB), onSecondary = Color(0xFF14352A), secondaryContainer = Color(0xFF263B32), onSecondaryContainer = Color(0xFFD3E9DD),
    background = Color(0xFF0E1512), onBackground = Color(0xFFE6EDE9), surface = Color(0xFF0E1512), onSurface = Color(0xFFE6EDE9),
    surfaceVariant = Color(0xFF1F2A25), onSurfaceVariant = Color(0xFFB4C3BB), outline = Color(0xFF6F8078), outlineVariant = Color(0xFF33413A),
    surfaceContainerLow = Color(0xFF141D19), surfaceContainer = Color(0xFF18221E), surfaceContainerHigh = Color(0xFF1F2A25), surfaceContainerHighest = Color(0xFF27332D),
    error = Color(0xFFFFB0A6), onError = Color(0xFF5F1410), errorContainer = Color(0xFF5B211C), onErrorContainer = Color(0xFFFFDAD5),
)
private val light = lightColorScheme(
    primary = Color(0xFF0B6B49), onPrimary = Color.White, primaryContainer = Color(0xFFC3F0DA), onPrimaryContainer = Color(0xFF002114),
    secondary = Color(0xFF466355), onSecondary = Color.White, secondaryContainer = Color(0xFFD5E8DD), onSecondaryContainer = Color(0xFF0A1F16),
    background = Color(0xFFF7FAF8), onBackground = Color(0xFF17201B), surface = Color(0xFFF7FAF8), onSurface = Color(0xFF17201B),
    surfaceVariant = Color(0xFFDFE8E3), onSurfaceVariant = Color(0xFF46544D), outline = Color(0xFF6F7F77), outlineVariant = Color(0xFFC6D2CB),
    surfaceContainerLow = Color(0xFFF0F5F2), surfaceContainer = Color(0xFFEAF0ED), surfaceContainerHigh = Color(0xFFE3EBE7), surfaceContainerHighest = Color(0xFFDCE5E0),
)

@Composable fun Theme(content: @Composable () -> Unit) = MaterialTheme(if (isSystemInDarkTheme()) dark else light, content = content)

@Composable fun addedColor() = if (isSystemInDarkTheme()) Color(0xFF17402C) else Color(0xFFCDF2DC)
@Composable fun removedColor() = if (isSystemInDarkTheme()) Color(0xFF4B2320) else Color(0xFFFFDCD7)
