package com.kinetrace.core.filtering

import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Vec3

/** Filters operating on quaternion tracks. */
object QuatFilters {

    /** Makes consecutive quaternions lie in the same hemisphere (removes sign flips) in place. */
    fun enforceContinuity(track: Array<Quat>) {
        for (i in 1 until track.size) track[i] = track[i].alignedTo(track[i - 1])
    }

    /**
     * Zero-phase smoothing in the tangent space of a reference rotation per window: each sample is
     * expressed as a rotation vector relative to its neighbourhood mean and Gaussian-averaged.
     * Robust for large rotations because averaging happens locally.
     */
    fun gaussianSmooth(track: Array<Quat>, sigma: Double): Array<Quat> {
        if (sigma <= 0.01 || track.size < 3) return track.copyOf()
        val src = track.copyOf()
        enforceContinuity(src)
        val r = maxOf(1, (3 * sigma).toInt())
        val kernel = DoubleArray(2 * r + 1) { kotlin.math.exp(-0.5 * ((it - r) * (it - r)) / (sigma * sigma)) }
        return Array(src.size) { i ->
            val ref = src[i]
            val refInv = ref.conjugate()
            var sx = 0.0; var sy = 0.0; var sz = 0.0; var w = 0.0
            for (k in -r..r) {
                val j = i + k
                if (j < 0 || j >= src.size) continue
                val d = (refInv * src[j]).toRotationVector()
                val kw = kernel[k + r]
                sx += d.x * kw; sy += d.y * kw; sz += d.z * kw; w += kw
            }
            (ref * Quat.fromRotationVector(Vec3(sx / w, sy / w, sz / w))).normalized()
        }
    }

    /** Bidirectional One-Euro on quaternion components (after continuity), renormalised. */
    fun oneEuro(track: Array<Quat>, fps: Double, minCutoff: Double, beta: Double): Array<Quat> {
        if (track.size < 3) return track.copyOf()
        val src = track.copyOf()
        enforceContinuity(src)
        val n = src.size
        val w = OneEuroFilter.filterBidirectional(DoubleArray(n) { src[it].w }, fps, minCutoff, beta)
        val x = OneEuroFilter.filterBidirectional(DoubleArray(n) { src[it].x }, fps, minCutoff, beta)
        val y = OneEuroFilter.filterBidirectional(DoubleArray(n) { src[it].y }, fps, minCutoff, beta)
        val z = OneEuroFilter.filterBidirectional(DoubleArray(n) { src[it].z }, fps, minCutoff, beta)
        return Array(n) { Quat(w[it], x[it], y[it], z[it]).normalized() }
    }

    /**
     * Repairs short "out-and-back" spikes (angular speed above a robust threshold on the way out and on
     * the way back within [maxRun] samples) by spherical interpolation between the good neighbours.
     * Returns a mask of repaired samples.
     */
    fun repairSpikes(track: Array<Quat>, fps: Double, maxRun: Int, minThreshold: Double = 12.0): BooleanArray {
        val n = track.size
        val bad = BooleanArray(n)
        if (n < 5) return bad
        val sp = angularSpeeds(track, fps)
        val tail = sp.copyOfRange(1, n)
        val med = com.kinetrace.core.math.Stats.median(tail)
        val mad = 1.4826 * com.kinetrace.core.math.Stats.median(DoubleArray(n - 1) { kotlin.math.abs(tail[it] - med) })
        val thr = maxOf(med + 8 * mad, minThreshold)
        var i = 1
        while (i < n) {
            if (sp[i] > thr) {
                var k = i
                var found = -1
                while (k + 1 < n && k - i < maxRun) {
                    if (sp[k + 1] > thr) { found = k; break }
                    k++
                }
                if (found >= 0) { for (m in i..found) bad[m] = true; i = found + 1; continue }
            }
            i++
        }
        for (run in SignalOps.runs(bad)) {
            val a = run.first - 1; val b = run.last + 1
            if (a < 0 || b >= n) { for (m in run) bad[m] = false; continue }
            val qa = track[a]; val qb = track[b]
            for (m in run) track[m] = Quat.slerp(qa, qb, (m - a).toDouble() / (b - a))
        }
        return bad
    }

    /**
     * Limits angular speed to [maxSpeed] (rad/s) on samples flagged in [mask] (typically low confidence),
     * using a forward and a backward pass averaged together so no lag is introduced.
     */
    fun limitRate(track: Array<Quat>, fps: Double, maxSpeed: Double, mask: BooleanArray): Int {
        val n = track.size
        if (n < 3) return 0
        val maxStep = maxSpeed / fps
        fun pass(order: IntProgression): Array<Quat> {
            val out = track.copyOf()
            var prev: Quat? = null
            for (i in order) {
                val p = prev
                if (p != null && mask[i]) {
                    val ang = Quat.angleBetween(p, out[i])
                    if (ang > maxStep) out[i] = Quat.slerp(p, out[i], maxStep / ang)
                }
                prev = out[i]
            }
            return out
        }
        val fwd = pass(0 until n)
        val bwd = pass(n - 1 downTo 0)
        var changed = 0
        for (i in 0 until n) {
            val q = Quat.slerp(fwd[i], bwd[i], 0.5)
            if (Quat.angleBetween(q, track[i]) > 1e-4) changed++
            track[i] = q
        }
        return changed
    }

    /** Angular speed (rad/s) between consecutive samples. */
    fun angularSpeeds(track: Array<Quat>, fps: Double): DoubleArray =
        DoubleArray(track.size) { i -> if (i == 0) 0.0 else Quat.angleBetween(track[i - 1], track[i]) * fps }
}
