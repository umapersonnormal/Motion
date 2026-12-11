package com.kinetrace.core.depth

import com.kinetrace.core.math.Mat3
import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Stats
import com.kinetrace.core.math.Vec3
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.sqrt

/**
 * Estimates the ground plane from foot points (camera space, Y-up) so a tilted camera does not produce
 * a tilted character. Candidate points are the lowest, slowest foot points of each frame (likely
 * ground contacts). A robust plane fit (RANSAC + least squares) gives the up vector; when the
 * candidates do not span enough area (subject standing still) the camera's own up axis is kept.
 */
object FloorEstimator {

    data class Result(
        /** Rotation taking camera-space (Y-up) vectors into the gravity-aligned world. */
        val alignment: Quat,
        /** World-space height that must be subtracted so the floor lies at y = 0. */
        val floorHeight: Double,
        val tiltDeg: Double,
        val inlierRatio: Double,
        val fromFit: Boolean,
        val fromPosture: Boolean = false
    )

    /**
     * Fallback when the ground plane is not observable: the median body vertical axis (ankles -> shoulders,
     * only frames with straight legs) approximates gravity for upright motion. Biased by a few degrees
     * when the subject leans, so it is only used when the plane fit is impossible.
     */
    fun fromPosture(bodyAxes: List<Vec3>, footPoints: List<Vec3>, maxTiltDeg: Double = 40.0): Result? {
        if (bodyAxes.size < 10) return null
        val up = Vec3(
            Stats.median(bodyAxes.map { it.x }), Stats.median(bodyAxes.map { it.y }), Stats.median(bodyAxes.map { it.z })
        ).normalized()
        val tilt = Math.toDegrees(acos(up.y.coerceIn(-1.0, 1.0)))
        if (tilt > maxTiltDeg) return null
        val align = Quat.fromTo(up, Vec3.UNIT_Y)
        val h = if (footPoints.isEmpty()) 0.0 else Stats.percentile(footPoints.map { align.rotate(it).y }.toDoubleArray(), 0.1)
        return Result(align, h, tilt, 0.0, fromFit = false, fromPosture = true)
    }

    fun estimate(candidates: List<Vec3>, maxTiltDeg: Double = 40.0, inlierThreshold: Double = 0.04): Result {
        if (candidates.size < 12) return fallback(candidates)
        // Spread check: plane orientation is only observable if contacts cover an area.
        val c = Vec3.average(candidates)
        var sxx = 0.0; var sxy = 0.0; var sxz = 0.0; var syy = 0.0; var syz = 0.0; var szz = 0.0
        for (p in candidates) {
            val d = p - c
            sxx += d.x * d.x; sxy += d.x * d.y; sxz += d.x * d.z; syy += d.y * d.y; syz += d.y * d.z; szz += d.z * d.z
        }
        val n = candidates.size.toDouble()
        val cov = Mat3(sxx / n, sxy / n, sxz / n, sxy / n, syy / n, syz / n, sxz / n, syz / n, szz / n)
        val (vals, _) = Stats.symmetricEigen(cov)
        // Two largest eigenvalues describe spread on the plane; need ~0.35 m std in both directions.
        if (sqrt(vals[1].coerceAtLeast(0.0)) < 0.25) return fallback(candidates)

        // RANSAC over the candidate set (deterministic LCG so results are reproducible).
        var seed = 12345L
        fun rnd(k: Int): Int { seed = (seed * 6364136223846793005L + 1442695040888963407L); return ((seed ushr 33) % k).toInt() }
        var bestInliers: List<Vec3> = emptyList()
        var bestNormal = Vec3.UNIT_Y
        val cosMax = kotlin.math.cos(Math.toRadians(maxTiltDeg))
        repeat(300) {
            val a = candidates[rnd(candidates.size)]; val b = candidates[rnd(candidates.size)]; val d = candidates[rnd(candidates.size)]
            var nrm = (b - a) cross (d - a)
            if (nrm.lengthSq() < 1e-8) return@repeat
            nrm = nrm.normalized()
            if (nrm.y < 0) nrm = -nrm
            if (nrm.y < cosMax) return@repeat
            val inl = candidates.filter { abs((it - a) dot nrm) < inlierThreshold }
            if (inl.size > bestInliers.size) { bestInliers = inl; bestNormal = nrm }
        }
        if (bestInliers.size < candidates.size * 0.3) return fallback(candidates)
        val normal = fitPlaneNormal(bestInliers, bestNormal)
        val align = Quat.fromTo(normal, Vec3.UNIT_Y)
        val heights = bestInliers.map { align.rotate(it).y }.toDoubleArray()
        val tilt = Math.toDegrees(acos(normal.y.coerceIn(-1.0, 1.0)))
        return Result(align, Stats.median(heights), tilt, bestInliers.size.toDouble() / candidates.size, true)
    }

    private fun fitPlaneNormal(points: List<Vec3>, hint: Vec3): Vec3 {
        val c = Vec3.average(points)
        var sxx = 0.0; var sxy = 0.0; var sxz = 0.0; var syy = 0.0; var syz = 0.0; var szz = 0.0
        for (p in points) {
            val d = p - c
            sxx += d.x * d.x; sxy += d.x * d.y; sxz += d.x * d.z; syy += d.y * d.y; syz += d.y * d.z; szz += d.z * d.z
        }
        val (_, vecs) = Stats.symmetricEigen(Mat3(sxx, sxy, sxz, sxy, syy, syz, sxz, syz, szz))
        var nrm = vecs[0].normalized()
        if (nrm dot hint < 0) nrm = -nrm
        return nrm
    }

    private fun fallback(candidates: List<Vec3>): Result {
        val h = if (candidates.isEmpty()) 0.0 else Stats.percentile(candidates.map { it.y }.toDoubleArray(), 0.1)
        return Result(Quat.IDENTITY, h, 0.0, 0.0, false)
    }
}
