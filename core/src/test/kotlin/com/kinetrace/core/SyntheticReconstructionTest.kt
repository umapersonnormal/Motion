package com.kinetrace.core

import com.kinetrace.core.math.Stats
import com.kinetrace.core.math.Vec3
import com.kinetrace.core.reconstruction.Pose3DReconstructor
import com.kinetrace.core.reconstruction.ReconstructionParams
import com.kinetrace.core.skeleton.HumanSkeleton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Accuracy of the geometric reconstruction (depth from perspective, floor/tilt estimation, skeleton
 * fitting, rotation solving) against exact ground truth.
 */
class SyntheticReconstructionTest {
    private val H = HumanSkeleton
    private val bodyJoints = listOf(H.HIPS, H.SPINE2, H.NECK, H.HEAD, H.L_ARM, H.L_FOREARM, H.L_HAND, H.R_ARM, H.R_FOREARM, H.R_HAND,
        H.L_UPLEG, H.L_LEG, H.L_FOOT, H.R_UPLEG, H.R_LEG, H.R_FOOT)

    private data class Errors(val mpjpe: Double, val rootRelMpjpe: Double, val tilt: Double, val camHeight: Double)

    private fun evaluate(scene: SyntheticScene, params: ReconstructionParams): Errors {
        val clip = Pose3DReconstructor(params).reconstruct(scene.capture())
        assertEquals(scene.frames, clip.frameCount)
        // Express GT in the reconstruction's world: camera at (0, h, 0) looking down -Z with no yaw.
        val camInv = scene.cameraRot.conjugate()
        val tiltRot = com.kinetrace.core.math.Quat.axisAngle(Vec3.UNIT_X, Math.toRadians(scene.cameraPitchDeg))
        var errAbs = 0.0; var errRel = 0.0; var cnt = 0
        for (f in 0 until scene.frames) {
            val gt = scene.positions(f)
            val rec = clip.pose(f).first
            val gtHip = gt[H.HIPS]; val recHip = rec[H.HIPS]
            for (j in bodyJoints) {
                // GT world -> camera -> world without camera yaw/position (gravity aligned)
                val g = tiltRot.rotate(camInv.rotate(gt[j] - scene.cameraPos)) + Vec3(0.0, scene.cameraHeight, 0.0)
                errAbs += (g - rec[j]).length()
                val gRel = tiltRot.rotate(camInv.rotate(gt[j] - gtHip))
                errRel += (gRel - (rec[j] - recHip)).length()
                cnt++
            }
        }
        return Errors(errAbs / cnt, errRel / cnt, clip.meta.cameraTiltDeg, clip.meta.cameraPosition.y)
    }

    @Test fun exactLandmarksGiveCentimetreAccuracy() {
        val scene = SyntheticScene()
        val e = evaluate(scene, ReconstructionParams(footLocking = false, smoothing = 0.0, rotationSmoothing = 0.0))
        println("synthetic exact: MPJPE abs=${"%.4f".format(e.mpjpe)} m, root-relative=${"%.4f".format(e.rootRelMpjpe)} m, tilt=${"%.2f".format(e.tilt)}°, camH=${"%.3f".format(e.camHeight)}")
        assertTrue("root-relative MPJPE ${e.rootRelMpjpe}", e.rootRelMpjpe < 0.02)
        assertTrue("absolute MPJPE ${e.mpjpe}", e.mpjpe < 0.05)
        assertEquals(15.0, e.tilt, 2.0)
        assertEquals(scene.cameraHeight, e.camHeight, 0.08)
    }

    @Test fun noisyLandmarksStayAccurate() {
        val scene = SyntheticScene(worldNoise = 0.015, pixelNoise = 2.0)
        val e = evaluate(scene, ReconstructionParams(footLocking = false))
        println("synthetic noisy: MPJPE abs=${"%.4f".format(e.mpjpe)} m, root-relative=${"%.4f".format(e.rootRelMpjpe)} m, tilt=${"%.2f".format(e.tilt)}°, camH=${"%.3f".format(e.camHeight)}")
        assertTrue("root-relative MPJPE ${e.rootRelMpjpe}", e.rootRelMpjpe < 0.04)
        assertTrue("absolute MPJPE ${e.mpjpe}", e.mpjpe < 0.10)
        assertEquals(15.0, e.tilt, 4.0)
    }

    @Test fun straightPathUsesPostureForGravity() {
        val scene = SyntheticScene(depthAmplitude = 0.0, worldNoise = 0.01, pixelNoise = 1.0)
        val clip = Pose3DReconstructor(ReconstructionParams(footLocking = false)).reconstruct(scene.capture())
        println("straight path: tilt=${clip.meta.cameraTiltDeg} fromFit=${clip.meta.floorFromFit} notes=${clip.meta.notes}")
        assertTrue(!clip.meta.floorFromFit)
        assertEquals(15.0, clip.meta.cameraTiltDeg, 6.0)
    }

    @Test fun boneLengthsRecovered() {
        val scene = SyntheticScene(worldNoise = 0.01, pixelNoise = 1.0)
        val clip = Pose3DReconstructor().reconstruct(scene.capture())
        val sk = clip.skeleton
        for (j in listOf(H.L_FOREARM, H.L_HAND, H.L_LEG, H.L_FOOT)) {
            assertEquals("bone ${sk.name(j)}", scene.skeleton.restOffsets[j].length(), sk.restOffsets[j].length(), 0.02)
        }
        // bone lengths are constant across frames by construction of FK
        val lens = (0 until clip.frameCount).map { val p = clip.pose(it).first; p[H.L_LEG].distanceTo(p[H.L_FOOT]) }
        assertTrue(lens.max() - lens.min() < 1e-4)
    }

    @Test fun kneeFlexionCurveMatchesGroundTruth() {
        val scene = SyntheticScene(worldNoise = 0.01, pixelNoise = 1.0)
        val clip = Pose3DReconstructor(ReconstructionParams(footLocking = false)).reconstruct(scene.capture())
        fun kneeAngle(p: Array<Vec3>, left: Boolean): Double {
            val a = p[H.upLeg(left)]; val b = p[H.leg(left)]; val c = p[H.foot(left)]
            return Math.toDegrees(kotlin.math.acos(((a - b).normalized() dot (c - b).normalized()).coerceIn(-1.0, 1.0)))
        }
        val gt = DoubleArray(scene.frames) { kneeAngle(scene.positions(it), true) }
        val rc = DoubleArray(scene.frames) { kneeAngle(clip.pose(it).first, true) }
        val rmse = Stats.rms(DoubleArray(scene.frames) { gt[it] - rc[it] })
        println("knee angle RMSE = ${"%.2f".format(rmse)}°")
        assertTrue("knee RMSE $rmse", rmse < 5.0)
    }
}
