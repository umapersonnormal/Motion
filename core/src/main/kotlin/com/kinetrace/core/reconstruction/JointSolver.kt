package com.kinetrace.core.reconstruction

import com.kinetrace.core.capture.HandLm
import com.kinetrace.core.capture.PoseLm
import com.kinetrace.core.math.Frames
import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Vec3
import com.kinetrace.core.skeleton.HumanSkeleton
import com.kinetrace.core.skeleton.Skeleton

/**
 * Converts one frame of 3D landmarks into global joint rotations for the fixed-length skeleton.
 * Each joint's rotation is the rotation taking its rest frame (aim direction + secondary axis) to the
 * observed frame, evaluated sequentially down the hierarchy using forward-kinematics positions so the
 * chains stay consistent with the constant bone lengths.
 *
 * Twist that is not observable (straight elbow / knee) falls back to the previous frame's axis.
 */
class JointSolver(private val sk: Skeleton, fps: Double = 30.0) {
    /** Largest twist change accepted per frame (rad); faster changes are treated as estimation flips. */
    private val maxTwistStep = (MAX_TWIST_SPEED / fps).coerceIn(0.15, Math.PI)

    private val H = HumanSkeleton
    private val prevSecondary = HashMap<Int, Vec3>()
    private val restAim = Array(sk.size) { j ->
        val c = sk.childrenOf[j].firstOrNull()
        when {
            c != null -> sk.restOffsets[c].normalized()
            sk.endSites[j] != null -> sk.endSites.getValue(j).normalized()
            else -> Vec3.UNIT_Y
        }
    }

    /** Held finger rotations (local) per side/finger/segment and the frame they were last observed. */
    private val heldFinger = Array(2) { Array(5) { Array(3) { Quat.IDENTITY } } }
    private val lastHandFrame = intArrayOf(-100000, -100000)

    init {
        // Hands aim at the middle finger root, not their first child (the thumb).
        for (left in listOf(true, false)) {
            val si = if (left) 0 else 1
            restAim[H.hand(left)] = sk.restOffsets[H.FINGERS[si][2][0]].normalized()
        }
    }

    private fun smoothstep(e0: Double, e1: Double, x: Double): Double {
        val t = ((x - e0) / (e1 - e0)).coerceIn(0.0, 1.0)
        return t * t * (3 - 2 * t)
    }

    private fun rbf(j: Int, restSecondary: Vec3, aim: Vec3, secondary: Vec3): Quat =
        frameRot(j, restAim[j], restSecondary, aim, secondary)

    /**
     * Rotation mapping (restPrimary, restSecondary) to (primary, secondary), with the twist around the
     * primary axis rate-limited against the previous frame (anatomical limit on segment roll speed).
     */
    private fun frameRot(key: Int, restPrimary: Vec3, restSecondary: Vec3, primary: Vec3, secondary: Vec3): Quat {
        val aimN = primary.normalized()
        var sec = secondary.rejectFrom(aimN)
        val prev = prevSecondary[key]?.rejectFrom(aimN)
        if (sec.lengthSq() < 1e-10) sec = prev ?: restSecondary.rejectFrom(aimN)
        var secN = sec.normalized(restSecondary)
        if (prev != null && prev.lengthSq() > 1e-10) {
            val p = prev.normalized()
            val ang = kotlin.math.atan2(((p cross secN) dot aimN), (p dot secN))
            if (kotlin.math.abs(ang) > maxTwistStep) {
                secN = Quat.axisAngle(aimN, kotlin.math.sign(ang) * maxTwistStep).rotate(p)
            }
        }
        prevSecondary[key] = secN
        return Frames.rotationBetweenFrames(restPrimary, restSecondary, aimN, secN)
    }

    /** Head orientation from the face landmarks (rest: Y up, X to the character's left, Z forward). */
    internal fun headRotation(b: Array<Vec3>): Quat = headFrame(b, this::frameRot)

    companion object {
        fun faceUp(b: Array<Vec3>): Vec3 =
            Vec3.mid(b[PoseLm.LEFT_EYE], b[PoseLm.RIGHT_EYE]) - Vec3.mid(b[PoseLm.MOUTH_LEFT], b[PoseLm.MOUTH_RIGHT])

        fun faceForward(b: Array<Vec3>): Vec3 = b[PoseLm.NOSE] - Vec3.mid(b[PoseLm.LEFT_EAR], b[PoseLm.RIGHT_EAR])

        internal fun headFrame(b: Array<Vec3>, frame: (Int, Vec3, Vec3, Vec3, Vec3) -> Quat): Quat =
            frame(KEY_HEAD, Vec3.UNIT_Z, Vec3.UNIT_Y, faceForward(b), faceUp(b))

        const val MAX_TWIST_SPEED = 14.0 // rad/s
        private const val KEY_CHEST = -1
        private const val KEY_HEAD = -2
        /** Share of the head-on-chest rotation taken by the neck (cervical spine); the rest is at the skull base. */
        const val NECK_SHARE = 0.6
    }

    /**
     * @param b 33 body landmarks in world space (Y-up)
     * @param hands per side: 21 hand landmarks relative to the hand wrist (world orientation), or null
     * @param frame frame index (used for holding finger poses through short dropouts)
     * @param fps frame rate
     */
    fun solve(b: Array<Vec3>, hands: Array<Array<Vec3>?>, frame: Int, fps: Double, outGlobal: Array<Quat>, outPos: Array<Vec3>) {
        fun place(j: Int) {
            val p = sk.parent(j)
            outPos[j] = outPos[p] + outGlobal[p].rotate(sk.restOffsets[j])
        }
        val lHip = b[PoseLm.LEFT_HIP]; val rHip = b[PoseLm.RIGHT_HIP]
        val lSh = b[PoseLm.LEFT_SHOULDER]; val rSh = b[PoseLm.RIGHT_SHOULDER]
        val hip = Vec3.mid(lHip, rHip)
        val neckBase = Vec3.mid(lSh, rSh)
        val torsoDir = neckBase - hip

        outPos[H.HIPS] = hip
        outGlobal[H.HIPS] = rbf(H.HIPS, Vec3.UNIT_X, torsoDir, lHip - rHip)
        val chest = frameRot(KEY_CHEST, Vec3.UNIT_Y, Vec3.UNIT_X, torsoDir, lSh - rSh).alignedTo(outGlobal[H.HIPS])
        outGlobal[H.SPINE] = Quat.slerp(outGlobal[H.HIPS], chest, 1.0 / 3.0); place(H.SPINE)
        outGlobal[H.SPINE1] = Quat.slerp(outGlobal[H.HIPS], chest, 2.0 / 3.0); place(H.SPINE1)
        outGlobal[H.SPINE2] = chest; place(H.SPINE2)

        // Head & neck. The head's orientation comes from the face landmarks alone (ears and nose are close
        // together, so their relative layout is reliable). The neck is NOT aimed at the ears: that direction
        // depends on the estimated depth of the face relative to the shoulders, the least reliable part of a
        // monocular estimate, and it pushed the head far forward in some videos. As in the cervical spine,
        // the neck takes a fixed share of the head's rotation relative to the chest.
        //
        // The head's own axes, each from the landmarks that measure it best:
        //  - where the face points (turn and nod): from the middle of the ears to the nose, ~10 cm apart;
        //  - sideways tilt only: the mouth -> eyes axis, perpendicular to that direction. Its depth (how far the
        //    eyes sit in front of the mouth) is poorly estimated and is discarded, so it cannot nod or turn
        //    the head.
        // The line between the ears is not used for the tilt: in real videos it came out rotated about its
        // middle by ~19°, leaning the head to one side; using the mouth -> eyes axis as the whole "up"
        // direction (1.0.4) turned that depth error into a 25° nod and a 40° turn.
        val head = headRotation(b).alignedTo(chest)
        place(H.NECK)
        outGlobal[H.NECK] = Quat.slerp(chest, head, NECK_SHARE)
        place(H.HEAD)
        outGlobal[H.HEAD] = head

        val chestUp = chest.rotate(Vec3.UNIT_Y)
        val chestFwd = chest.rotate(Vec3.UNIT_Z)
        for (left in listOf(true, false)) {
            val si = if (left) 0 else 1
            val sh = if (left) lSh else rSh
            val elbow = b[if (left) PoseLm.LEFT_ELBOW else PoseLm.RIGHT_ELBOW]
            val wrist = b[if (left) PoseLm.LEFT_WRIST else PoseLm.RIGHT_WRIST]
            val pIndex = b[if (left) PoseLm.LEFT_INDEX else PoseLm.RIGHT_INDEX]
            val pPinky = b[if (left) PoseLm.LEFT_PINKY else PoseLm.RIGHT_PINKY]
            val hand = hands[si]

            val jSh = H.shoulder(left); val jArm = H.arm(left); val jFore = H.foreArm(left); val jHand = H.hand(left)
            place(jSh)
            outGlobal[jSh] = rbf(jSh, Vec3.UNIT_Y, sh - outPos[jSh], chestUp)
            place(jArm)
            val upper = elbow - outPos[jArm]
            val fore = wrist - elbow
            val upperN = upper.normalized()
            val bend = fore.rejectFrom(upperN)
            val bendAmt = if (fore.length() > 1e-6) bend.length() / fore.length() else 0.0
            val prev = prevSecondary[jArm]?.rejectFrom(upperN) ?: chestFwd.rejectFrom(upperN)
            var w = smoothstep(0.15, 0.40, bendAmt)
            // The elbow cannot hyper-extend: a bend direction opposite to the previous one is accepted only
            // with strong evidence (clearly flexed elbow); otherwise it is landmark noise.
            if ((bend dot prev) < 0) w *= smoothstep(0.5, 0.8, bendAmt)
            val armSec = bend.normalized(prev.normalized(chestFwd)) * w + prev.normalized(chestFwd) * (1 - w)
            outGlobal[jArm] = rbf(jArm, Vec3.UNIT_Z, upper, armSec)
            place(jFore)

            val across: Vec3
            val handAim: Vec3
            if (hand != null) {
                across = hand[HandLm.INDEX_MCP] - hand[HandLm.PINKY_MCP]
                handAim = hand[HandLm.MIDDLE_MCP] - hand[HandLm.WRIST]
            } else {
                across = pIndex - pPinky
                handAim = Vec3.mid(pIndex, pPinky) - wrist
            }
            outGlobal[jFore] = rbf(jFore, Vec3.UNIT_Z, wrist - outPos[jFore], across)
            place(jHand)
            outGlobal[jHand] = rbf(jHand, Vec3.UNIT_Z, handAim, across)

            // Fingers
            val palmNormal = if (left) handAim cross across else across cross handAim
            for (fi in 0 until 5) {
                val joints = H.FINGERS[si][fi]
                val chain = HandLm.FINGERS[fi]
                for (k in 0 until 3) {
                    val j = joints[k]
                    place(j)
                    val p = sk.parent(j)
                    if (hand != null) {
                        val aim = hand[chain[k + 1]] - hand[chain[k]]
                        outGlobal[j] = rbf(j, Vec3(0.0, -1.0, 0.0), aim, palmNormal)
                        heldFinger[si][fi][k] = outGlobal[p].conjugate() * outGlobal[j]
                    } else {
                        val since = frame - lastHandFrame[si]
                        val hold = 0.5 * fps
                        val t = ((since - hold) / hold).coerceIn(0.0, 1.0)
                        val local = Quat.slerp(heldFinger[si][fi][k], Quat.IDENTITY, t)
                        outGlobal[j] = outGlobal[p] * local
                    }
                }
            }
            if (hand != null) lastHandFrame[si] = frame
        }

        // Legs
        for (left in listOf(true, false)) {
            val knee = b[if (left) PoseLm.LEFT_KNEE else PoseLm.RIGHT_KNEE]
            val ankle = b[if (left) PoseLm.LEFT_ANKLE else PoseLm.RIGHT_ANKLE]
            val heel = b[if (left) PoseLm.LEFT_HEEL else PoseLm.RIGHT_HEEL]
            val toe = b[if (left) PoseLm.LEFT_FOOT_INDEX else PoseLm.RIGHT_FOOT_INDEX]
            val jUp = H.upLeg(left); val jLeg = H.leg(left); val jFoot = H.foot(left); val jToe = H.toe(left)
            place(jUp)
            val thigh = knee - outPos[jUp]
            val thighN = thigh.normalized()
            val shin = ankle - knee
            val back = shin.rejectFrom(thighN)
            val bendAmt = if (shin.length() > 1e-6) back.length() / shin.length() else 0.0
            val footFwd = (toe - heel).rejectFrom(thighN)
            var w = smoothstep(0.15, 0.40, bendAmt)
            val prevLeg = prevSecondary[jUp]
            // the knee only flexes backwards: reject sudden reversals of the bend direction at small flexion
            if (prevLeg != null && ((-back) dot prevLeg) < 0) w *= smoothstep(0.5, 0.8, bendAmt)
            val fallback = if (footFwd.lengthSq() > 1e-8) footFwd.normalized() else (prevSecondary[jUp] ?: Vec3.UNIT_Z)
            val legSec = (-back).normalized(fallback) * w + fallback * (1 - w)
            outGlobal[jUp] = rbf(jUp, Vec3.UNIT_Z, thigh, legSec)
            place(jLeg)
            outGlobal[jLeg] = rbf(jLeg, Vec3.UNIT_Z, ankle - outPos[jLeg], toe - heel)
            place(jFoot)
            outGlobal[jFoot] = frameRot(jFoot, Vec3.UNIT_Z, Vec3.UNIT_Y, toe - heel, knee - ankle)
            place(jToe)
            outGlobal[jToe] = outGlobal[jFoot]
        }
    }
}
