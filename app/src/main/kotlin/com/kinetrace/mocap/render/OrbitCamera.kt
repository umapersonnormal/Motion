package com.kinetrace.mocap.render

import android.opengl.Matrix
import kotlin.math.cos
import kotlin.math.sin

/** Orbit camera around a target point. yaw = 0 looks at the character's front (+Z side). */
class OrbitCamera {
    @Volatile var yawDeg = 25f
    @Volatile var pitchDeg = 12f
    @Volatile var distance = 4.2f
    @Volatile var targetX = 0f
    @Volatile var targetY = 0.95f
    @Volatile var targetZ = 0f
    @Volatile var follow = true
    var fovDeg = 45f

    fun eye(): FloatArray {
        val y = Math.toRadians(yawDeg.toDouble()); val p = Math.toRadians(pitchDeg.toDouble())
        return floatArrayOf(
            (targetX + distance * sin(y) * cos(p)).toFloat(),
            (targetY + distance * sin(p)).toFloat(),
            (targetZ + distance * cos(y) * cos(p)).toFloat()
        )
    }

    fun viewProj(aspect: Float, out: FloatArray) {
        val e = eye()
        val view = FloatArray(16); val proj = FloatArray(16)
        Matrix.setLookAtM(view, 0, e[0], e[1], e[2], targetX, targetY, targetZ, 0f, 1f, 0f)
        Matrix.perspectiveM(proj, 0, fovDeg, aspect, 0.05f, 200f)
        Matrix.multiplyMM(out, 0, proj, 0, view, 0)
    }

    fun orbit(dxPx: Float, dyPx: Float) {
        yawDeg = (yawDeg - dxPx * 0.3f) % 360f
        pitchDeg = (pitchDeg + dyPx * 0.25f).coerceIn(-85f, 89f)
    }

    fun zoom(factor: Float) { distance = (distance / factor).coerceIn(0.4f, 60f) }

    /** Pans in the view plane. */
    fun pan(dxPx: Float, dyPx: Float, viewHeightPx: Float) {
        val scale = 2f * distance * kotlin.math.tan(Math.toRadians(fovDeg / 2.0)).toFloat() / viewHeightPx
        val y = Math.toRadians(yawDeg.toDouble())
        val rightX = cos(y).toFloat(); val rightZ = -sin(y).toFloat()
        targetX -= dxPx * scale * rightX
        targetZ -= dxPx * scale * rightZ
        targetY += dyPx * scale
        follow = false
    }

    fun preset(yaw: Float, pitch: Float) { yawDeg = yaw; pitchDeg = pitch; follow = true }
}
