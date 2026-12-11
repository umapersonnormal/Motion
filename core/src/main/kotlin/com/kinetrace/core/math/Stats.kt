package com.kinetrace.core.math

object Stats {
    fun median(values: DoubleArray): Double {
        if (values.isEmpty()) return Double.NaN
        val s = values.copyOf()
        s.sort()
        val n = s.size
        return if (n % 2 == 1) s[n / 2] else 0.5 * (s[n / 2 - 1] + s[n / 2])
    }

    fun median(values: List<Double>): Double = median(values.toDoubleArray())

    fun percentile(values: DoubleArray, p: Double): Double {
        if (values.isEmpty()) return Double.NaN
        val s = values.copyOf()
        s.sort()
        val idx = (p.coerceIn(0.0, 1.0) * (s.size - 1))
        val lo = idx.toInt()
        val hi = minOf(lo + 1, s.size - 1)
        val f = idx - lo
        return s[lo] * (1 - f) + s[hi] * f
    }

    fun mean(values: DoubleArray): Double = if (values.isEmpty()) Double.NaN else values.sum() / values.size

    fun rms(values: DoubleArray): Double {
        if (values.isEmpty()) return Double.NaN
        var s = 0.0
        for (v in values) s += v * v
        return kotlin.math.sqrt(s / values.size)
    }

    /** Solves the symmetric 3x3 system A x = b by Cramer's rule; returns null if singular. */
    fun solve3(a: Mat3, b: Vec3): Vec3? {
        val det = a.determinant()
        if (kotlin.math.abs(det) < 1e-12) return null
        val dx = Mat3(b.x, a.m01, a.m02, b.y, a.m11, a.m12, b.z, a.m21, a.m22).determinant()
        val dy = Mat3(a.m00, b.x, a.m02, a.m10, b.y, a.m12, a.m20, b.z, a.m22).determinant()
        val dz = Mat3(a.m00, a.m01, b.x, a.m10, a.m11, b.y, a.m20, a.m21, b.z).determinant()
        return Vec3(dx / det, dy / det, dz / det)
    }

    /**
     * Smallest-eigenvalue eigenvector of a symmetric 3x3 matrix (Jacobi iteration).
     * Returns eigenvalues sorted ascending with their eigenvectors.
     */
    fun symmetricEigen(m: Mat3): Pair<DoubleArray, Array<Vec3>> {
        val a = arrayOf(
            doubleArrayOf(m.m00, m.m01, m.m02),
            doubleArrayOf(m.m10, m.m11, m.m12),
            doubleArrayOf(m.m20, m.m21, m.m22)
        )
        val v = arrayOf(doubleArrayOf(1.0, 0.0, 0.0), doubleArrayOf(0.0, 1.0, 0.0), doubleArrayOf(0.0, 0.0, 1.0))
        repeat(50) {
            var p = 0; var q = 1
            var maxOff = kotlin.math.abs(a[0][1])
            if (kotlin.math.abs(a[0][2]) > maxOff) { p = 0; q = 2; maxOff = kotlin.math.abs(a[0][2]) }
            if (kotlin.math.abs(a[1][2]) > maxOff) { p = 1; q = 2; maxOff = kotlin.math.abs(a[1][2]) }
            if (maxOff < 1e-14) return@repeat
            val theta = (a[q][q] - a[p][p]) / (2 * a[p][q])
            val t = (if (theta >= 0) 1.0 else -1.0) / (kotlin.math.abs(theta) + kotlin.math.sqrt(theta * theta + 1))
            val c = 1 / kotlin.math.sqrt(t * t + 1)
            val s = t * c
            for (k in 0 until 3) {
                val akp = a[k][p]; val akq = a[k][q]
                a[k][p] = c * akp - s * akq
                a[k][q] = s * akp + c * akq
            }
            for (k in 0 until 3) {
                val apk = a[p][k]; val aqk = a[q][k]
                a[p][k] = c * apk - s * aqk
                a[q][k] = s * apk + c * aqk
            }
            for (k in 0 until 3) {
                val vkp = v[k][p]; val vkq = v[k][q]
                v[k][p] = c * vkp - s * vkq
                v[k][q] = s * vkp + c * vkq
            }
        }
        val idx = (0 until 3).sortedBy { a[it][it] }
        val vals = DoubleArray(3) { a[idx[it]][idx[it]] }
        val vecs = Array(3) { Vec3(v[0][idx[it]], v[1][idx[it]], v[2][idx[it]]) }
        return vals to vecs
    }
}
