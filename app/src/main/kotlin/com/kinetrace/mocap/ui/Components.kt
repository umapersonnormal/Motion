package com.kinetrace.mocap.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import com.kinetrace.core.capture.CaptureFrame
import com.kinetrace.core.capture.HandLm
import com.kinetrace.core.capture.PoseLm

@Composable
fun SectionCard(title: String? = null, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = Kt.Surface)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (title != null) Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
fun StatRow(label: String, value: String, valueColor: Color = Kt.Text) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Kt.TextDim, style = MaterialTheme.typography.bodyMedium)
        Text(value, color = valueColor, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun Pill(text: String, color: Color) {
    Box(Modifier.background(color.copy(alpha = 0.18f), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 3.dp)) {
        Text(text, color = color, style = MaterialTheme.typography.labelMedium)
    }
}

/** Draws 2D landmarks of a capture frame over an image area (contentRect in px within the canvas). */
fun DrawScope.drawLandmarks(frame: CaptureFrame, left: Float, top: Float, w: Float, h: Float) {
    val pose = frame.pose ?: return
    fun pt(i: Int) = Offset(left + pose.x(i) * w, top + pose.y(i) * h)
    for ((a, b) in PoseLm.CONNECTIONS) {
        val vis = minOf(pose.visibility(a), pose.visibility(b))
        val c = when {
            vis < 0.5f -> Kt.Red.copy(alpha = 0.6f)
            a % 2 == 1 && b % 2 == 1 -> Kt.Teal
            a % 2 == 0 && b % 2 == 0 && a > 10 -> Kt.Amber
            else -> Color.White
        }
        drawLine(c, pt(a), pt(b), strokeWidth = 3f)
    }
    for (i in 0 until PoseLm.COUNT) drawCircle(if (pose.visibility(i) < 0.5f) Kt.Red else Color.White, 3.5f, pt(i))
    for (hand in listOf(frame.leftHand, frame.rightHand)) {
        if (hand == null) continue
        fun hp(i: Int) = Offset(left + hand.image[i * 3] * w, top + hand.image[i * 3 + 1] * h)
        for ((a, b) in HandLm.CONNECTIONS) drawLine(Kt.Green, hp(a), hp(b), strokeWidth = 2f)
        for (i in 0 until HandLm.COUNT) drawCircle(Color.White, 2f, hp(i))
    }
}

@Composable
fun FrameWithLandmarks(bitmap: android.graphics.Bitmap?, frame: CaptureFrame?, modifier: Modifier = Modifier) {
    Canvas(modifier.background(Color.Black)) {
        if (bitmap == null) return@Canvas
        val s = minOf(size.width / bitmap.width, size.height / bitmap.height)
        val w = bitmap.width * s; val h = bitmap.height * s
        val l = (size.width - w) / 2; val t = (size.height - h) / 2
        drawImage(bitmap.asImageBitmap(), dstOffset = androidx.compose.ui.unit.IntOffset(l.toInt(), t.toInt()),
            dstSize = androidx.compose.ui.unit.IntSize(w.toInt(), h.toInt()))
        if (frame != null) drawLandmarks(frame, l, t, w, h)
    }
}

fun formatTime(sec: Double): String {
    val s = sec.coerceAtLeast(0.0)
    val m = (s / 60).toInt()
    return "%d:%05.2f".format(m, s - m * 60)
}

fun formatBytes(b: Long): String = when {
    b < 0 -> "?"
    b < 1024 * 1024 -> "%.0f KB".format(b / 1024.0)
    b < 1024L * 1024 * 1024 -> "%.1f MB".format(b / (1024.0 * 1024))
    else -> "%.2f GB".format(b / (1024.0 * 1024 * 1024))
}

@Composable
fun EmptyState(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text(text, color = Kt.TextDim) }
}
