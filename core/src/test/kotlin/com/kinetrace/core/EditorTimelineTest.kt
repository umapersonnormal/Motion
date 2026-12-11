package com.kinetrace.core

import com.kinetrace.core.editor.Effector
import com.kinetrace.core.editor.MotionEditor
import com.kinetrace.core.filtering.QuatFilters
import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Vec3
import com.kinetrace.core.motion.MotionClip
import com.kinetrace.core.reconstruction.Pose3DReconstructor
import com.kinetrace.core.skeleton.HumanSkeleton
import com.kinetrace.core.timeline.AnimationTimeline
import com.kinetrace.core.timeline.KeyPoseExtractor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class EditorTimelineTest {
    private val H = HumanSkeleton
    private fun clip(): MotionClip = Pose3DReconstructor().reconstruct(Fixtures.capture("face-demographics-walking.ktcap"))

    @Test fun rotateJointWithFalloffAndUndoRedo() {
        val c = clip(); val ed = MotionEditor(c)
        val before = c.copy()
        val delta = Quat.axisAngle(Vec3.UNIT_X, Math.toRadians(30.0))
        ed.rotateJoint(100, H.L_FOREARM, delta, 5)
        fun moved(f: Int) = Quat.angleBetween(before.rotation(f, H.L_FOREARM), c.rotation(f, H.L_FOREARM))
        assertEquals(30.0, Math.toDegrees(moved(100)), 0.1)
        // falloff: neighbour moves less, outside window untouched
        assertTrue(moved(103) > 0.01 && moved(103) < Math.toRadians(30.0))
        assertEquals(0.0, moved(110), 1e-6)
        assertEquals(1, ed.keys.size)
        assertTrue(ed.undo())
        assertArrayEquals(before.rotations, c.rotations, 0f)
        assertTrue(ed.keys.isEmpty())
        assertTrue(ed.redo())
        assertEquals(1, ed.keys.size)
        assertFalse(c.rotations.contentEquals(before.rotations))
    }

    @Test fun ikMoveReachesTarget() {
        val c = clip(); val ed = MotionEditor(c)
        val f = 120
        val handBefore = c.pose(f).first[H.R_HAND]
        val delta = Vec3(0.0, 0.10, 0.05)
        val reached = ed.moveEffector(f, Effector.RIGHT_HAND, delta, 3)
        assertTrue(reached)
        val handAfter = c.pose(f).first[H.R_HAND]
        assertEquals(0.0, (handAfter - (handBefore + delta)).length(), 1e-3)
        // global hand orientation preserved
        val foot0 = c.pose(f).first[H.L_FOOT]
        ed.moveEffector(f, Effector.LEFT_FOOT, Vec3(0.05, 0.0, 0.0), 0)
        assertEquals(0.0, (c.pose(f).first[H.L_FOOT] - foot0 - Vec3(0.05, 0.0, 0.0)).length(), 1e-3)
    }

    @Test fun smoothingAndJitterRemovalReduceHighFrequency() {
        val c = clip()
        val rnd = Random(4)
        // inject tremor into the right forearm
        for (f in 0 until c.frameCount) c.setRotation(f, H.R_FOREARM, c.rotation(f, H.R_FOREARM) * Quat.fromRotationVector(Vec3(rnd.nextGaussian(), rnd.nextGaussian(), rnd.nextGaussian()) * 0.05))
        fun roughness(cl: MotionClip): Double {
            val t = Array(cl.frameCount) { cl.rotation(it, H.R_FOREARM) }
            var s = 0.0
            for (i in 1 until t.size - 1) s += Quat.angleBetween(Quat.slerp(t[i - 1], t[i + 1], 0.5), t[i])
            return s / t.size
        }
        val r0 = roughness(c)
        val ed = MotionEditor(c)
        ed.removeJitter(0, c.frameCount - 1, 0.7, listOf(H.R_FOREARM))
        val r1 = roughness(c)
        ed.smooth(0, c.frameCount - 1, 0.5, listOf(H.R_FOREARM))
        val r2 = roughness(c)
        println("roughness: raw=$r0 dejitter=$r1 smooth=$r2")
        assertTrue(r1 < r0 * 0.6); assertTrue(r2 < r1)
    }

    @Test fun anomalyFixerRemovesFlips() {
        val c = clip(); val ed = MotionEditor(c)
        val orig = c.rotation(200, H.L_UPLEG)
        c.setRotation(200, H.L_UPLEG, orig * Quat.axisAngle(Vec3.UNIT_Y, Math.PI * 0.9))
        c.setRotation(201, H.L_UPLEG, c.rotation(201, H.L_UPLEG) * Quat.axisAngle(Vec3.UNIT_Y, Math.PI * 0.9))
        val fixed = ed.fixAnomalies(0, c.frameCount - 1)
        assertTrue(fixed >= 2)
        assertTrue(Quat.angleBetween(c.rotation(200, H.L_UPLEG), orig) < 0.3)
        val sp = QuatFilters.angularSpeeds(Array(c.frameCount) { c.rotation(it, H.L_UPLEG) }, c.fps)
        assertTrue(sp.max() < 20.0)
    }

    @Test fun interpolateAndRevert() {
        val c = clip(); val ed = MotionEditor(c)
        val orig = c.copy()
        ed.interpolateRange(50, 60)
        val mid = Quat.slerp(orig.rotation(50, H.L_ARM), orig.rotation(60, H.L_ARM), 0.5)
        assertTrue(Quat.angleBetween(c.rotation(55, H.L_ARM), mid) < 2e-3)
        ed.revertRange(40, 70)
        assertArrayEquals(orig.rotations, c.rotations, 0f)
        ed.relockFeet()
        assertTrue(ed.canUndo)
    }

    @Test fun timelinePlaybackLoopSpeedAndStepping() {
        val t = AnimationTimeline(100, 25.0)
        assertEquals(0, t.frame)
        t.togglePlay(); t.speed = 2.0
        t.advance(1.0)
        assertEquals(50, t.frame)
        t.advance(1.0) // 50 + 50 = 100 -> loops
        assertTrue(t.frame < 10)
        t.step(5); assertFalse(t.playing)
        t.looping = false; t.seek(98); t.playing = true; t.speed = 1.0
        t.advance(1.0); assertEquals(99, t.frame); assertFalse(t.playing)
        t.setRange(20, 40); assertEquals(20, t.frame)
        t.playing = true; t.looping = true; t.advance(1.0)
        assertTrue(t.frame in 20..40)
    }

    @Test fun samplingInterpolatesBetweenFrames() {
        val c = clip()
        val rot = Array(c.jointCount) { Quat.IDENTITY }
        val root = AnimationTimeline.sample(c, 10.5, rot)
        assertEquals(0.0, (root - c.root(10).lerp(c.root(11), 0.5)).length(), 1e-6)
        assertTrue(Quat.angleBetween(rot[H.L_LEG], Quat.slerp(c.rotation(10, H.L_LEG), c.rotation(11, H.L_LEG), 0.5)) < 1e-6)
    }

    @Test fun keyPosesSpanClip() {
        val c = clip()
        val k = KeyPoseExtractor.extract(c)
        assertEquals(0, k.first()); assertEquals(c.frameCount - 1, k.last())
        assertTrue(k.size >= 5)
        assertTrue(k.zipWithNext().all { (a, b) -> b > a })
    }
}

class SubClipTest {
    @org.junit.Test fun subClipCopiesRange() {
        val c = Pose3DReconstructor().reconstruct(Fixtures.capture("warrior.ktcap"))
        val s = c.subClip(10, 29)
        org.junit.Assert.assertEquals(20, s.frameCount)
        org.junit.Assert.assertEquals(c.root(10), s.root(0))
        org.junit.Assert.assertEquals(c.rotation(29, 5), s.rotation(19, 5))
        org.junit.Assert.assertEquals(c.sourceTimesUs[10], s.sourceTimesUs[0])
    }
}
