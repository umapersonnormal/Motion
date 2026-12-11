package com.kinetrace.core

import com.kinetrace.core.filtering.QuatFilters
import com.kinetrace.core.ik.FootContactDetector
import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Stats
import com.kinetrace.core.math.Vec3
import com.kinetrace.core.motion.MotionClip
import com.kinetrace.core.reconstruction.Pose3DReconstructor
import com.kinetrace.core.reconstruction.ReconstructionParams
import com.kinetrace.core.skeleton.BodyPart
import com.kinetrace.core.skeleton.HumanSkeleton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** End-to-end reconstruction on landmark captures of real videos (produced by the same MediaPipe models as the app). */
class RealVideoReconstructionTest {
    private val H = HumanSkeleton
    private val names = listOf("openpose.ktcap", "people-detection.ktcap", "face-demographics-walking.ktcap", "warrior.ktcap")

    private fun reconstruct(name: String, params: ReconstructionParams = ReconstructionParams()): MotionClip =
        Pose3DReconstructor(params).reconstruct(Fixtures.capture(name))

    private fun report(name: String, c: MotionClip) {
        val m = c.meta
        val l = c.locomotion!!
        println("[$name] frames=${c.frameCount} fps=${c.fps} tilt=${"%.1f".format(m.cameraTiltDeg)}° fit=${m.floorFromFit} camH=${"%.2f".format(m.cameraPosition.y)} " +
            "slide ${"%.3f".format(m.footSlideBefore)}->${"%.3f".format(m.footSlideAfter)} m/s anomalies=${m.anomaliesCorrected} interp=${m.interpolatedFrames} " +
            "inferred=${"%.2f".format(m.inferredJointRatio)} steps=${l.steps} dist=${"%.2f".format(l.distanceMeters)} segs=${l.segments.map { it.state.name + "(" + it.start + "-" + it.end + ")" }} height=${"%.2f".format(c.skeleton.restHeight())}")
    }

    @Test fun allFixturesReconstructWithoutArtifacts() {
        for (name in names) {
            val c = reconstruct(name)
            report(name, c)
            // numerically valid
            assertTrue(c.rotations.all { it.isFinite() } && c.rootPositions.all { it.isFinite() })
            // plausible human proportions
            assertTrue("height ${c.skeleton.restHeight()}", c.skeleton.restHeight() in 1.3..2.1)
            // temporal continuity: 99th percentile of body joint angular speed below 20 rad/s
            val speeds = ArrayList<Double>()
            for (j in 0 until c.jointCount) {
                if (c.skeleton.joints[j].part == BodyPart.FINGER) continue
                val track = Array(c.frameCount) { c.rotation(it, j) }
                speeds.addAll(QuatFilters.angularSpeeds(track, c.fps).drop(1))
            }
            val p99 = Stats.percentile(speeds.toDoubleArray(), 0.99)
            println("[$name] angular speed p99=${"%.2f".format(p99)} rad/s")
            assertTrue("p99 angular speed $p99", p99 < 20.0)
            // no hemisphere flips in stored quaternions
            for (j in 0 until c.jointCount) for (f in 1 until c.frameCount) {
                assertTrue(c.rotation(f, j).dot(c.rotation(f - 1, j)) > 0.0 || Quat.angleBetween(c.rotation(f, j), c.rotation(f - 1, j)) < 1.0)
            }
            // feet rest on the estimated floor
            val tracks = FootContactDetector.footTracks(c)
            val confident = (0 until c.frameCount).filter { f -> c.confidence(f, H.L_FOOT) > 0.6f && c.confidence(f, H.R_FOOT) > 0.6f }
            val lows = confident.map { f -> minOf(tracks.toe[0][f].y, tracks.toe[1][f].y, tracks.ankle[0][f].y - 0.05, tracks.ankle[1][f].y - 0.05) }.toDoubleArray()
            if (lows.isEmpty()) continue
            val floorLevel = Stats.percentile(lows, 0.1)
            println("[$name] lowest foot point p10=${"%.3f".format(floorLevel)} m")
            assertTrue("feet near floor: $floorLevel", floorLevel in -0.10..0.10)
        }
    }

    @Test fun footLockingReducesSliding() {
        for (name in listOf("people-detection.ktcap", "face-demographics-walking.ktcap", "openpose.ktcap")) {
            val c = reconstruct(name)
            val m = c.meta
            if (m.footSlideBefore > 0) {
                assertTrue("[$name] slide ${m.footSlideBefore} -> ${m.footSlideAfter}", m.footSlideAfter < m.footSlideBefore * 0.5)
            }
            assertTrue((0 until c.frameCount).any { c.contact(it, true) || c.contact(it, false) })
        }
    }

    @Test fun highCameraTiltIsDetected() {
        // people-detection.mp4 is filmed from a camera mounted high and pointing down
        val c = reconstruct("people-detection.ktcap")
        println("people-detection: tilt=${c.meta.cameraTiltDeg} camH=${c.meta.cameraPosition.y}")
        assertTrue("tilt ${c.meta.cameraTiltDeg}", c.meta.cameraTiltDeg > 8.0)
        assertTrue("camera height ${c.meta.cameraPosition.y}", c.meta.cameraPosition.y > 1.2)
    }

    @Test fun warriorPoseAnglesAreAnatomicallyCorrect() {
        val c = reconstruct("warrior.ktcap")
        val (p, _) = c.pose(c.frameCount / 2)
        fun ang(a: Int, b: Int, cc: Int) = Math.toDegrees(kotlin.math.acos(((p[a] - p[b]).normalized() dot (p[cc] - p[b]).normalized()).coerceIn(-1.0, 1.0)))
        val kneeL = ang(H.L_UPLEG, H.L_LEG, H.L_FOOT)
        val kneeR = ang(H.R_UPLEG, H.R_LEG, H.R_FOOT)
        val elbowL = ang(H.L_ARM, H.L_FOREARM, H.L_HAND)
        val elbowR = ang(H.R_ARM, H.R_FOREARM, H.R_HAND)
        val upperL = (p[H.L_FOREARM] - p[H.L_ARM]).normalized()
        val upperR = (p[H.R_FOREARM] - p[H.R_ARM]).normalized()
        println("warrior: knees L=${"%.0f".format(kneeL)} R=${"%.0f".format(kneeR)} elbows L=${"%.0f".format(elbowL)} R=${"%.0f".format(elbowR)} upperArmY L=${"%.2f".format(upperL.y)} R=${"%.2f".format(upperR.y)}")
        // one knee deeply bent (front leg), the other nearly straight (back leg)
        assertTrue(minOf(kneeL, kneeR) < 135 && maxOf(kneeL, kneeR) > 150)
        // arms stretched and horizontal
        assertTrue(elbowL > 150 && elbowR > 150)
        assertTrue(kotlin.math.abs(upperL.y) < 0.35 && kotlin.math.abs(upperR.y) < 0.35)
        // arms point in opposite directions
        assertTrue((upperL dot upperR) < -0.7)
        // static image -> nearly static reconstruction
        val r0 = c.root(5); val r1 = c.root(c.frameCount - 5)
        assertEquals(0.0, (r1 - r0).length(), 0.05)
    }

    @Test fun veryShortClipStandsOnTheFloor() {
        val cap = Fixtures.capture("warrior.ktcap")
        val short = com.kinetrace.core.capture.CaptureData(cap.header, cap.frames.take(2))
        val c = Pose3DReconstructor().reconstruct(short)
        val t = FootContactDetector.footTracks(c)
        val low = minOf(t.toe[0][0].y, t.toe[1][0].y)
        assertTrue("lowest toe $low", low in -0.05..0.08)
    }

    @Test fun inPlaceModeRemovesTranslation() {
        val c = reconstruct("face-demographics-walking.ktcap", ReconstructionParams(rootMotion = false))
        for (f in 0 until c.frameCount) { assertEquals(0.0, c.root(f).x, 1e-6); assertEquals(0.0, c.root(f).z, 1e-6) }
    }
}
