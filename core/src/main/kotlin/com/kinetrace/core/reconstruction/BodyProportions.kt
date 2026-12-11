package com.kinetrace.core.reconstruction

import com.kinetrace.core.capture.HandLm
import com.kinetrace.core.capture.PoseLm
import com.kinetrace.core.math.Frames
import com.kinetrace.core.math.Stats
import com.kinetrace.core.math.Vec3
import com.kinetrace.core.skeleton.HumanSkeleton
import com.kinetrace.core.skeleton.Skeleton

/**
 * Subject-specific segment lengths measured from the cleaned tracks (median over confident frames,
 * left/right averaged). Bone lengths are then held constant over the whole clip, which removes the
 * "breathing limbs" artefact of per-frame landmark estimates.
 */
class BodyProportions(
    val torso: Double,
    val shoulderWidth: Double,
    val hipWidth: Double,
    val upperArm: Double,
    val forearm: Double,
    val thigh: Double,
    val shin: Double,
    val neck: Double,
    /** Ankle -> toe offset in the (left) foot frame. */
    val footLocal: Vec3,
    /** 21 hand landmarks in the left-hand rest frame (wrist at origin). */
    val handLocal: Array<Vec3>,
    val handsMeasured: Boolean
) {
    val estimatedHeight: Double get() = thigh + shin + kotlin.math.abs(footLocal.y) + torso + neck + 0.24 * torso

    fun buildSkeleton(): Skeleton {
        val H = HumanSkeleton
        val n = H.count
        val off = Array(n) { Vec3.ZERO }
        val ends = HashMap<Int, Vec3>()
        val T = torso
        val ankleHeight = kotlin.math.abs(footLocal.y).coerceIn(0.03, 0.15)
        off[H.HIPS] = Vec3(0.0, thigh + shin + ankleHeight, 0.0)
        off[H.SPINE] = Vec3(0.0, 0.10 * T, 0.0)
        off[H.SPINE1] = Vec3(0.0, 0.25 * T, 0.0)
        off[H.SPINE2] = Vec3(0.0, 0.25 * T, 0.0)
        off[H.NECK] = Vec3(0.0, 0.40 * T, 0.0)
        off[H.HEAD] = Vec3(0.0, neck, 0.0)
        ends[H.HEAD] = Vec3(0.0, 0.24 * T, 0.0)
        for (left in listOf(true, false)) {
            val sx = if (left) 1.0 else -1.0
            val half = shoulderWidth / 2
            off[H.shoulder(left)] = Vec3(sx * 0.12 * half, 0.33 * T, 0.0)
            off[H.arm(left)] = Vec3(sx * 0.88 * half, 0.07 * T, 0.0)
            off[H.foreArm(left)] = Vec3(sx * upperArm, 0.0, 0.0)
            off[H.hand(left)] = Vec3(sx * forearm, 0.0, 0.0)
            val si = if (left) 0 else 1
            for ((fi, chain) in HandLm.FINGERS.withIndex()) {
                val base = handLocal[chain[0]]
                val l1 = (handLocal[chain[1]] - handLocal[chain[0]]).length()
                val l2 = (handLocal[chain[2]] - handLocal[chain[1]]).length()
                val l3 = (handLocal[chain[3]] - handLocal[chain[2]]).length()
                var d = handLocal[chain[3]] - handLocal[chain[0]]
                if (fi != 0) d = Vec3(d.x, 0.0, d.z) // straight fingers in the palm plane for the rest pose
                d = d.normalized(Vec3.UNIT_X)
                fun m(v: Vec3) = Vec3(sx * v.x, v.y, v.z)
                val j = H.FINGERS[si][fi]
                off[j[0]] = m(base)
                off[j[1]] = m(d * l1)
                off[j[2]] = m(d * l2)
                ends[j[2]] = m(d * l3)
            }
            off[H.upLeg(left)] = Vec3(sx * hipWidth / 2, 0.0, 0.0)
            off[H.leg(left)] = Vec3(0.0, -thigh, 0.0)
            off[H.foot(left)] = Vec3(0.0, -shin, 0.0)
            off[H.toe(left)] = Vec3(sx * footLocal.x, footLocal.y, footLocal.z)
            ends[H.toe(left)] = Vec3(0.0, 0.0, 0.25 * footLocal.length().coerceAtLeast(0.08))
        }
        return Skeleton(H.joints, off, ends)
    }

    companion object {
        /** Template left hand (wrist origin, +X along the hand, +Z towards the thumb, palm facing -Y). */
        val HAND_TEMPLATE: Array<Vec3> = arrayOf(
            Vec3(0.0, 0.0, 0.0),
            Vec3(0.022, -0.008, 0.022), Vec3(0.045, -0.010, 0.042), Vec3(0.068, -0.010, 0.056), Vec3(0.088, -0.010, 0.066),
            Vec3(0.090, 0.0, 0.024), Vec3(0.131, 0.0, 0.027), Vec3(0.156, 0.0, 0.029), Vec3(0.176, 0.0, 0.030),
            Vec3(0.094, 0.0, 0.005), Vec3(0.139, 0.0, 0.005), Vec3(0.167, 0.0, 0.005), Vec3(0.189, 0.0, 0.005),
            Vec3(0.088, 0.0, -0.013), Vec3(0.128, 0.0, -0.015), Vec3(0.153, 0.0, -0.016), Vec3(0.173, 0.0, -0.017),
            Vec3(0.080, 0.0, -0.030), Vec3(0.110, 0.0, -0.035), Vec3(0.128, 0.0, -0.038), Vec3(0.145, 0.0, -0.040)
        )

        /** Rest-frame (rotation) of a hand given its landmarks; left hand aims +X, right hand -X, across = +Z. */
        fun handRotation(lm: Array<Vec3>, left: Boolean) = Frames.rotationBetweenFrames(
            Vec3(if (left) 1.0 else -1.0, 0.0, 0.0), Vec3.UNIT_Z,
            lm[HandLm.MIDDLE_MCP] - lm[HandLm.WRIST], lm[HandLm.INDEX_MCP] - lm[HandLm.PINKY_MCP]
        )

        fun footRotation(ankle: Vec3, heel: Vec3, toe: Vec3, knee: Vec3) =
            Frames.rotationBetweenFrames(Vec3.UNIT_Z, Vec3.UNIT_Y, toe - heel, knee - ankle)

        fun measure(tracks: LandmarkTracks, minConf: Float = 0.6f): BodyProportions {
            val n = tracks.frameCount
            fun dist(a: Int, b: Int): Double {
                val v = ArrayList<Double>()
                for (f in 0 until n) {
                    if (!tracks.hasPose[f]) continue
                    val c = tracks.bodyConfidence[f]
                    if (c[a] < minConf || c[b] < minConf) continue
                    v.add(tracks.body[f][a].distanceTo(tracks.body[f][b]))
                }
                if (v.isEmpty()) for (f in 0 until n) if (tracks.hasPose[f]) v.add(tracks.body[f][a].distanceTo(tracks.body[f][b]))
                return if (v.isEmpty()) Double.NaN else Stats.median(v)
            }
            fun sym(a: Double, b: Double, def: Double) = when {
                a.isNaN() && b.isNaN() -> def
                a.isNaN() -> b
                b.isNaN() -> a
                else -> (a + b) / 2
            }
            val torsoVals = ArrayList<Double>()
            val neckVals = ArrayList<Double>()
            for (f in 0 until n) {
                if (!tracks.hasPose[f]) continue
                val b = tracks.body[f]
                val c = tracks.bodyConfidence[f]
                val hip = Vec3.mid(b[PoseLm.LEFT_HIP], b[PoseLm.RIGHT_HIP])
                val sh = Vec3.mid(b[PoseLm.LEFT_SHOULDER], b[PoseLm.RIGHT_SHOULDER])
                if (minOf(c[PoseLm.LEFT_HIP], c[PoseLm.RIGHT_HIP], c[PoseLm.LEFT_SHOULDER], c[PoseLm.RIGHT_SHOULDER]) >= minConf)
                    torsoVals.add(hip.distanceTo(sh))
                if (minOf(c[PoseLm.LEFT_EAR], c[PoseLm.RIGHT_EAR]) >= minConf * 0.8f)
                    neckVals.add(Vec3.mid(b[PoseLm.LEFT_EAR], b[PoseLm.RIGHT_EAR]).distanceTo(sh))
            }
            val torso = if (torsoVals.isEmpty()) 0.5 else Stats.median(torsoVals)
            val neck = if (neckVals.isEmpty()) 0.2 * torso / 0.5 else Stats.median(neckVals)
            val upperArm = sym(dist(PoseLm.LEFT_SHOULDER, PoseLm.LEFT_ELBOW), dist(PoseLm.RIGHT_SHOULDER, PoseLm.RIGHT_ELBOW), 0.29)
            val forearm = sym(dist(PoseLm.LEFT_ELBOW, PoseLm.LEFT_WRIST), dist(PoseLm.RIGHT_ELBOW, PoseLm.RIGHT_WRIST), 0.26)
            val thigh = sym(dist(PoseLm.LEFT_HIP, PoseLm.LEFT_KNEE), dist(PoseLm.RIGHT_HIP, PoseLm.RIGHT_KNEE), 0.42)
            val shin = sym(dist(PoseLm.LEFT_KNEE, PoseLm.LEFT_ANKLE), dist(PoseLm.RIGHT_KNEE, PoseLm.RIGHT_ANKLE), 0.41)
            val shoulderW = dist(PoseLm.LEFT_SHOULDER, PoseLm.RIGHT_SHOULDER).let { if (it.isNaN()) 0.36 else it }
            val hipW = dist(PoseLm.LEFT_HIP, PoseLm.RIGHT_HIP).let { if (it.isNaN()) 0.2 else it }

            // Foot offset measured in the foot frame (left convention, right mirrored).
            val fx = ArrayList<Double>(); val fy = ArrayList<Double>(); val fz = ArrayList<Double>()
            for (f in 0 until n) {
                if (!tracks.hasPose[f]) continue
                val b = tracks.body[f]; val c = tracks.bodyConfidence[f]
                for (left in listOf(true, false)) {
                    val ank = if (left) PoseLm.LEFT_ANKLE else PoseLm.RIGHT_ANKLE
                    val heel = if (left) PoseLm.LEFT_HEEL else PoseLm.RIGHT_HEEL
                    val toe = if (left) PoseLm.LEFT_FOOT_INDEX else PoseLm.RIGHT_FOOT_INDEX
                    val knee = if (left) PoseLm.LEFT_KNEE else PoseLm.RIGHT_KNEE
                    if (minOf(c[ank], c[heel], c[toe], c[knee]) < minConf) continue
                    val r = footRotation(b[ank], b[heel], b[toe], b[knee])
                    val local = r.conjugate().rotate(b[toe] - b[ank])
                    fx.add(if (left) local.x else -local.x); fy.add(local.y); fz.add(local.z)
                }
            }
            val footLocal = if (fz.size >= 3) Vec3(Stats.median(fx), Stats.median(fy), Stats.median(fz))
            else Vec3(0.0, -0.06, 0.13) * (thigh / 0.42)

            // Hand template measured from the hand landmarker (relative shape; scaled to the forearm).
            val acc = Array(HandLm.COUNT) { Array(3) { ArrayList<Double>() } }
            var handFrames = 0
            for (side in 0 until 2) for (f in 0 until n) {
                val lm = tracks.hands[side][f] ?: continue
                if (tracks.handConfidence[side][f] < 0.6f) continue
                val r = handRotation(lm, side == 0).conjugate()
                for (k in 0 until HandLm.COUNT) {
                    val l = r.rotate(lm[k] - lm[0])
                    acc[k][0].add(if (side == 0) l.x else -l.x); acc[k][1].add(l.y); acc[k][2].add(l.z)
                }
                handFrames++
            }
            val handsMeasured = handFrames >= 5
            var handLocal = if (handsMeasured) Array(HandLm.COUNT) { k ->
                if (k == 0) Vec3.ZERO else Vec3(Stats.median(acc[k][0]), Stats.median(acc[k][1]), Stats.median(acc[k][2]))
            } else HAND_TEMPLATE
            // Scale hand so that the palm length (wrist->middle MCP) matches ~0.36 * forearm (anthropometric).
            val palm = handLocal[HandLm.MIDDLE_MCP].length()
            if (palm > 1e-6) {
                val target = 0.36 * forearm
                val k = if (handsMeasured) (target / palm).coerceIn(0.6, 1.6) else target / palm
                handLocal = Array(HandLm.COUNT) { handLocal[it] * k }
            }
            return BodyProportions(torso, shoulderW, hipW, upperArm, forearm, thigh, shin, neck, footLocal, handLocal, handsMeasured)
        }
    }
}
