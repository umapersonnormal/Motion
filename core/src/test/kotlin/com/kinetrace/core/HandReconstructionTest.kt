package com.kinetrace.core

import com.kinetrace.core.analysis.HandAnalysis
import com.kinetrace.core.capture.CaptureData
import com.kinetrace.core.capture.CaptureFrame
import com.kinetrace.core.capture.HandObservation
import com.kinetrace.core.capture.PoseLm
import com.kinetrace.core.capture.PoseObservation
import com.kinetrace.core.reconstruction.Pose3DReconstructor
import com.kinetrace.core.reconstruction.ReconstructionParams
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Finger reconstruction on real MediaPipe hand-landmarker output (photos of a thumbs-up, victory sign,
 * pointing finger and fist). The hand landmarks are attached to a synthetic body, reconstructed through
 * the full pipeline, and the finger flexion of the resulting skeleton is checked against the gesture.
 */
class HandReconstructionTest {
    private val gestures: Map<String, FloatArray> by lazy {
        Fixtures.text("hands.txt").lines().filter { it.isNotBlank() }.associate { line ->
            val p = line.trim().split(" ")
            p[0] to FloatArray(63) { p[3 + it].toFloat() }
        }
    }

    private fun curlsFor(world: FloatArray, left: Boolean): DoubleArray {
        val scene = SyntheticScene(seconds = 1.0)
        val base = scene.capture()
        val frames = base.frames.map { fr ->
            val hand = HandObservation(0.95f, FloatArray(63), world)
            // As in a real video, the body model sees the same hand: align the pose's index/pinky/thumb
            // landmarks with the hand landmarks (both in MediaPipe camera axes).
            val pw = fr.pose!!.world.copyOf()
            val w = if (left) PoseLm.LEFT_WRIST else PoseLm.RIGHT_WRIST
            for ((pl, hl) in listOf((if (left) PoseLm.LEFT_INDEX else PoseLm.RIGHT_INDEX) to 5,
                (if (left) PoseLm.LEFT_PINKY else PoseLm.RIGHT_PINKY) to 17, (if (left) PoseLm.LEFT_THUMB else PoseLm.RIGHT_THUMB) to 2)) {
                for (a in 0 until 3) pw[pl * 3 + a] = pw[w * 3 + a] + world[hl * 3 + a] - world[a]
            }
            val pose = PoseObservation(fr.pose!!.image, pw)
            CaptureFrame(fr.timestampUs, pose, if (left) hand else null, if (left) null else hand)
        }
        val clip = Pose3DReconstructor(ReconstructionParams(footLocking = false)).reconstruct(CaptureData(base.header, frames))
        val f = clip.frameCount / 2
        val (pos, rot) = clip.pose(f)
        return HandAnalysis.fingerCurls(pos, left, clip.skeleton.endSites, rot)
    }

    private fun fmt(c: DoubleArray) = c.joinToString { "%.0f".format(it) }

    @Test fun gesturesProduceExpectedFingerFlexion() {
        assertTrue(gestures.keys.containsAll(listOf("mp_fist", "mp_victory", "mp_pointing_up", "mp_thumb_up")))
        for (left in listOf(false, true)) {
            val fist = curlsFor(gestures.getValue("mp_fist"), left)
            val victory = curlsFor(gestures.getValue("mp_victory"), left)
            val pointing = curlsFor(gestures.getValue("mp_pointing_up"), left)
            val thumb = curlsFor(gestures.getValue("mp_thumb_up"), left)
            println("side=${if (left) "L" else "R"} fist=[${fmt(fist)}] victory=[${fmt(victory)}] pointing=[${fmt(pointing)}] thumbUp=[${fmt(thumb)}]")
            // fist: all four fingers strongly flexed
            for (i in 1..4) assertTrue("fist finger $i ${fist[i]}", fist[i] > 120)
            // victory: index & middle extended, ring & pinky flexed
            assertTrue(victory[1] < 60 && victory[2] < 60)
            assertTrue(victory[3] > 110 && victory[4] > 110)
            // pointing: index extended, others flexed
            assertTrue(pointing[1] < 60)
            for (i in 2..4) assertTrue("pointing finger $i ${pointing[i]}", pointing[i] > 110)
            // thumbs-up: four fingers flexed, thumb much straighter than the fingers
            for (i in 1..4) assertTrue(thumb[i] > 110)
            assertTrue(thumb[0] < 70)
            assertTrue(HandAnalysis.closure(fist) > HandAnalysis.closure(victory))
        }
    }
}
