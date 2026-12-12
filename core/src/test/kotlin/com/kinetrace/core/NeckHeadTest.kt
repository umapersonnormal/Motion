package com.kinetrace.core

import com.kinetrace.core.capture.PoseLm
import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Vec3
import com.kinetrace.core.reconstruction.JointSolver
import com.kinetrace.core.skeleton.HumanSkeleton as H
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Neck and head from the face landmarks. Monocular estimators get the depth of the face relative to the
 * shoulders wrong far more than the layout of the face itself; the neck must therefore follow the head's
 * orientation, not the position of the ears, or the head ends up pushed forward.
 */
class NeckHeadTest {
    private fun solve(scene: SyntheticScene, lm: Array<Vec3>): Pair<Array<Vec3>, Array<Quat>> {
        val n = H.count
        val g = Array(n) { Quat.IDENTITY }; val p = Array(n) { Vec3.ZERO }
        JointSolver(scene.skeleton, scene.fps).solve(lm, arrayOf(null, null), 0, scene.fps, g, p)
        return p to g
    }

    private fun pose(neckPitchDeg: Double, headPitchDeg: Double): SyntheticScene {
        val s = SyntheticScene()
        s.gtClip.setRotation(0, H.NECK, Quat.axisAngle(Vec3.UNIT_X, Math.toRadians(neckPitchDeg)))
        s.gtClip.setRotation(0, H.HEAD, Quat.axisAngle(Vec3.UNIT_X, Math.toRadians(headPitchDeg)))
        return s
    }

    @Test fun lookingDownIsFollowed() {
        val s = pose(30.0, 15.0)                    // real cervical flexion: head pitched 45° down
        val (gp, gr) = s.gtClip.pose(0)
        val (p, r) = solve(s, s.landmarks(0))
        val posErr = (p[H.HEAD] - gp[H.HEAD]).length()
        val rotErr = Math.toDegrees(Quat.angleBetween(r[H.HEAD], gr[H.HEAD]))
        println("looking down: head position error %.1f cm, head orientation error %.1f°".format(posErr * 100, rotErr))
        assertTrue(posErr < 0.02); assertTrue(rotErr < 2.0)
    }

    @Test fun faceDepthBiasDoesNotPushTheHeadForward() {
        val s = pose(0.0, 0.0)                      // upright
        val (gp, gr) = s.gtClip.pose(0)
        val lm = s.landmarks(0)
        // the estimator places the whole face 8 cm too far forward relative to the shoulders
        val fwd = gr[H.HIPS].rotate(Vec3.UNIT_Z) * 0.08
        for (i in 0..10) lm[i] = lm[i] + fwd       // nose, eyes, ears, mouth
        val (p, r) = solve(s, lm)
        val posErr = (p[H.HEAD] - gp[H.HEAD]).length()
        val neckTilt = Math.toDegrees(Quat.angleBetween(r[H.NECK], r[H.SPINE2]))
        // what aiming the neck at the ears (the previous method) would give
        val earMid = Vec3.mid(lm[PoseLm.LEFT_EAR], lm[PoseLm.RIGHT_EAR])
        val old = Math.toDegrees(kotlin.math.acos(((earMid - p[H.NECK]).normalized() dot r[H.SPINE2].rotate(Vec3.UNIT_Y)).coerceIn(-1.0, 1.0)))
        println("face 8 cm ahead: neck tilt %.1f° (aiming at the ears: %.1f°), head position error %.1f cm".format(neckTilt, old, posErr * 100))
        assertTrue(neckTilt < 2.0); assertTrue(posErr < 0.01)
    }

    /** As in the user's videos: the line between the ears comes out rotated about its middle by ~19°. */
    @Test fun skewedEarLineDoesNotTiltTheHead() {
        val s = pose(0.0, 0.0)                      // upright
        val (_, gr) = s.gtClip.pose(0)
        val lm = s.landmarks(0)
        lm[PoseLm.LEFT_EAR] = lm[PoseLm.LEFT_EAR] + Vec3(0.0, 0.025, 0.0)
        lm[PoseLm.RIGHT_EAR] = lm[PoseLm.RIGHT_EAR] - Vec3(0.0, 0.025, 0.0)
        val (_, r) = solve(s, lm)
        val err = Math.toDegrees(Quat.angleBetween(r[H.HEAD], gr[H.HEAD]))
        val earRoll = Math.toDegrees(kotlin.math.atan2(0.05, 0.15))
        println("ear line rotated %.1f°: head orientation error %.1f°".format(earRoll, err))
        assertTrue(err < 1.0)
    }

    /** As in the user's videos with 1.0.4: the eyes estimated ~3 cm in front of the mouth (depth error). */
    @Test fun eyeDepthErrorDoesNotNodOrTurnTheHead() {
        val s = pose(0.0, 0.0)
        val (_, gr) = s.gtClip.pose(0)
        val lm = s.landmarks(0)
        val fwd = gr[H.HEAD].rotate(Vec3.UNIT_Z) * 0.03
        for (i in listOf(PoseLm.LEFT_EYE_INNER, PoseLm.LEFT_EYE, PoseLm.LEFT_EYE_OUTER, PoseLm.RIGHT_EYE_INNER, PoseLm.RIGHT_EYE, PoseLm.RIGHT_EYE_OUTER)) lm[i] = lm[i] + fwd
        val (_, r) = solve(s, lm)
        val err = Math.toDegrees(Quat.angleBetween(r[H.HEAD], gr[H.HEAD]))
        println("eyes 3 cm too far forward: head orientation error %.1f°".format(err))
        assertTrue(err < 1.0)
    }

    /** Real sideways tilt and turn of the head are still followed. */
    @Test fun realTiltAndTurnAreFollowed() {
        val s = SyntheticScene()
        s.gtClip.setRotation(0, H.HEAD, Quat.axisAngle(Vec3.UNIT_Y, Math.toRadians(35.0)) * Quat.axisAngle(Vec3.UNIT_Z, Math.toRadians(20.0)))
        val (_, gr) = s.gtClip.pose(0)
        val (_, r) = solve(s, s.landmarks(0))
        val err = Math.toDegrees(Quat.angleBetween(r[H.HEAD], gr[H.HEAD]))
        println("head turned 35° and tilted 20°: orientation error %.1f°".format(err))
        assertTrue(err < 1.0)
    }
}
