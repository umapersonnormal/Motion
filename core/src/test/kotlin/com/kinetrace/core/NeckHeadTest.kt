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

    @Test fun hiddenEarDoesNotTiltTheHead() {
        val s = pose(0.0, 0.0)                      // upright
        val (gp, gr) = s.gtClip.pose(0)
        val lm = s.landmarks(0)
        // one ear hidden by hair / the angle: the estimator places it 5 cm too low
        lm[PoseLm.RIGHT_EAR] = lm[PoseLm.RIGHT_EAR] - Vec3(0.0, 0.05, 0.0)
        val (_, r) = solve(s, lm)
        val err = Math.toDegrees(Quat.angleBetween(r[H.HEAD], gr[H.HEAD]))
        val u = gr[H.HEAD].conjugate().rotate(r[H.HEAD].rotate(Vec3.UNIT_Y))
        val roll = Math.toDegrees(kotlin.math.atan2(-u.x, u.y))
        val earRoll = Math.toDegrees(kotlin.math.atan2(0.05, 0.15))
        println("hidden ear 5 cm low: head tilt %.1f° (ears alone would give %.1f°), orientation error %.1f°".format(roll, earRoll, err))
        assertTrue(kotlin.math.abs(roll) < 1.0); assertTrue(err < 5.0)
    }
}
