package com.kinetrace.mmd.anim

import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Vec3
import com.kinetrace.mmd.format.CameraKey
import com.kinetrace.mmd.format.LightKey
import com.kinetrace.mmd.format.MmdMotion

/** A camera in MMD space: [eye] looking along [forward] with [up]; [fovDeg] is the vertical field of view. */
class CameraPose(val target: Vec3, val eye: Vec3, val forward: Vec3, val up: Vec3, val fovDeg: Float, val perspective: Boolean) {
    companion object {
        /** MMD camera from its VMD parameters: orbit around [target] at [distance] (negative = in front). */
        fun fromMmd(target: Vec3, rotation: Vec3, distance: Double, fovDeg: Float, perspective: Boolean = true): CameraPose {
            val r = Quat.axisAngle(Vec3.UNIT_Y, -rotation.y) * Quat.axisAngle(Vec3.UNIT_X, -rotation.x) * Quat.axisAngle(Vec3.UNIT_Z, -rotation.z)
            val fwd = r.rotate(Vec3.UNIT_Z)
            return CameraPose(target, target + fwd * distance, fwd, r.rotate(Vec3.UNIT_Y), fovDeg, perspective)
        }
    }
}

class LightState(val color: Vec3, val direction: Vec3) {
    companion object {
        /** MMD's default light: colour 154/255, direction (-0.5, -1, 0.5). */
        val DEFAULT = LightState(Vec3(154 / 255.0, 154 / 255.0, 154 / 255.0), Vec3(-0.5, -1.0, 0.5))
    }
}

object CameraSampler {
    /** Camera at [frame]; keys one frame apart are cuts (no interpolation), as in MMD. */
    fun sample(keys: List<CameraKey>, frame: Float): CameraPose? {
        if (keys.isEmpty()) return null
        val k = MotionBinding.findKey(keys.size, frame) { keys[it].frame }
        if (k < 0) return pose(keys[0])
        if (k >= keys.size - 1) return pose(keys[k])
        val a = keys[k]; val b = keys[k + 1]
        if (b.frame - a.frame <= 1) return pose(a)
        val t = ((frame - a.frame) / (b.frame - a.frame)).coerceIn(0f, 1f)
        val c = b.curves
        fun l(x: Double, y: Double, s: Float) = x + (y - x) * s
        val tx = c[0].eval(t); val ty = c[1].eval(t); val tz = c[2].eval(t); val tr = c[3].eval(t); val td = c[4].eval(t); val tf = c[5].eval(t)
        return CameraPose.fromMmd(
            Vec3(l(a.target.x, b.target.x, tx), l(a.target.y, b.target.y, ty), l(a.target.z, b.target.z, tz)),
            a.rotation.lerp(b.rotation, tr.toDouble()),
            l(a.distance.toDouble(), b.distance.toDouble(), td),
            a.fovDeg + (b.fovDeg - a.fovDeg) * tf, a.perspective)
    }

    private fun pose(k: CameraKey) = CameraPose.fromMmd(k.target, k.rotation, k.distance.toDouble(), k.fovDeg, k.perspective)

    fun sampleLight(keys: List<LightKey>, frame: Float): LightState {
        if (keys.isEmpty()) return LightState.DEFAULT
        val k = MotionBinding.findKey(keys.size, frame) { keys[it].frame }
        if (k < 0) return LightState(keys[0].color, keys[0].direction)
        if (k >= keys.size - 1) return LightState(keys[k].color, keys[k].direction)
        val a = keys[k]; val b = keys[k + 1]
        if (b.frame - a.frame <= 1) return LightState(a.color, a.direction)
        val t = ((frame - a.frame) / (b.frame - a.frame)).toDouble().coerceIn(0.0, 1.0)
        return LightState(a.color.lerp(b.color, t), a.direction.lerp(b.direction, t))
    }

    fun hasCamera(m: MmdMotion) = m.camera.isNotEmpty()
}
