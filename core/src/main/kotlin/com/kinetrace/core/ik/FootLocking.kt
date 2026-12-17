package com.kinetrace.core.ik

import com.kinetrace.core.filtering.SignalOps
import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Stats
import com.kinetrace.core.math.Vec3
import com.kinetrace.core.motion.MotionClip
import com.kinetrace.core.skeleton.HumanSkeleton
import kotlin.math.max
import kotlin.math.roundToInt

/** Ground-contact detection from foot height and speed, with hysteresis. */
object FootContactDetector {

    data class Params(
        val heightThreshold: Double = 0.07,
        val speedThreshold: Double = 0.5,
        val minContactSeconds: Double = 0.08,
        val maxGapSeconds: Double = 0.07,
        /** A foot whose sole is higher than this above the floor (y = 0) is never in contact. */
        val maxAboveFloor: Double = 0.15
    )

    class FootTracks(val ankle: Array<Array<Vec3>>, val toe: Array<Array<Vec3>>)

    fun footTracks(clip: MotionClip): FootTracks {
        val H = HumanSkeleton
        val n = clip.frameCount
        val ankle = Array(2) { Array(n) { Vec3.ZERO } }
        val toe = Array(2) { Array(n) { Vec3.ZERO } }
        val pos = Array(clip.jointCount) { Vec3.ZERO }
        val rot = Array(clip.jointCount) { Quat.IDENTITY }
        for (f in 0 until n) {
            clip.skeleton.forwardKinematics(clip.root(f), clip.localRotations(f), pos, rot)
            for (s in 0 until 2) {
                ankle[s][f] = pos[H.foot(s == 0)]
                toe[s][f] = pos[H.toe(s == 0)]
            }
        }
        return FootTracks(ankle, toe)
    }

    private fun horizontalSpeed(track: Array<Vec3>, fps: Double): DoubleArray {
        val n = track.size
        val raw = DoubleArray(n) { i ->
            val a = track[max(0, i - 1)]; val b = track[minOf(n - 1, i + 1)]
            val dt = (minOf(n - 1, i + 1) - max(0, i - 1)).coerceAtLeast(1) / fps
            kotlin.math.hypot(b.x - a.x, b.z - a.z) / dt
        }
        return SignalOps.gaussian(raw, 1.0)
    }

    /**
     * Detects contacts and writes them into the clip. Heights are measured against a *local* floor
     * (rolling low percentile of both feet), so errors in the global floor/tilt estimate or long walks
     * towards the camera do not break detection. A foot is planted when it is near that floor and
     * either slow in absolute terms or much slower than the other (swinging) foot.
     * Returns [side][frame] contact flags.
     */
    fun detect(clip: MotionClip, params: Params = Params()): Array<BooleanArray> {
        val n = clip.frameCount
        val tracks = footTracks(clip)
        val result = Array(2) { BooleanArray(n) }
        if (n == 0) return result
        val conf = Array(2) { s -> BooleanArray(n) { clip.confidence(it, HumanSkeleton.foot(s == 0)) > 0.3f } }
        val low = Array(2) { s -> DoubleArray(n) { f -> minOf(tracks.ankle[s][f].y - ANKLE_ABOVE_SOLE, tracks.toe[s][f].y - TOE_ABOVE_SOLE) } }
        val half = max(2, (0.75 * clip.fps).roundToInt())
        val localFloor = DoubleArray(n) { f ->
            val v = ArrayList<Double>()
            for (k in max(0, f - half)..minOf(n - 1, f + half)) for (s in 0 until 2) if (conf[s][k]) v.add(low[s][k])
            if (v.isEmpty()) Double.NaN else Stats.percentile(v.toDoubleArray(), 0.1)
        }
        val speed = Array(2) { s ->
            val va = horizontalSpeed(tracks.ankle[s], clip.fps)
            val vt = horizontalSpeed(tracks.toe[s], clip.fps)
            DoubleArray(n) { minOf(va[it], vt[it]) }
        }
        for (s in 0 until 2) {
            val o = 1 - s
            val raw = BooleanArray(n) { f ->
                if (!conf[s][f] || localFloor[f].isNaN()) return@BooleanArray false
                // near the local floor, and never far above the floor itself (at the edges of the clip the local
                // floor can be made only of jump frames)
                val above = low[s][f] - localFloor[f]
                if (low[s][f] >= params.maxAboveFloor) return@BooleanArray false
                val near = above < params.heightThreshold
                val slow = speed[s][f] < params.speedThreshold || speed[s][f] < 0.45 * speed[o][f]
                // walking: the supporting foot is unmistakable by speed even when depth errors leave it a few
                // centimetres above the swinging one
                val clearlySupporting = speed[s][f] < 0.4 * speed[o][f] && speed[o][f] > 0.6 && above < 0.15
                (near && slow) || clearlySupporting
            }
            val cleaned = SignalOps.cleanBinary(
                raw, max(1, (params.maxGapSeconds * clip.fps).roundToInt()), max(2, (params.minContactSeconds * clip.fps).roundToInt())
            )
            cleaned.copyInto(result[s])
            for (f in 0 until n) clip.setContact(f, s == 0, cleaned[f])
        }
        return result
    }

    /** Approximate height of the ankle joint / toe joint above the sole. */
    private const val ANKLE_ABOVE_SOLE = 0.07
    private const val TOE_ABOVE_SOLE = 0.02

    /** Mean horizontal foot speed (m/s) while in contact - the "foot sliding" metric. */
    fun slideMetric(clip: MotionClip): Double {
        val t = footTracks(clip)
        var sum = 0.0; var cnt = 0
        for (s in 0 until 2) for (f in 1 until clip.frameCount) {
            if (clip.contact(f, s == 0) && clip.contact(f - 1, s == 0) &&
                clip.confidence(f, HumanSkeleton.foot(s == 0)) > 0.3f && clip.confidence(f - 1, HumanSkeleton.foot(s == 0)) > 0.3f) {
                val a = t.ankle[s][f - 1]; val b = t.ankle[s][f]
                sum += kotlin.math.hypot(b.x - a.x, b.z - a.z) * clip.fps; cnt++
            }
        }
        return if (cnt == 0) 0.0 else sum / cnt
    }
}

/**
 * Foot locking and grounding: the character stands on the floor instead of sliding or floating.
 *  1. Horizontal anchoring - where a foot lands it stays: while feet are planted, the root is shifted so the
 *     planted feet keep their landing point (fully, no leak back to the measured path). The hips can still sway
 *     over the feet; what goes is the whole body drifting, which monocular depth estimates produce. When no foot
 *     touches the floor the correction is simply carried over, so steps and jumps keep their length.
 *  2. Vertical grounding - while a foot is planted, the lowest planted sole is put on the floor (y = 0). A short
 *     flight (a real jump or run phase) keeps its arc; a long stretch "without contact" is a detection miss, so
 *     the lowest foot is put on the floor. Nothing is ever left below the floor.
 *  3. Leg IK - remaining error is removed by analytic two-bone IK on each planted leg, with smooth blend-in/out
 *     around each contact so there are no pops.
 */
object FootLocker {
    /** Longest flight (s) treated as a real jump; longer stretches without contact are detection misses. */
    const val MAX_FLIGHT_SECONDS = 0.8

    fun apply(clip: MotionClip, rootStabilization: Double = 1.0, blendSeconds: Double = 0.12, grounding: Boolean = true) {
        val n = clip.frameCount
        if (n < 3) return
        val H = HumanSkeleton
        val fps = clip.fps
        // ---- 1. horizontal anchoring
        if (rootStabilization > 0) {
            val tracks = FootContactDetector.footTracks(clip)
            val offX = DoubleArray(n); val offZ = DoubleArray(n)
            var ox = 0.0; var oz = 0.0
            val anchor = arrayOfNulls<Vec3>(2)
            for (f in 0 until n) {
                var sx = 0.0; var sz = 0.0; var k = 0
                for (s in 0 until 2) {
                    if (!clip.contact(f, s == 0)) { anchor[s] = null; continue }
                    val p = tracks.ankle[s][f]
                    if (anchor[s] == null) anchor[s] = Vec3(p.x + ox, p.y, p.z + oz)   // lands where it is now
                    val a = anchor[s]!!
                    sx += a.x - p.x; sz += a.z - p.z; k++
                }
                if (k > 0) { ox = sx / k; oz = sz / k }
                offX[f] = ox; offZ[f] = oz
            }
            val sx = SignalOps.gaussian(offX, 0.04 * fps)
            val sz = SignalOps.gaussian(offZ, 0.04 * fps)
            for (f in 0 until n) {
                val r = clip.root(f)
                clip.setRoot(f, Vec3(r.x + sx[f] * rootStabilization, r.y, r.z + sz[f] * rootStabilization))
            }
        }
        // ---- 2. vertical grounding
        if (grounding) ground(clip)

        // ---- 2. leg IK towards anchors
        val tracks = FootContactDetector.footTracks(clip)
        val blend = max(1, (blendSeconds * fps).roundToInt())
        for (s in 0 until 2) {
            val left = s == 0
            val contact = BooleanArray(n) { clip.contact(it, left) }
            val target = arrayOfNulls<Vec3>(n)
            val weight = DoubleArray(n)
            for (run in SignalOps.runs(contact)) {
                val k = minOf(run.last, run.first + 2)
                val anchor = Vec3.average((run.first..k).map { tracks.ankle[s][it] })
                for (f in (run.first - blend).coerceAtLeast(0)..(run.last + blend).coerceAtMost(n - 1)) {
                    val w = when {
                        f < run.first -> 1.0 - (run.first - f).toDouble() / (blend + 1)
                        f > run.last -> 1.0 - (f - run.last).toDouble() / (blend + 1)
                        else -> 1.0
                    }
                    val smoothW = w * w * (3 - 2 * w)
                    if (smoothW > weight[f]) {
                        weight[f] = smoothW
                        val cur = tracks.ankle[s][f]
                        target[f] = Vec3(cur.x + (anchor.x - cur.x) * smoothW, cur.y, cur.z + (anchor.z - cur.z) * smoothW)
                    }
                }
            }
            val pos = Array(clip.jointCount) { Vec3.ZERO }
            val rot = Array(clip.jointCount) { Quat.IDENTITY }
            val jUp = H.upLeg(left); val jLeg = H.leg(left); val jFoot = H.foot(left)
            for (f in 0 until n) {
                val t = target[f] ?: continue
                if (weight[f] <= 0.0) continue
                clip.skeleton.forwardKinematics(clip.root(f), clip.localRotations(f), pos, rot)
                val sol = TwoBoneIK.solve(pos[jUp], pos[jLeg], pos[jFoot], rot[jUp], rot[jLeg], t, pole = pos[jLeg])
                val parentRot = rot[clip.skeleton.parent(jUp)]
                clip.setRotation(f, jUp, parentRot.conjugate() * sol.rootRotation)
                clip.setRotation(f, jLeg, sol.rootRotation.conjugate() * sol.midRotation)
                // keep the foot's global orientation
                clip.setRotation(f, jFoot, sol.midRotation.conjugate() * rot[jFoot])
            }
        }
    }
}

/** Vertical part of [FootLocker]: planted soles on the floor, short flights kept, never below the floor. */
internal fun ground(clip: MotionClip) {
    val n = clip.frameCount
    val fps = clip.fps
    val t = FootContactDetector.footTracks(clip)
    val sole = Array(2) { s -> DoubleArray(n) { GroundMetrics.soleY(t.ankle[s][it].y, t.toe[s][it].y) } }
    val want = DoubleArray(n) { Double.NaN }
    for (f in 0 until n) {
        var m = Double.POSITIVE_INFINITY
        for (s in 0 until 2) if (clip.contact(f, s == 0)) m = minOf(m, sole[s][f])
        if (m.isFinite()) want[f] = -m
    }
    // stretches without any contact
    val air = BooleanArray(n) { want[it].isNaN() }
    val maxFlight = (FootLocker.MAX_FLIGHT_SECONDS * fps).roundToInt()
    val flight = BooleanArray(n)
    for (run in SignalOps.runs(air)) {
        val before = run.first - 1; val after = run.last + 1
        val hasBefore = before >= 0; val hasAfter = after < n
        val real = run.count() <= maxFlight && (hasBefore || hasAfter)
        if (real) for (f in run) flight[f] = true
        for (f in run) want[f] = when {
            // a jump / running flight: carry the correction across it, so its arc is kept; at the start or end
            // of the clip the nearest contact's correction is held
            real && hasBefore && hasAfter -> want[before] + (want[after] - want[before]) * (f - before).toDouble() / (after - before)
            real && hasBefore -> want[before]
            real -> want[after]
            else -> -minOf(sole[0][f], sole[1][f])   // contact missed: the lowest foot stands on the floor
        }
    }
    val sm = SignalOps.gaussian(want, 0.05 * fps)
    for (f in 0 until n) {
        val r = clip.root(f)
        var dy = sm[f]
        // never below the floor, and outside a real jump never above it (smoothing blurs the hand-over between
        // planted and undetected stretches by a few centimetres)
        val low = minOf(sole[0][f], sole[1][f]) + dy
        if (low < -0.005) dy -= low
        else if (!flight[f] && low > 0.01) dy -= low
        clip.setRoot(f, Vec3(r.x, r.y + dy, r.z))
    }
}
