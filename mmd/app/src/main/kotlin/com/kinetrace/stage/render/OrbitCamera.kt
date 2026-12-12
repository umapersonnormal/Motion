package com.kinetrace.stage.render

import android.opengl.Matrix
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/** Free camera orbiting a target, in render space (MMD space mirrored on Z). yaw = 0 looks at the model's front. */
class OrbitCamera {
    @Volatile var yawDeg = 0f
    @Volatile var pitchDeg = 6f
    @Volatile var distance = 42f
    @Volatile var targetX = 0f
    @Volatile var targetY = 10f
    @Volatile var targetZ = 0f
    @Volatile var fovDeg = 30f

    fun eye(): FloatArray {
        val y = Math.toRadians(yawDeg.toDouble()); val p = Math.toRadians(pitchDeg.toDouble())
        return floatArrayOf((targetX + distance * sin(y) * cos(p)).toFloat(), (targetY + distance * sin(p)).toFloat(), (targetZ + distance * cos(y) * cos(p)).toFloat())
    }

    fun view(out: FloatArray) {
        val e = eye()
        Matrix.setLookAtM(out, 0, e[0], e[1], e[2], targetX, targetY, targetZ, 0f, 1f, 0f)
    }

    fun orbit(dxPx: Float, dyPx: Float) {
        yawDeg = (yawDeg - dxPx * 0.3f) % 360f
        pitchDeg = (pitchDeg + dyPx * 0.25f).coerceIn(-85f, 89f)
    }

    fun zoom(factor: Float) { distance = (distance / factor).coerceIn(2f, 400f) }

    fun pan(dxPx: Float, dyPx: Float, viewHeightPx: Float) {
        val scale = 2f * distance * tan(Math.toRadians(fovDeg / 2.0)).toFloat() / viewHeightPx
        val y = Math.toRadians(yawDeg.toDouble()); val p = Math.toRadians(pitchDeg.toDouble())
        val rx = cos(y).toFloat(); val rz = -sin(y).toFloat()
        // camera up vector
        val ux = (-sin(p) * sin(y)).toFloat(); val uy = cos(p).toFloat(); val uz = (-sin(p) * cos(y)).toFloat()
        targetX += -dxPx * scale * rx + dyPx * scale * ux
        targetY += dyPx * scale * uy
        targetZ += -dxPx * scale * rz + dyPx * scale * uz
    }

    fun reset() { yawDeg = 0f; pitchDeg = 6f; distance = 42f; targetX = 0f; targetY = 10f; targetZ = 0f }
}
