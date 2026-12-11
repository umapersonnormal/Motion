package com.kinetrace.mocap.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** KineTrace identity: graphite surfaces, teal (left side / primary) and amber (right side / accent). */
object Kt {
    val Bg = Color(0xFF0E1116)
    val Surface = Color(0xFF161B23)
    val SurfaceHi = Color(0xFF1E2530)
    val Line = Color(0xFF2A3340)
    val Teal = Color(0xFF2FD3C3)
    val Amber = Color(0xFFFFB547)
    val Red = Color(0xFFFF5A5A)
    val Green = Color(0xFF4CD787)
    val Text = Color(0xFFE8EEF5)
    val TextDim = Color(0xFF9AA7B6)
}

private val scheme = darkColorScheme(
    primary = Kt.Teal, onPrimary = Color(0xFF00201D),
    secondary = Kt.Amber, onSecondary = Color(0xFF2A1800),
    tertiary = Kt.Green,
    background = Kt.Bg, onBackground = Kt.Text,
    surface = Kt.Surface, onSurface = Kt.Text,
    surfaceVariant = Kt.SurfaceHi, onSurfaceVariant = Kt.TextDim,
    surfaceContainer = Kt.Surface, surfaceContainerHigh = Kt.SurfaceHi, surfaceContainerHighest = Color(0xFF252D3A),
    outline = Kt.Line, error = Kt.Red
)

private val typography = Typography(
    titleLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 22.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 17.sp),
    labelSmall = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp)
)

@Composable
fun KineTraceTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = typography, content = content)
}
