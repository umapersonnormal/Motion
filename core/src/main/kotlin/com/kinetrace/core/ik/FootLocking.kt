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
        val maxGapSeconds: Double = 0.07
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
                val near = low[s][f] - localFloor[f] < params.heightThreshold
                val slow = speed[s][f] < params.speedThreshold || speed[s][f] < 0.45 * speed[o][f]
                near && slow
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
 * Foot locking: removes foot sliding during detected ground contacts.
 *  1. Root stabilisation - while feet are planted, the root is shifted horizontally so planted feet stay
 *     at their anchor; the correction leaks slowly back to the measured trajectory to avoid drift.
 *  2. Leg IK - remaining error is removed by analytic two-bone IK on each planted leg, with
 *     smooth blend-in/out around each contact so there are no pops.
 */
object FootLocker {

    fun apply(clip: MotionClip, rootStabilization: Double = 0.8, blendSeconds: Double = 0.12) {
        val n = clip.frameCount
        if (n < 3) return
        val H = HumanSkeleton
        val fps = clip.fps
        // ---- 1. root stabilisation
        if (rootStabilization > 0) {
            val tracks = FootContactDetector.footTracks(clip)
            val corrX = DoubleArray(n); val corrZ = DoubleArray(n)
            var cx = 0.0; var cz = 0.0
            val anchor = arrayOfNulls<Vec3>(2)
            val leak = 1.0 - 1.0 / (2.5 * fps)
            for (f in 0 until n) {
                var sx = 0.0; var sz = 0.0; var k = 0
                for (s in 0 until 2) {
                    val c = clip.contact(f, s == 0)
                    if (!c) { anchor[s] = null; continue }
                    val p = tracks.ankle[s][f]
                    if (anchor[s] == null) anchor[s] = Vec3(p.x + cx, p.y, p.z + cz)
                    val a = anchor[s]!!
                    sx += a.x - p.x; sz += a.z - p.z; k++
                }
                if (k > 0) {
                    cx += 0.5 * (sx / k - cx); cz += 0.5 * (sz / k - cz)
                } else {
                    cx *= leak; cz *= leak
                }
                corrX[f] = cx * rootStabilization; corrZ[f] = cz * rootStabilization
            }
            val sx = SignalOps.gaussian(corrX, 0.06 * fps)
            val sz = SignalOps.gaussian(corrZ, 0.06 * fps)
            for (f in 0 until n) {
                val r = clip.root(f)
                clip.setRoot(f, Vec3(r.x + sx[f], r.y, r.z + sz[f]))
            }
        }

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
