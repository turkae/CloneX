package com.clonex.app.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object C {
    val Bg = Color(0xFF080B10)
    val Card = Color(0xFF111722)
    val CardHi = Color(0xFF182131)
    val Emerald = Color(0xFF00E5A0)
    val Cyan = Color(0xFF00D4FF)
    val Text = Color(0xFFF2F6FA)
    val Muted = Color(0xFF8A97A8)
    val Danger = Color(0xFFFF5C6C)
    val Outline = Color(0xFF223047)
}

private val Scheme = darkColorScheme(
    primary = C.Emerald, onPrimary = Color(0xFF04110C),
    secondary = C.Cyan, onSecondary = Color(0xFF00141A),
    background = C.Bg, onBackground = C.Text,
    surface = C.Card, onSurface = C.Text,
    surfaceVariant = C.CardHi, onSurfaceVariant = C.Muted,
    error = C.Danger, outline = C.Outline,
    surfaceContainer = C.Card, surfaceContainerHigh = C.CardHi, surfaceContainerHighest = C.CardHi,
)

@Composable
fun CloneXTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = Scheme, content = content)
