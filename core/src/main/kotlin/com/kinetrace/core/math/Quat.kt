package com.kinetrace.core.math

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Unit quaternion (w + xi + yj + zk) representing a rotation. Hamilton convention, active rotations. */
data class Quat(val w: Double, val x: Double, val y: Double, val z: Double) {

    operator fun times(q: Quat) = Quat(
        w * q.w - x * q.x - y * q.y - z * q.z,
        w * q.x + x * q.w + y * q.z - z * q.y,
        w * q.y - x * q.z + y * q.w + z * q.x,
        w * q.z + x * q.y - y * q.x + z * q.w
    )

    fun conjugate() = Quat(w, -x, -y, -z)

    /** Inverse of a unit quaternion. */
    fun inverse() = conjugate()

    fun dot(q: Quat) = w * q.w + x * q.x + y * q.y + z * q.z

    fun negate() = Quat(-w, -x, -y, -z)

    fun norm() = sqrt(w * w + x * x + y * y + z * z)

    fun normalized(): Quat {
        val n = norm()
        return if (n < 1e-12) IDENTITY else Quat(w / n, x / n, y / n, z / n)
    }

    /** Rotates vector [v]. */
    fun rotate(v: Vec3): Vec3 {
        // t = 2 * cross(q.xyz, v); v' = v + w*t + cross(q.xyz, t)
        val tx = 2.0 * (y * v.z - z * v.y)
        val ty = 2.0 * (z * v.x - x * v.z)
        val tz = 2.0 * (x * v.y - y * v.x)
        return Vec3(
            v.x + w * tx + (y * tz - z * ty),
            v.y + w * ty + (z * tx - x * tz),
            v.z + w * tz + (x * ty - y * tx)
        )
    }

    /** Rotation angle in radians in [0, PI]. */
    fun angle(): Double = 2.0 * acos(abs(w).coerceAtMost(1.0))

    /** Returns this or its negation, whichever lies in the same hemisphere as [ref]. */
    fun alignedTo(ref: Quat): Quat = if (dot(ref) < 0) negate() else this

    fun toMat3(): Mat3 {
        val xx = x * x; val yy = y * y; val zz = z * z
        val xy = x * y; val xz = x * z; val yz = y * z
        val wx = w * x; val wy = w * y; val wz = w * z
        return Mat3(
            1 - 2 * (yy + zz), 2 * (xy - wz), 2 * (xz + wy),
            2 * (xy + wz), 1 - 2 * (xx + zz), 2 * (yz - wx),
            2 * (xz - wy), 2 * (yz + wx), 1 - 2 * (xx + yy)
        )
    }

    /** Logarithm map: rotation vector (axis * angle). */
    fun toRotationVector(): Vec3 {
        val q = if (w < 0) negate() else this
        val s = sqrt(q.x * q.x + q.y * q.y + q.z * q.z)
        if (s < 1e-12) return Vec3(2 * q.x, 2 * q.y, 2 * q.z)
        val a = 2.0 * atan2(s, q.w)
        return Vec3(q.x / s * a, q.y / s * a, q.z / s * a)
    }

    /**
     * Converts to intrinsic Euler angles (degrees) for the BVH channel order Z, X, Y, i.e. R = Rz * Rx * Ry.
     * Returns (z, x, y).
     */
    fun toEulerZXY(): Triple<Double, Double, Double> {
        val m = toMat3()
        // R = Rz Rx Ry ; m21 = sin(x)
        val sx = m.m21.coerceIn(-1.0, 1.0)
        val ax = asin(sx)
        val az: Double
        val ay: Double
        if (abs(sx) < 0.999999) {
            az = atan2(-m.m01, m.m11)
            ay = atan2(-m.m20, m.m22)
        } else {
            // gimbal lock: fold Y into Z
            az = atan2(m.m10, m.m00)
            ay = 0.0
        }
        return Triple(Math.toDegrees(az), Math.toDegrees(ax), Math.toDegrees(ay))
    }

    /**
     * Euler angles (degrees) for the FBX default order eEulerXYZ: R = Rz * Ry * Rx (X applied first).
     * Returns (x, y, z).
     */
    fun toEulerXYZ(): Triple<Double, Double, Double> {
        val m = toMat3()
        val sb = (-m.m20).coerceIn(-1.0, 1.0)
        val b = asin(sb)
        val a: Double
        val c: Double
        if (abs(sb) < 0.999999) {
            a = atan2(m.m21, m.m22)
            c = atan2(m.m10, m.m00)
        } else {
            a = atan2(-m.m12, m.m11)
            c = 0.0
        }
        return Triple(Math.toDegrees(a), Math.toDegrees(b), Math.toDegrees(c))
    }

    companion object {
        val IDENTITY = Quat(1.0, 0.0, 0.0, 0.0)

        fun axisAngle(axis: Vec3, angleRad: Double): Quat {
            val a = axis.normalized(Vec3.UNIT_X)
            val h = angleRad * 0.5
            val s = sin(h)
            return Quat(cos(h), a.x * s, a.y * s, a.z * s)
        }

        fun fromRotationVector(v: Vec3): Quat {
            val a = v.length()
            if (a < 1e-12) return Quat(1.0, v.x * 0.5, v.y * 0.5, v.z * 0.5).normalized()
            return axisAngle(v / a, a)
        }

        /** Shortest-arc rotation that maps direction [from] onto direction [to]. */
        fun fromTo(from: Vec3, to: Vec3): Quat {
            val f = from.normalized()
            val t = to.normalized()
            val d = f dot t
            if (d > 1.0 - 1e-12) return IDENTITY
            if (d < -1.0 + 1e-12) {
                var axis = Vec3.UNIT_X cross f
                if (axis.lengthSq() < 1e-8) axis = Vec3.UNIT_Y cross f
                return axisAngle(axis, Math.PI)
            }
            val c = f cross t
            return Quat(1.0 + d, c.x, c.y, c.z).normalized()
        }

        fun fromMat3(m: Mat3): Quat {
            val tr = m.m00 + m.m11 + m.m22
            val q = if (tr > 0) {
                val s = sqrt(tr + 1.0) * 2
                Quat(0.25 * s, (m.m21 - m.m12) / s, (m.m02 - m.m20) / s, (m.m10 - m.m01) / s)
            } else if (m.m00 > m.m11 && m.m00 > m.m22) {
                val s = sqrt(1.0 + m.m00 - m.m11 - m.m22) * 2
                Quat((m.m21 - m.m12) / s, 0.25 * s, (m.m01 + m.m10) / s, (m.m02 + m.m20) / s)
            } else if (m.m11 > m.m22) {
                val s = sqrt(1.0 + m.m11 - m.m00 - m.m22) * 2
                Quat((m.m02 - m.m20) / s, (m.m01 + m.m10) / s, 0.25 * s, (m.m12 + m.m21) / s)
            } else {
                val s = sqrt(1.0 + m.m22 - m.m00 - m.m11) * 2
                Quat((m.m10 - m.m01) / s, (m.m02 + m.m20) / s, (m.m12 + m.m21) / s, 0.25 * s)
            }
            return q.normalized()
        }

        /** Builds R = Rz(z) * Rx(x) * Ry(y) from degrees (BVH ZXY channel order). */
        fun fromEulerZXY(zDeg: Double, xDeg: Double, yDeg: Double): Quat =
            axisAngle(Vec3.UNIT_Z, Math.toRadians(zDeg)) *
                axisAngle(Vec3.UNIT_X, Math.toRadians(xDeg)) *
                axisAngle(Vec3.UNIT_Y, Math.toRadians(yDeg))

        fun slerp(a: Quat, b0: Quat, t: Double): Quat {
            var b = b0
            var d = a.dot(b)
            if (d < 0) { b = b.negate(); d = -d }
            if (d > 0.9995) {
                return Quat(
                    a.w + (b.w - a.w) * t, a.x + (b.x - a.x) * t,
                    a.y + (b.y - a.y) * t, a.z + (b.z - a.z) * t
                ).normalized()
            }
            val theta0 = acos(d.coerceIn(-1.0, 1.0))
            val theta = theta0 * t
            val s0 = cos(theta) - d * sin(theta) / sin(theta0)
            val s1 = sin(theta) / sin(theta0)
            return Quat(
                a.w * s0 + b.w * s1, a.x * s0 + b.x * s1,
                a.y * s0 + b.y * s1, a.z * s0 + b.z * s1
            ).normalized()
        }

        /** Angle in radians between two rotations. */
        fun angleBetween(a: Quat, b: Quat): Double = (a.conjugate() * b).angle()
    }
}
