package com.kinetrace.core.reconstruction

import com.kinetrace.core.capture.CaptureData
import com.kinetrace.core.capture.HandLm
import com.kinetrace.core.capture.HandObservation
import com.kinetrace.core.capture.PoseLm
import com.kinetrace.core.depth.CameraModel
import com.kinetrace.core.depth.RootDepthSolver
import com.kinetrace.core.filtering.OneEuroFilter
import com.kinetrace.core.filtering.SignalOps
import com.kinetrace.core.math.Stats
import com.kinetrace.core.math.Vec3
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Cleaned, temporally filtered landmark trajectories in camera space (Y-up: x right, y up, z towards
 * the viewer). Produced from the raw capture by:
 *  1. converting MediaPipe world landmarks to Y-up and solving the root translation (perspective fit),
 *  2. detecting outliers (Hampel filter on positions, bone-length consistency),
 *  3. bridging short gaps / low-visibility spans by interpolation (flagged as inferred),
 *  4. zero-phase One-Euro smoothing.
 */
class LandmarkTracks(
    val frameCount: Int,
    val fps: Double,
    /** [frame][33] absolute camera-space positions (metres). */
    val body: Array<Array<Vec3>>,
    /** [frame][33] confidence in [0,1] after cleaning (0 when bridged over missing detections). */
    val bodyConfidence: Array<FloatArray>,
    val hasPose: BooleanArray,
    /** [side][frame] -> 21 hand landmarks relative to hand wrist (Y-up), or null if not tracked. */
    val hands: Array<Array<Array<Vec3>?>>,
    val handConfidence: Array<FloatArray>,
    val interpolatedFrames: Int,
    val anomalies: Int,
    val meanReprojectionErrorPx: Double
) {
    companion object {
        private val SWAP_GROUPS: List<List<Pair<Int, Int>>> = listOf(
            // whole body (front/back confusion)
            listOf(1 to 4, 2 to 5, 3 to 6, 7 to 8, 9 to 10, 11 to 12, 13 to 14, 15 to 16, 17 to 18, 19 to 20,
                21 to 22, 23 to 24, 25 to 26, 27 to 28, 29 to 30, 31 to 32),
            // arms
            listOf(13 to 14, 15 to 16, 17 to 18, 19 to 20, 21 to 22),
            // legs
            listOf(25 to 26, 27 to 28, 29 to 30, 31 to 32)
        )

        /**
         * Pose networks occasionally swap left/right limbs between frames (typically for subjects seen
         * from behind). For each frame and limb group, if exchanging left and right makes the motion
         * much more continuous with the previous frame, the labels are swapped back.
         */
        private fun repairSwaps(rel: Array<Array<DoubleArray>>, vis: Array<FloatArray>, hasPose: BooleanArray, n: Int): Int {
            var count = 0
            var prev = -1
            fun p(j: Int, f: Int) = Vec3(rel[j][0][f], rel[j][1][f], rel[j][2][f])
            for (f in 0 until n) {
                if (!hasPose[f]) continue
                if (prev >= 0 && f - prev <= 3) {
                    for (group in SWAP_GROUPS) {
                        var keep = 0.0; var swap = 0.0
                        for ((a, b) in group) {
                            keep += p(a, f).distanceTo(p(a, prev)) + p(b, f).distanceTo(p(b, prev))
                            swap += p(b, f).distanceTo(p(a, prev)) + p(a, f).distanceTo(p(b, prev))
                        }
                        if (swap < 0.5 * keep && keep > 0.08 * group.size) {
                            for ((a, b) in group) {
                                for (ax in 0 until 3) { val t = rel[a][ax][f]; rel[a][ax][f] = rel[b][ax][f]; rel[b][ax][f] = t }
                                val tv = vis[a][f]; vis[a][f] = vis[b][f]; vis[b][f] = tv
                            }
                            count++
                        }
                    }
                }
                prev = f
            }
            return count
        }

        /** One-Euro parameters for body landmarks (Hz, per m/s): strong at rest, transparent for fast motion. */
        const val BODY_MIN_CUTOFF = 1.5
        const val BODY_BETA = 4.0

        private fun conv(x: Float, y: Float, z: Float) = Vec3(x.toDouble(), -y.toDouble(), -z.toDouble())

        private val BONES = listOf(
            PoseLm.LEFT_SHOULDER to PoseLm.LEFT_ELBOW, PoseLm.LEFT_ELBOW to PoseLm.LEFT_WRIST,
            PoseLm.RIGHT_SHOULDER to PoseLm.RIGHT_ELBOW, PoseLm.RIGHT_ELBOW to PoseLm.RIGHT_WRIST,
            PoseLm.LEFT_HIP to PoseLm.LEFT_KNEE, PoseLm.LEFT_KNEE to PoseLm.LEFT_ANKLE,
            PoseLm.RIGHT_HIP to PoseLm.RIGHT_KNEE, PoseLm.RIGHT_KNEE to PoseLm.RIGHT_ANKLE
        )

        fun build(capture: CaptureData, params: ReconstructionParams): LandmarkTracks {
            val frames = capture.frames
            val n = frames.size
            val fps = capture.header.analysisFps
            val cam = CameraModel(capture.header.frameWidth, capture.header.frameHeight, params.horizontalFovDeg)
            val maxGap = max(1, (params.maxGapSeconds * fps).roundToInt())
            val J = PoseLm.COUNT

            val hasPose = BooleanArray(n) { frames[it].pose != null }
            // Per-joint coordinate series (relative to the hip centre) and trust flags.
            val rel = Array(J) { Array(3) { DoubleArray(n) } }
            val vis = Array(J) { FloatArray(n) }
            val root = Array(3) { DoubleArray(n) }
            val rootValid = BooleanArray(n)
            var reprojSum = 0.0; var reprojN = 0
            for (f in 0 until n) {
                val p = frames[f].pose ?: continue
                for (j in 0 until J) {
                    val v = conv(p.world[j * 3], p.world[j * 3 + 1], p.world[j * 3 + 2])
                    rel[j][0][f] = v.x; rel[j][1][f] = v.y; rel[j][2][f] = v.z
                    vis[j][f] = p.visibility(j)
                }
                val sol = RootDepthSolver.solve(p, cam)
                if (sol != null) {
                    val t = conv(sol.translation.x.toFloat(), sol.translation.y.toFloat(), sol.translation.z.toFloat())
                    root[0][f] = t.x; root[1][f] = t.y; root[2][f] = t.z
                    rootValid[f] = true
                    reprojSum += sol.reprojectionErrorPx; reprojN++
                }
            }

            // --- left/right swap repair --------------------------------------------------------
            val swaps = repairSwaps(rel, vis, hasPose, n)

            // --- anomaly detection -------------------------------------------------------------
            var anomalies = swaps
            val trusted = Array(J) { j -> BooleanArray(n) { f -> hasPose[f] && vis[j][f] >= params.lowVisibility } }
            val halfWin = max(3, (0.15 * fps).roundToInt())
            for (j in 0 until J) {
                val valid = BooleanArray(n) { hasPose[it] }
                val bad = BooleanArray(n)
                for (a in 0 until 3) {
                    val o = SignalOps.hampelOutliers(rel[j][a], valid, halfWin, 3.5, 0.06)
                    for (f in 0 until n) if (o[f]) bad[f] = true
                }
                for (f in 0 until n) if (bad[f]) { trusted[j][f] = false; anomalies++ }
            }
            for ((pa, ch) in BONES) {
                val lens = DoubleArray(n) { f ->
                    if (!hasPose[f]) Double.NaN else Vec3(rel[pa][0][f] - rel[ch][0][f], rel[pa][1][f] - rel[ch][1][f], rel[pa][2][f] - rel[ch][2][f]).length()
                }
                val valid = lens.filter { !it.isNaN() }.toDoubleArray()
                if (valid.isEmpty()) continue
                val med = Stats.median(valid)
                for (f in 0 until n) if (hasPose[f] && kotlin.math.abs(lens[f] - med) > 0.3 * med && trusted[ch][f]) {
                    trusted[ch][f] = false; anomalies++
                }
            }
            run {
                val o = BooleanArray(n)
                for (a in 0 until 3) {
                    val r = SignalOps.hampelOutliers(root[a], rootValid, halfWin, 3.5, 0.15)
                    for (f in 0 until n) if (r[f]) o[f] = true
                }
                for (f in 0 until n) if (o[f]) { rootValid[f] = false; anomalies++ }
            }

            // --- gap bridging ----------------------------------------------------------------
            val conf = Array(n) { FloatArray(J) }
            var interpolatedFrames = 0
            for (f in 0 until n) if (!hasPose[f]) interpolatedFrames++
            for (j in 0 until J) {
                // Untrusted samples inside short spans are re-estimated by interpolation between trusted
                // neighbours; long untrusted spans keep the network's own estimate (if the pose exists).
                val t = trusted[j]
                val runs = SignalOps.runs(BooleanArray(n) { !t[it] })
                for (a in 0 until 3) {
                    val series = rel[j][a]
                    val orig = series.copyOf()
                    val tmp = series.copyOf()
                    SignalOps.fillGaps(tmp, t, maxGap)
                    for (r in runs) {
                        val bounded = r.first > 0 && r.last < n - 1
                        val short = r.last - r.first + 1 <= maxGap
                        for (f in r) {
                            series[f] = if ((bounded && short) || !hasPose[f]) tmp[f] else orig[f]
                        }
                    }
                }
                for (f in 0 until n) {
                    conf[f][j] = when {
                        !hasPose[f] -> 0f
                        t[f] -> vis[j][f]
                        else -> (vis[j][f] * 0.5f).coerceAtMost(0.45f)
                    }
                }
            }
            for (a in 0 until 3) SignalOps.fillGaps(root[a], rootValid, maxGap)

            // --- smoothing ------------------------------------------------------------------------
            val s = params.smoothing
            if (s > 0.01) {
                for (j in 0 until J) for (a in 0 until 3) {
                    rel[j][a] = OneEuroFilter.filterBidirectional(rel[j][a], fps, BODY_MIN_CUTOFF / s, BODY_BETA / s)
                }
                root[0] = OneEuroFilter.filterBidirectional(root[0], fps, 1.0 / s, 2.0 / s)
                root[1] = OneEuroFilter.filterBidirectional(root[1], fps, 1.0 / s, 2.0 / s)
                // Monocular depth is the noisiest quantity: filter harder.
                root[2] = OneEuroFilter.filterBidirectional(root[2], fps, 0.6 / s, 1.0 / s)
            }
            val body = Array(n) { f ->
                Array(J) { j -> Vec3(rel[j][0][f] + root[0][f], rel[j][1][f] + root[1][f], rel[j][2][f] + root[2][f]) }
            }

            // --- hands --------------------------------------------------------------------------
            val hands = Array(2) { arrayOfNulls<Array<Vec3>>(n) }
            val handConf = Array(2) { FloatArray(n) }
            for (side in 0 until 2) {
                val obs: List<HandObservation?> = frames.map { if (side == 0) it.leftHand else it.rightHand }
                val wristJ = if (side == 0) PoseLm.LEFT_WRIST else PoseLm.RIGHT_WRIST
                val indexJ = if (side == 0) PoseLm.LEFT_INDEX else PoseLm.RIGHT_INDEX
                val pinkyJ = if (side == 0) PoseLm.LEFT_PINKY else PoseLm.RIGHT_PINKY
                val valid = BooleanArray(n) { f ->
                    val h = obs[f]
                    if (h == null || h.score < params.handMinScore || !hasPose[f]) return@BooleanArray false
                    // consistency gate: hand direction from the hand model must agree with the arm/pose
                    val poseAim = Vec3((rel[indexJ][0][f] + rel[pinkyJ][0][f]) / 2 - rel[wristJ][0][f],
                        (rel[indexJ][1][f] + rel[pinkyJ][1][f]) / 2 - rel[wristJ][1][f],
                        (rel[indexJ][2][f] + rel[pinkyJ][2][f]) / 2 - rel[wristJ][2][f])
                    val handAim = conv(h.world[27], h.world[28], h.world[29]) - conv(h.world[0], h.world[1], h.world[2])
                    (poseAim.normalized() dot handAim.normalized()) > 0.35
                }
                // isolated detections are unreliable and would make the fingers pop: require short runs
                val minRun = max(3, (0.15 * fps).roundToInt())
                for (r in SignalOps.runs(valid)) if (r.last - r.first + 1 < minRun) for (f in r) valid[f] = false
                if (valid.none { it }) continue
                val series = Array(HandLm.COUNT) { Array(3) { DoubleArray(n) } }
                for (f in 0 until n) {
                    val h = obs[f] ?: continue
                    if (!valid[f]) continue
                    val w0 = conv(h.world[0], h.world[1], h.world[2])
                    for (k in 0 until HandLm.COUNT) {
                        val v = conv(h.world[k * 3], h.world[k * 3 + 1], h.world[k * 3 + 2]) - w0
                        series[k][0][f] = v.x; series[k][1][f] = v.y; series[k][2][f] = v.z
                    }
                }
                val handGap = max(1, (0.3 * fps).roundToInt())
                val filled = BooleanArray(n)
                for (k in 0 until HandLm.COUNT) for (a in 0 until 3) {
                    val m = SignalOps.fillGaps(series[k][a], valid, handGap)
                    if (k == 0 && a == 0) m.copyInto(filled)
                }
                // usable = detected, or inside a short bridged gap
                val usable = BooleanArray(n)
                val gapRuns = SignalOps.runs(BooleanArray(n) { !valid[it] })
                for (f in 0 until n) usable[f] = valid[f]
                for (r in gapRuns) if (r.first > 0 && r.last < n - 1 && r.last - r.first + 1 <= handGap) for (f in r) usable[f] = true
                if (s > 0.01) {
                    for (run in SignalOps.runs(usable)) {
                        if (run.last - run.first < 3) continue
                        for (k in 0 until HandLm.COUNT) for (a in 0 until 3) {
                            val seg = series[k][a].copyOfRange(run.first, run.last + 1)
                            val fl = OneEuroFilter.filterBidirectional(seg, fps, 2.0 / s, 6.0 / s)
                            fl.copyInto(series[k][a], run.first)
                        }
                    }
                }
                for (f in 0 until n) {
                    if (!usable[f]) continue
                    hands[side][f] = Array(HandLm.COUNT) { k -> Vec3(series[k][0][f], series[k][1][f], series[k][2][f]) }
                    handConf[side][f] = if (valid[f]) obs[f]!!.score else 0.35f
                }
            }

            return LandmarkTracks(
                n, fps, body, conf, hasPose, hands, handConf, interpolatedFrames, anomalies,
                if (reprojN > 0) reprojSum / reprojN else Double.NaN
            )
        }
    }
}
