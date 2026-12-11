package com.kinetrace.core.math

import kotlin.math.sqrt

/** Immutable 3D vector (double precision). Right-handed, Y-up world unless stated otherwise. */
data class Vec3(val x: Double, val y: Double, val z: Double) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Double) = Vec3(x * s, y * s, z * s)
    operator fun div(s: Double) = Vec3(x / s, y / s, z / s)
    operator fun unaryMinus() = Vec3(-x, -y, -z)
    infix fun dot(o: Vec3) = x * o.x + y * o.y + z * o.z
    infix fun cross(o: Vec3) = Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun lengthSq() = x * x + y * y + z * z
    fun length() = sqrt(lengthSq())
    fun distanceTo(o: Vec3) = (this - o).length()

    /** Returns the unit vector, or [fallback] when the vector is (numerically) zero. */
    fun normalized(fallback: Vec3 = UNIT_Y): Vec3 {
        val l = length()
        return if (l < 1e-12) fallback else Vec3(x / l, y / l, z / l)
    }

    /** Component of this vector orthogonal to unit vector [axis]. */
    fun rejectFrom(axis: Vec3): Vec3 = this - axis * (this dot axis)

    fun lerp(o: Vec3, t: Double) = Vec3(x + (o.x - x) * t, y + (o.y - y) * t, z + (o.z - z) * t)

    fun isFinite() = x.isFinite() && y.isFinite() && z.isFinite()

    companion object {
        val ZERO = Vec3(0.0, 0.0, 0.0)
        val UNIT_X = Vec3(1.0, 0.0, 0.0)
        val UNIT_Y = Vec3(0.0, 1.0, 0.0)
        val UNIT_Z = Vec3(0.0, 0.0, 1.0)

        fun mid(a: Vec3, b: Vec3) = Vec3((a.x + b.x) * 0.5, (a.y + b.y) * 0.5, (a.z + b.z) * 0.5)

        fun average(points: List<Vec3>): Vec3 {
            if (points.isEmpty()) return ZERO
            var sx = 0.0; var sy = 0.0; var sz = 0.0
            for (p in points) { sx += p.x; sy += p.y; sz += p.z }
            val n = points.size.toDouble()
            return Vec3(sx / n, sy / n, sz / n)
        }
    }
}
