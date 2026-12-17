package com.kinetrace.core

import com.kinetrace.core.capture.CaptureData
import com.kinetrace.core.capture.CaptureFrame
import com.kinetrace.core.capture.CaptureHeader
import com.kinetrace.core.capture.CaptureIO
import com.kinetrace.core.capture.PoseLm
import com.kinetrace.core.capture.PoseObservation
import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Vec3
import com.kinetrace.core.motion.MotionClip
import com.kinetrace.core.reconstruction.BodyProportions
import com.kinetrace.core.skeleton.HumanSkeleton
import com.kinetrace.core.skeleton.Skeleton
import java.util.Random
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.tan

object Fixtures {
    fun capture(name: String): CaptureData =
        Fixtures::class.java.getResourceAsStream("/fixtures/$name")!!.use { CaptureIO.read(it) }

    fun text(name: String): String = Fixtures::class.java.getResourceAsStream("/fixtures/$name")!!.bufferedReader().readText()
}

/**
 * Ground-truth generator: animates a known skeleton, renders MediaPipe-format landmarks through a known
 * pinhole camera. Lets tests measure reconstruction error exactly (the neural network is not involved).
 */
class SyntheticScene(
    val fps: Double = 30.0,
    val seconds: Double = 4.0,
    val cameraHeight: Double = 1.6,
    val cameraDistance: Double = 4.0,
    val cameraPitchDeg: Double = -15.0,
    val fovDeg: Double = 69.0,
    val width: Int = 960,
    val height: Int = 540,
    val worldNoise: Double = 0.0,
    val pixelNoise: Double = 0.0,
    val seed: Long = 7,
    /** amplitude (m) of the path's motion in depth; 0 = straight line across the view */
    val depthAmplitude: Double = 0.8,
    /** Dancing in place: both feet stay planted, the hips sway sideways (no walking). */
    val inPlace: Boolean = false
) {
    val proportions = BodyProportions(
        torso = 0.50, shoulderWidth = 0.36, hipWidth = 0.20, upperArm = 0.29, forearm = 0.26,
        thigh = 0.43, shin = 0.42, neck = 0.16, footLocal = Vec3(0.0, -0.06, 0.13),
        handLocal = BodyProportions.HAND_TEMPLATE.map { it * (0.36 * 0.26 / BodyProportions.HAND_TEMPLATE[9].length()) }.toTypedArray(),
        handsMeasured = true
    )
    val skeleton: Skeleton = proportions.buildSkeleton()
    val frames = (fps * seconds).toInt()
    val cameraPos = Vec3(0.0, cameraHeight, cameraDistance)
    /** camera (Y-up camera axes) -> world */
    val cameraRot: Quat = Quat.axisAngle(Vec3.UNIT_X, Math.toRadians(cameraPitchDeg))
    val gtClip: MotionClip = MotionClip(skeleton, fps, frames)

    private fun pathPos(t: Double) = if (inPlace) Vec3(0.0, 0.0, 0.3) else Vec3(-1.2 + 0.7 * t, 0.0, depthAmplitude * sin(0.8 * t))
    private fun heading(t: Double): Double {
        val d = pathPos(t + 0.01) - pathPos(t - 0.01)
        return kotlin.math.atan2(d.x, d.z) // yaw so that +Z (character forward) aligns with the path
    }

    /** Footstep-based procedural gait: stance feet are planted, swing feet follow an arc (ground truth contacts). */
    fun footTarget(t: Double, left: Boolean, ankleHeight: Double): Pair<Vec3, Boolean> {
        val period = 1.1
        val stance = 0.62
        val offset = if (left) 0.0 else 0.5
        val cycle = t / period + offset
        val k = kotlin.math.floor(cycle)
        val ph = cycle - k
        fun print(stepIndex: Double): Vec3 {
            val tm = (stepIndex - offset + stance / 2) * period
            val p = pathPos(tm)
            val yaw = heading(tm)
            val lateral = Vec3(kotlin.math.cos(yaw), 0.0, -kotlin.math.sin(yaw)) * (if (left) 0.1 else -0.1)
            return Vec3(p.x + lateral.x, ankleHeight, p.z + lateral.z)
        }
        if (inPlace) return print(0.0) to true
        return if (ph < stance) print(k) to true else {
            val u = (ph - stance) / (1 - stance)
            val s = u * u * (3 - 2 * u)
            val a = print(k); val b = print(k + 1)
            Vec3(a.x + (b.x - a.x) * s, ankleHeight + 0.09 * sin(PI * u), a.z + (b.z - a.z) * s) to false
        }
    }

    val gtContacts = Array(2) { BooleanArray(frames) }

    init {
        val H = HumanSkeleton
        val ankleH = kotlin.math.abs(skeleton.restOffsets[H.L_TOE].y) + 0.0
        for (f in 0 until frames) {
            val t = f / fps
            val ph = 2 * PI * t / 1.1
            val p = pathPos(t)
            val hipY = skeleton.restOffsets[H.HIPS].y - 0.04 + 0.015 * sin(2 * ph)
            // dancing in place: hips sway sideways and dip, the feet stay where they are
            val sway = if (inPlace) 0.06 * sin(1.7 * t) else 0.0
            gtClip.setRoot(f, Vec3(p.x + sway, hipY - (if (inPlace) 0.02 * (1 - kotlin.math.cos(3.4 * t)) else 0.0), p.z))
            val yaw = Quat.axisAngle(Vec3.UNIT_Y, heading(t))
            gtClip.setRotation(f, H.HIPS, yaw * Quat.axisAngle(Vec3.UNIT_X, Math.toRadians(4.0)))
            gtClip.setRotation(f, H.SPINE1, Quat.axisAngle(Vec3.UNIT_Y, Math.toRadians(8 * sin(ph))))
            gtClip.setRotation(f, H.NECK, Quat.axisAngle(Vec3.UNIT_X, Math.toRadians(6.0)))
            gtClip.setRotation(f, H.HEAD, Quat.axisAngle(Vec3.UNIT_Y, Math.toRadians(20 * sin(0.7 * t))))
            for (left in listOf(true, false)) {
                val s = if (left) 1.0 else -1.0
                val pp = if (left) ph else ph + PI
                gtClip.setRotation(f, H.upLeg(left), Quat.axisAngle(Vec3.UNIT_X, Math.toRadians(-10.0)))
                gtClip.setRotation(f, H.leg(left), Quat.axisAngle(Vec3.UNIT_X, Math.toRadians(15.0)))
                val down = Quat.axisAngle(Vec3.UNIT_Z, -s * Math.toRadians(75.0))
                val swing = Quat.axisAngle(Vec3.UNIT_X, Math.toRadians(-25 * sin(pp + PI)))
                gtClip.setRotation(f, H.arm(left), swing * down)
                gtClip.setRotation(f, H.foreArm(left), Quat.axisAngle(Vec3.UNIT_Y, s * Math.toRadians(-30 - 15 * sin(pp))))
                gtClip.setRotation(f, H.hand(left), Quat.axisAngle(Vec3.UNIT_X, Math.toRadians(15 * sin(ph))))
                val si = if (left) 0 else 1
                for (fi in 1 until 5) for (k in 0 until 3) {
                    gtClip.setRotation(f, H.FINGERS[si][fi][k], Quat.axisAngle(Vec3.UNIT_Z, -s * Math.toRadians(25.0 + 10 * k)))
                }
            }
            // leg IK to footsteps
            for (left in listOf(true, false)) {
                val (target, contact) = footTarget(t, left, ankleH)
                gtContacts[if (left) 0 else 1][f] = contact
                val (pos, rot) = gtClip.pose(f)
                val a = H.upLeg(left); val b = H.leg(left); val c = H.foot(left)
                val fwd = yaw.rotate(Vec3.UNIT_Z)
                val sol = com.kinetrace.core.ik.TwoBoneIK.solve(pos[a], pos[b], pos[c], rot[a], rot[b], target, pole = pos[b] + fwd)
                gtClip.setRotation(f, a, rot[H.HIPS].conjugate() * sol.rootRotation)
                gtClip.setRotation(f, b, sol.rootRotation.conjugate() * sol.midRotation)
                val footGlobal = if (contact) yaw else yaw * Quat.axisAngle(Vec3.UNIT_X, Math.toRadians(15.0))
                gtClip.setRotation(f, c, sol.midRotation.conjugate() * footGlobal)
            }
        }
    }

    /** GT global positions per frame. */
    fun positions(f: Int): Array<Vec3> = gtClip.pose(f).first

    fun landmarks(f: Int): Array<Vec3> {
        val H = HumanSkeleton
        val (pos, rot) = gtClip.pose(f)
        val lm = Array(PoseLm.COUNT) { Vec3.ZERO }
        val head = pos[H.HEAD]; val hr = rot[H.HEAD]
        lm[PoseLm.NOSE] = head + hr.rotate(Vec3(0.0, 0.0, 0.10))
        lm[PoseLm.LEFT_EAR] = head + hr.rotate(Vec3(0.075, 0.0, 0.0))
        lm[PoseLm.RIGHT_EAR] = head + hr.rotate(Vec3(-0.075, 0.0, 0.0))
        for ((i, x) in listOf(PoseLm.LEFT_EYE_INNER to 0.015, PoseLm.LEFT_EYE to 0.03, PoseLm.LEFT_EYE_OUTER to 0.045,
            PoseLm.RIGHT_EYE_INNER to -0.015, PoseLm.RIGHT_EYE to -0.03, PoseLm.RIGHT_EYE_OUTER to -0.045)) lm[i] = head + hr.rotate(Vec3(x, 0.03, 0.085))
        lm[PoseLm.MOUTH_LEFT] = head + hr.rotate(Vec3(0.025, -0.04, 0.085))
        lm[PoseLm.MOUTH_RIGHT] = head + hr.rotate(Vec3(-0.025, -0.04, 0.085))
        for (left in listOf(true, false)) {
            val si = if (left) 0 else 1
            fun l(a: Int, b: Int) = if (left) a else b
            lm[l(PoseLm.LEFT_SHOULDER, PoseLm.RIGHT_SHOULDER)] = pos[H.arm(left)]
            lm[l(PoseLm.LEFT_ELBOW, PoseLm.RIGHT_ELBOW)] = pos[H.foreArm(left)]
            lm[l(PoseLm.LEFT_WRIST, PoseLm.RIGHT_WRIST)] = pos[H.hand(left)]
            lm[l(PoseLm.LEFT_INDEX, PoseLm.RIGHT_INDEX)] = pos[H.FINGERS[si][1][0]]
            lm[l(PoseLm.LEFT_PINKY, PoseLm.RIGHT_PINKY)] = pos[H.FINGERS[si][4][0]]
            lm[l(PoseLm.LEFT_THUMB, PoseLm.RIGHT_THUMB)] = pos[H.FINGERS[si][0][1]]
            lm[l(PoseLm.LEFT_HIP, PoseLm.RIGHT_HIP)] = pos[H.upLeg(left)]
            lm[l(PoseLm.LEFT_KNEE, PoseLm.RIGHT_KNEE)] = pos[H.leg(left)]
            lm[l(PoseLm.LEFT_ANKLE, PoseLm.RIGHT_ANKLE)] = pos[H.foot(left)]
            lm[l(PoseLm.LEFT_HEEL, PoseLm.RIGHT_HEEL)] = pos[H.foot(left)] + rot[H.foot(left)].rotate(Vec3(0.0, -0.05, -0.05))
            lm[l(PoseLm.LEFT_FOOT_INDEX, PoseLm.RIGHT_FOOT_INDEX)] = pos[H.toe(left)]
        }
        return lm
    }

    fun capture(): CaptureData {
        val rnd = Random(seed)
        val f = (maxOf(width, height) / 2.0) / tan(Math.toRadians(fovDeg) / 2)
        val list = ArrayList<CaptureFrame>()
        for (fr in 0 until frames) {
            val lm = landmarks(fr)
            val hip = Vec3.mid(lm[PoseLm.LEFT_HIP], lm[PoseLm.RIGHT_HIP])
            val camInv = cameraRot.conjugate()
            val image = FloatArray(PoseLm.COUNT * 5)
            val world = FloatArray(PoseLm.COUNT * 3)
            for (i in 0 until PoseLm.COUNT) {
                val c = camInv.rotate(lm[i] - cameraPos) // Y-up camera space
                val X = c.x; val Y = -c.y; val Z = -c.z     // MediaPipe camera axes
                val u = width / 2.0 + f * X / Z + rnd.nextGaussian() * pixelNoise
                val v = height / 2.0 + f * Y / Z + rnd.nextGaussian() * pixelNoise
                image[i * 5] = (u / width).toFloat(); image[i * 5 + 1] = (v / height).toFloat()
                image[i * 5 + 2] = 0f; image[i * 5 + 3] = 0.99f; image[i * 5 + 4] = 0.99f
                val w = camInv.rotate(lm[i] - hip)
                world[i * 3] = (w.x + rnd.nextGaussian() * worldNoise).toFloat()
                world[i * 3 + 1] = (-w.y + rnd.nextGaussian() * worldNoise).toFloat()
                world[i * 3 + 2] = (-w.z + rnd.nextGaussian() * worldNoise).toFloat()
            }
            list.add(CaptureFrame((fr * 1e6 / fps).toLong(), PoseObservation(image, world), null, null))
        }
        return CaptureData(CaptureHeader(width, height, fps, fps, "synthetic", "none", "synthetic"), list)
    }
}
