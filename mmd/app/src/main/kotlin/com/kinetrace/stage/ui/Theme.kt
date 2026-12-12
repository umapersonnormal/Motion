package com.kinetrace.stage.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** KineStage identity: night-stage surfaces, magenta spotlight (primary) and cyan (secondary). */
object Ks {
    val Bg = Color(0xFF0F0D16)
    val Surface = Color(0xFF181522)
    val SurfaceHi = Color(0xFF221E30)
    val Line = Color(0xFF332D45)
    val Pink = Color(0xFFFF7EB6)
    val Cyan = Color(0xFF7EE0FF)
    val Gold = Color(0xFFFFD36E)
    val Red = Color(0xFFFF6B6B)
    val Text = Color(0xFFF0ECF7)
    val TextDim = Color(0xFFA49DB5)
}

private val scheme = darkColorScheme(
    primary = Ks.Pink, onPrimary = Color(0xFF3A0020),
    secondary = Ks.Cyan, onSecondary = Color(0xFF00313D),
    tertiary = Ks.Gold,
    background = Ks.Bg, onBackground = Ks.Text,
    surface = Ks.Surface, onSurface = Ks.Text,
    surfaceVariant = Ks.SurfaceHi, onSurfaceVariant = Ks.TextDim,
    surfaceContainer = Ks.Surface, surfaceContainerHigh = Ks.SurfaceHi, surfaceContainerHighest = Color(0xFF2B263B),
    surfaceContainerLow = Ks.Surface,
    outline = Ks.Line, error = Ks.Red
)

private val typography = Typography(
    titleLarge = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 22.sp),
    titleMedium = TextStyle(fontWeight = FontWeight.SemiBold, fontSize = 17.sp),
    labelSmall = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp)
)

@Composable
fun KineStageTheme(content: @Composable () -> Unit) = MaterialTheme(colorScheme = scheme, typography = typography, content = content)
