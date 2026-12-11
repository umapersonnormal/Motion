package com.kinetrace.core.filtering

import kotlin.math.PI
import kotlin.math.abs

/**
 * One Euro filter (Casiez, Roussel & Vogel, CHI 2012): adaptive low-pass whose cutoff rises with speed,
 * removing jitter at rest while keeping fast motions responsive.
 */
class OneEuroFilter(
    private val minCutoff: Double,
    private val beta: Double,
    private val dCutoff: Double = 1.0
) {
    private var xPrev = 0.0
    private var dxPrev = 0.0
    private var initialized = false

    private fun alpha(cutoff: Double, dt: Double): Double {
        val tau = 1.0 / (2 * PI * cutoff)
        return 1.0 / (1.0 + tau / dt)
    }

    fun reset() { initialized = false }

    fun filter(x: Double, dt: Double): Double {
        if (!initialized) {
            initialized = true; xPrev = x; dxPrev = 0.0
            return x
        }
        val dx = (x - xPrev) / dt
        val ad = alpha(dCutoff, dt)
        val dxHat = ad * dx + (1 - ad) * dxPrev
        val cutoff = minCutoff + beta * abs(dxHat)
        val a = alpha(cutoff, dt)
        val xHat = a * x + (1 - a) * xPrev
        xPrev = xHat; dxPrev = dxHat
        return xHat
    }

    companion object {
        /**
         * Zero-phase version for offline data: filters forward and backward and averages, cancelling the
         * lag a causal filter would introduce.
         */
        fun filterBidirectional(values: DoubleArray, fps: Double, minCutoff: Double, beta: Double, dCutoff: Double = 1.0): DoubleArray {
            val n = values.size
            if (n < 3) return values.copyOf()
            val dt = 1.0 / fps
            val fwd = DoubleArray(n)
            val bwd = DoubleArray(n)
            val f1 = OneEuroFilter(minCutoff, beta, dCutoff)
            for (i in 0 until n) fwd[i] = f1.filter(values[i], dt)
            val f2 = OneEuroFilter(minCutoff, beta, dCutoff)
            for (i in n - 1 downTo 0) bwd[i] = f2.filter(values[i], dt)
            return DoubleArray(n) { 0.5 * (fwd[it] + bwd[it]) }
        }
    }
}
