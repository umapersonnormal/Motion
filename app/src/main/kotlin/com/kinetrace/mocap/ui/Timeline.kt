package com.kinetrace.mocap.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kinetrace.core.editor.EditKey
import com.kinetrace.core.motion.LocomotionState
import com.kinetrace.core.motion.MotionClip

fun locomotionColor(s: LocomotionState): Color = when (s) {
    LocomotionState.IDLE -> Color(0xFF5B6878)
    LocomotionState.WALK -> Kt.Teal
    LocomotionState.RUN -> Kt.Amber
    LocomotionState.JUMP -> Color(0xFFB57CFF)
    LocomotionState.CROUCH -> Color(0xFF4CA3FF)
    LocomotionState.NO_BODY -> Kt.Red
    LocomotionState.UNKNOWN -> Color.Gray
}

/**
 * Professional-style timeline: ruler, locomotion track, per-frame confidence heat strip (red = joints
 * inferred), left/right foot contacts, key poses (ticks), manual edit keys (diamonds), the selected edit
 * range and the playhead. Tap or drag to scrub.
 */
@Composable
fun Timeline(
    clip: MotionClip, frame: Int, version: Int, range: Pair<Int, Int>, keyPoses: List<Int>, editKeys: List<EditKey>,
    selectedJoint: Int, onSeek: (Int) -> Unit, modifier: Modifier = Modifier
) {
    val measurer = rememberTextMeasurer()
    val n = clip.frameCount
    val conf = remember(clip, version, selectedJoint) {
        FloatArray(n) { f -> if (selectedJoint >= 0) clip.confidence(f, selectedJoint) else clip.frameConfidence(f) }
    }
    val contacts = remember(clip, version) { Array(2) { s -> BooleanArray(n) { clip.contact(it, s == 0) } } }
    fun xToFrame(x: Float, w: Float) = ((x / w) * (n - 1)).toInt().coerceIn(0, n - 1)
    Canvas(
        modifier.fillMaxWidth().height(96.dp).testTag("timeline")
            .pointerInput(n) { detectTapGestures { onSeek(xToFrame(it.x, size.width.toFloat())) } }
            .pointerInput(n) { detectHorizontalDragGestures { change, _ -> onSeek(xToFrame(change.position.x, size.width.toFloat())) } }
    ) {
        val w = size.width; val h = size.height
        val u = h / 96f // layout unit: positions below are in dp of a 96 dp tall timeline
        drawRect(Kt.Surface)
        fun fx(f: Int) = if (n <= 1) 0f else f.toFloat() / (n - 1) * w
        // ruler
        val seconds = clip.durationSeconds
        val stepSec = when { seconds <= 10 -> 1.0; seconds <= 60 -> 5.0; seconds <= 300 -> 30.0; else -> 60.0 }
        var t = 0.0
        while (t <= seconds) {
            val x = (t / seconds.coerceAtLeast(1e-6) * w).toFloat()
            drawLine(Kt.Line, Offset(x, 0f), Offset(x, 6f * u), 1f)
            drawText(measurer, formatTime(t).substringBefore('.'), Offset(x + 2, 0f), TextStyle(color = Kt.TextDim, fontSize = 9.sp))
            t += stepSec
        }
        // locomotion
        val yLoco = 14f * u; val hLoco = 10f * u
        clip.locomotion?.segments?.forEach { s ->
            drawRect(locomotionColor(s.state).copy(alpha = 0.75f), Offset(fx(s.start), yLoco), Size((fx(s.end) - fx(s.start)).coerceAtLeast(1f), hLoco))
        }
        // confidence heat strip
        val yConf = 28f * u; val hConf = 14f * u
        val cols = w.toInt().coerceAtLeast(1)
        for (cx in 0 until cols) {
            val f0 = (cx.toLong() * n / cols).toInt(); val f1 = (((cx + 1).toLong() * n / cols).toInt()).coerceAtLeast(f0 + 1).coerceAtMost(n)
            var mn = 1f
            for (f in f0 until f1) mn = minOf(mn, conf[f])
            val c = when { mn >= 0.7f -> Kt.Green; mn >= 0.5f -> Color(0xFFB9D84C); mn >= 0.3f -> Kt.Amber; else -> Kt.Red }
            drawRect(c.copy(alpha = 0.8f), Offset(cx.toFloat(), yConf), Size(1f, hConf))
        }
        // contacts
        for (s in 0 until 2) {
            val y = 46f * u + s * 9f * u
            val col = if (s == 0) Kt.Teal else Kt.Amber
            var f = 0
            while (f < n) {
                if (contacts[s][f]) {
                    val st = f
                    while (f + 1 < n && contacts[s][f + 1]) f++
                    drawRect(col, Offset(fx(st), y), Size((fx(f) - fx(st)).coerceAtLeast(1.5f), 6f * u))
                }
                f++
            }
        }
        // key poses + manual keys
        val yKeys = 66f * u
        keyPoses.forEach { k -> drawLine(Kt.TextDim.copy(alpha = 0.6f), Offset(fx(k), yKeys), Offset(fx(k), yKeys + 8f * u), 1.5f) }
        editKeys.forEach { k ->
            val x = fx(k.frame); val y = yKeys + 18f * u
            val p = Path().apply { moveTo(x, y - 6f * u); lineTo(x + 5f * u, y); lineTo(x, y + 6f * u); lineTo(x - 5f * u, y); close() }
            drawPath(p, if (k.joint == selectedJoint) Kt.Amber else Color(0xFFFFE08A))
        }
        // range
        if (range.first > 0 || range.second < n - 1) {
            drawRect(Kt.Teal.copy(alpha = 0.14f), Offset(fx(range.first), 0f), Size((fx(range.second) - fx(range.first)).coerceAtLeast(2f), h))
            drawRect(Kt.Teal, Offset(fx(range.first), 0f), Size((fx(range.second) - fx(range.first)).coerceAtLeast(2f), h), style = Stroke(1.5f))
        }
        // playhead
        val px = fx(frame)
        drawLine(Color.White, Offset(px, 0f), Offset(px, h), 2f)
    }
}
