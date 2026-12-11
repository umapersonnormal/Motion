package com.kinetrace.core.filtering

import com.kinetrace.core.math.Stats
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/** Offline 1D signal utilities used by the motion-cleaning stages. */
object SignalOps {

    /**
     * Detrended Hampel filter: each valid sample is compared with the mean of the medians of its left and
     * right neighbourhoods (exact for linear trends, so fast but smooth motion is not flagged); samples
     * whose residual exceeds [k] robust standard deviations (MAD of residuals in the window) and
     * [minDeviation] are marked as outliers.
     */
    fun hampelOutliers(values: DoubleArray, valid: BooleanArray, halfWindow: Int, k: Double, minDeviation: Double): BooleanArray {
        val n = values.size
        val out = BooleanArray(n)
        val resid = DoubleArray(n) { Double.NaN }
        val buf = DoubleArray(halfWindow)
        for (i in 0 until n) {
            if (!valid[i]) continue
            var m = 0
            for (j in max(0, i - halfWindow) until i) if (valid[j]) buf[m++] = values[j]
            val left = if (m >= 2) Stats.median(buf.copyOf(m)) else Double.NaN
            m = 0
            for (j in i + 1..min(n - 1, i + halfWindow)) if (valid[j]) buf[m++] = values[j]
            val right = if (m >= 2) Stats.median(buf.copyOf(m)) else Double.NaN
            val pred = when {
                !left.isNaN() && !right.isNaN() -> 0.5 * (left + right)
                !left.isNaN() -> left
                !right.isNaN() -> right
                else -> continue
            }
            resid[i] = values[i] - pred
        }
        val win = DoubleArray(2 * halfWindow + 1)
        for (i in 0 until n) {
            if (resid[i].isNaN()) continue
            var m = 0
            for (j in max(0, i - halfWindow)..min(n - 1, i + halfWindow)) if (!resid[j].isNaN()) win[m++] = abs(resid[j])
            if (m < 5) continue
            val mad = 1.4826 * Stats.median(win.copyOf(m))
            val dev = abs(resid[i])
            if (dev > k * mad && dev > minDeviation) out[i] = true
        }
        return out
    }

    /**
     * Fills samples where valid[i] is false by linear interpolation between the nearest valid samples.
     * Gaps longer than [maxGap] are held at the nearest valid value instead (flagged by the caller).
     * Leading/trailing gaps are held. Returns a mask of samples that were filled by interpolation.
     */
    fun fillGaps(values: DoubleArray, valid: BooleanArray, maxGap: Int): BooleanArray {
        val n = values.size
        val filled = BooleanArray(n)
        val first = valid.indexOfFirst { it }
        if (first < 0) return filled
        for (i in 0 until first) { values[i] = values[first]; filled[i] = true }
        var prev = first
        var i = first + 1
        while (i < n) {
            if (valid[i]) {
                val gap = i - prev - 1
                if (gap > 0) {
                    for (g in prev + 1 until i) {
                        if (gap <= maxGap) {
                            val t = (g - prev).toDouble() / (i - prev)
                            values[g] = values[prev] + (values[i] - values[prev]) * t
                        } else {
                            values[g] = if (g - prev <= i - g) values[prev] else values[i]
                        }
                        filled[g] = true
                    }
                }
                prev = i
            }
            i++
        }
        for (g in prev + 1 until n) { values[g] = values[prev]; filled[g] = true }
        return filled
    }

    /** Zero-phase Gaussian smoothing with standard deviation [sigma] (in samples). */
    fun gaussian(values: DoubleArray, sigma: Double): DoubleArray {
        if (sigma <= 0.01) return values.copyOf()
        val r = max(1, (3 * sigma).toInt())
        val kernel = DoubleArray(2 * r + 1) { exp(-0.5 * ((it - r) * (it - r)) / (sigma * sigma)) }
        val n = values.size
        return DoubleArray(n) { i ->
            var s = 0.0; var w = 0.0
            for (k in -r..r) {
                val j = i + k
                if (j < 0 || j >= n) continue
                s += values[j] * kernel[k + r]; w += kernel[k + r]
            }
            s / w
        }
    }

    /** Runs of true values as [start, endInclusive] pairs. */
    fun runs(mask: BooleanArray): List<IntRange> {
        val out = ArrayList<IntRange>()
        var i = 0
        while (i < mask.size) {
            if (mask[i]) {
                val s = i
                while (i + 1 < mask.size && mask[i + 1]) i++
                out.add(s..i)
            }
            i++
        }
        return out
    }

    /** Closes false-gaps of at most [maxGap] samples between true runs, then removes true runs shorter than [minRun]. */
    fun cleanBinary(mask: BooleanArray, maxGap: Int, minRun: Int): BooleanArray {
        val m = mask.copyOf()
        val gaps = runs(BooleanArray(m.size) { !m[it] })
        for (g in gaps) if (g.first > 0 && g.last < m.size - 1 && g.last - g.first + 1 <= maxGap) for (i in g) m[i] = true
        for (r in runs(m)) if (r.last - r.first + 1 < minRun) for (i in r) m[i] = false
        return m
    }
}
