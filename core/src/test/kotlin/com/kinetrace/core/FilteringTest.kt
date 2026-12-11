package com.kinetrace.core

import com.kinetrace.core.filtering.OneEuroFilter
import com.kinetrace.core.filtering.QuatFilters
import com.kinetrace.core.filtering.SignalOps
import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Stats
import com.kinetrace.core.math.Vec3
import com.kinetrace.core.reconstruction.LandmarkTracks
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.sin

class FilteringTest {
    private val fps = 30.0

    @Test fun oneEuroRemovesJitterButKeepsMotion() {
        val rnd = Random(2)
        val n = 300
        val truth = DoubleArray(n) { 0.3 * sin(2 * PI * 1.0 * it / fps) }
        val noisy = DoubleArray(n) { truth[it] + rnd.nextGaussian() * 0.01 }
        val out = OneEuroFilter.filterBidirectional(noisy, fps, LandmarkTracks.BODY_MIN_CUTOFF, LandmarkTracks.BODY_BETA)
        val errIn = Stats.rms(DoubleArray(n) { noisy[it] - truth[it] })
        val errOut = Stats.rms(DoubleArray(n) { out[it] - truth[it] })
        println("1 Hz motion: raw rms=$errIn filtered rms=$errOut max=${out.max()}")
        // fast motion passes through (adaptive cutoff) without adding error
        assertTrue("filtered error $errOut should not exceed raw $errIn", errOut < errIn * 1.15)
        // slow motion (5 cm @ 0.3 Hz) is cleaned substantially
        val slowTruth = DoubleArray(n) { 0.05 * sin(2 * PI * 0.3 * it / fps) }
        val slowNoisy = DoubleArray(n) { slowTruth[it] + rnd.nextGaussian() * 0.01 }
        val slowOut = OneEuroFilter.filterBidirectional(slowNoisy, fps, LandmarkTracks.BODY_MIN_CUTOFF, LandmarkTracks.BODY_BETA)
        val slowErr = Stats.rms(DoubleArray(n) { slowOut[it] - slowTruth[it] })
        println("slow motion: filtered rms=$slowErr")
        assertTrue(slowErr < 0.01 * 0.6)
        // amplitude preserved (no strong attenuation of a 1 Hz movement)
        assertTrue(out.max() > 0.28)
        // at rest the filter is strong
        val rest = DoubleArray(n) { 0.5 + rnd.nextGaussian() * 0.01 }
        val restOut = OneEuroFilter.filterBidirectional(rest, fps, LandmarkTracks.BODY_MIN_CUTOFF, LandmarkTracks.BODY_BETA)
        val restErr = Stats.rms(DoubleArray(n) { restOut[it] - 0.5 })
        println("rest: filtered rms=$restErr")
        assertTrue(restErr < 0.01 * 0.5)
    }

    @Test fun bidirectionalFilterHasNoLag() {
        val n = 200
        val step = DoubleArray(n) { if (it < 100) 0.0 else 1.0 }
        val out = OneEuroFilter.filterBidirectional(step, fps, 1.0, 0.0)
        assertEquals(0.5, out[100], 0.15) // symmetric around the edge
    }

    @Test fun hampelFindsSpikes() {
        val rnd = Random(5)
        val n = 200
        val v = DoubleArray(n) { sin(it * 0.05) + rnd.nextGaussian() * 0.005 }
        v[50] += 0.5; v[120] -= 0.8
        val o = SignalOps.hampelOutliers(v, BooleanArray(n) { true }, 4, 3.5, 0.06)
        println("hampel outliers: ${o.indices.filter { o[it] }}")
        assertTrue(o[50] && o[120])
        assertTrue(o.count { it } <= 4)
    }

    @Test fun fillGapsInterpolatesShortAndHoldsLong() {
        val v = doubleArrayOf(0.0, 1.0, 9.0, 9.0, 4.0, 5.0, 9.0, 9.0, 9.0, 9.0, 9.0, 11.0)
        val valid = booleanArrayOf(true, true, false, false, true, true, false, false, false, false, false, true)
        val filled = SignalOps.fillGaps(v, valid, 3)
        assertEquals(2.0, v[2], 1e-9); assertEquals(3.0, v[3], 1e-9)
        assertEquals(5.0, v[6], 1e-9); assertEquals(11.0, v[10], 1e-9) // long gap held at nearest
        assertTrue(filled[2] && filled[8] && !filled[4])
    }

    @Test fun cleanBinaryClosesGapsAndDropsBlips() {
        val m = booleanArrayOf(true, true, false, true, true, false, false, false, true, false, false)
        val c = SignalOps.cleanBinary(m, 1, 2)
        assertArrayEquals(booleanArrayOf(true, true, true, true, true, false, false, false, false, false, false), c)
    }

    @Test fun quaternionContinuityAndSmoothing() {
        val rnd = Random(9)
        val n = 120
        val truth = Array(n) { Quat.axisAngle(Vec3(0.3, 1.0, 0.2), 0.02 * it) }
        val noisy = Array(n) {
            val q = truth[it] * Quat.fromRotationVector(Vec3(rnd.nextGaussian(), rnd.nextGaussian(), rnd.nextGaussian()) * 0.03)
            if (it % 7 == 0) q.negate() else q
        }
        QuatFilters.enforceContinuity(noisy)
        for (i in 1 until n) assertTrue(noisy[i].dot(noisy[i - 1]) > 0)
        val sm = QuatFilters.gaussianSmooth(noisy, 2.0)
        val e0 = (0 until n).map { Quat.angleBetween(noisy[it], truth[it]) }.average()
        val e1 = (0 until n).map { Quat.angleBetween(sm[it], truth[it]) }.average()
        assertTrue("smoothing reduces error $e1 < $e0", e1 < e0 * 0.6)
        val oe = QuatFilters.oneEuro(noisy, fps, 1.5, 0.3)
        val e2 = (0 until n).map { Quat.angleBetween(oe[it], truth[it]) }.average()
        assertTrue(e2 < e0)
    }
}
