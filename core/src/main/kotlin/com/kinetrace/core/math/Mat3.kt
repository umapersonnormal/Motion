package com.kinetrace.core.math

/** Row-major 3x3 matrix; mRC = row R, column C. */
data class Mat3(
    val m00: Double, val m01: Double, val m02: Double,
    val m10: Double, val m11: Double, val m12: Double,
    val m20: Double, val m21: Double, val m22: Double
) {
    operator fun times(o: Mat3) = Mat3(
        m00 * o.m00 + m01 * o.m10 + m02 * o.m20, m00 * o.m01 + m01 * o.m11 + m02 * o.m21, m00 * o.m02 + m01 * o.m12 + m02 * o.m22,
        m10 * o.m00 + m11 * o.m10 + m12 * o.m20, m10 * o.m01 + m11 * o.m11 + m12 * o.m21, m10 * o.m02 + m11 * o.m12 + m12 * o.m22,
        m20 * o.m00 + m21 * o.m10 + m22 * o.m20, m20 * o.m01 + m21 * o.m11 + m22 * o.m21, m20 * o.m02 + m21 * o.m12 + m22 * o.m22
    )

    operator fun times(v: Vec3) = Vec3(
        m00 * v.x + m01 * v.y + m02 * v.z,
        m10 * v.x + m11 * v.y + m12 * v.z,
        m20 * v.x + m21 * v.y + m22 * v.z
    )

    fun transpose() = Mat3(m00, m10, m20, m01, m11, m21, m02, m12, m22)

    fun determinant() = m00 * (m11 * m22 - m12 * m21) - m01 * (m10 * m22 - m12 * m20) + m02 * (m10 * m21 - m11 * m20)

    companion object {
        val IDENTITY = Mat3(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0)

        fun fromColumns(c0: Vec3, c1: Vec3, c2: Vec3) = Mat3(
            c0.x, c1.x, c2.x,
            c0.y, c1.y, c2.y,
            c0.z, c1.z, c2.z
        )
    }
}

/**
 * Orthonormal frame built from a primary direction and a secondary (hint) direction via Gram-Schmidt.
 * Columns: e1 = primary, e2 = secondary orthogonalised, e3 = e1 x e2.
 */
object Frames {
    fun basis(primary: Vec3, secondary: Vec3): Mat3 {
        val e1 = primary.normalized()
        var s = secondary.rejectFrom(e1)
        if (s.lengthSq() < 1e-10) {
            // secondary parallel to primary: pick any perpendicular
            s = (if (kotlin.math.abs(e1.y) < 0.9) Vec3.UNIT_Y else Vec3.UNIT_X).rejectFrom(e1)
        }
        val e2 = s.normalized()
        val e3 = e1 cross e2
        return Mat3.fromColumns(e1, e2, e3)
    }

    /**
     * Global rotation that maps the rest frame (restPrimary, restSecondary) onto the current frame
     * (primary, secondary).
     */
    fun rotationBetweenFrames(restPrimary: Vec3, restSecondary: Vec3, primary: Vec3, secondary: Vec3): Quat {
        val b0 = basis(restPrimary, restSecondary)
        val b1 = basis(primary, secondary)
        return Quat.fromMat3(b1 * b0.transpose())
    }
}
