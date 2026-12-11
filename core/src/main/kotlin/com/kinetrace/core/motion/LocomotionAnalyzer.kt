package com.kinetrace.core.motion

import com.kinetrace.core.filtering.SignalOps
import com.kinetrace.core.math.Stats
import com.kinetrace.core.skeleton.HumanSkeleton
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Classifies the reconstructed motion into idle / walk / run / jump / crouch segments from root speed,
 * hip height and the foot-contact pattern (running and jumping have flight phases with no contact).
 * These labels are estimates derived from the reconstruction, not ground truth.
 */
object LocomotionAnalyzer {

    fun analyze(clip: MotionClip): LocomotionSummary {
        val n = clip.frameCount
        if (n < 2) return LocomotionSummary(emptyList(), 0, 0.0, 0.0, 0.0, 0.0)
        val fps = clip.fps
        val rx = DoubleArray(n) { clip.root(it).x }
        val ry = DoubleArray(n) { clip.root(it).y }
        val rz = DoubleArray(n) { clip.root(it).z }
        val sx = SignalOps.gaussian(rx, 0.12 * fps)
        val sz = SignalOps.gaussian(rz, 0.12 * fps)
        val speed = DoubleArray(n) { i ->
            val a = max(0, i - 1); val b = minOf(n - 1, i + 1)
            hypot(sx[b] - sx[a], sz[b] - sz[a]) * fps / (b - a)
        }
        val standingHip = Stats.percentile(ry, 0.85)
        val noBody = BooleanArray(n) { clip.confidence(it, HumanSkeleton.HIPS) < 0.05f }
        val flight = BooleanArray(n) { !clip.contact(it, true) && !clip.contact(it, false) && !noBody[it] }
        val flightClean = SignalOps.cleanBinary(flight, 0, max(2, (0.06 * fps).roundToInt()))
        val win = max(1, (0.6 * fps).roundToInt())

        val states = Array(n) { f ->
            val lo = max(0, f - win); val hi = minOf(n - 1, f + win)
            var flights = 0
            for (k in lo..hi) if (flightClean[k]) flights++
            val v = speed[f]
            when {
                noBody[f] -> LocomotionState.NO_BODY
                flightClean[f] && ry[f] > standingHip + 0.06 && v < 1.5 -> LocomotionState.JUMP
                ry[f] < standingHip * 0.75 && v < 0.5 -> LocomotionState.CROUCH
                v > 2.3 || (v > 1.2 && flights > 0.15 * (hi - lo + 1)) -> LocomotionState.RUN
                v > 0.3 -> LocomotionState.WALK
                else -> LocomotionState.IDLE
            }
        }
        // Merge into segments, absorbing very short segments into their predecessor.
        val minLen = max(2, (0.25 * fps).roundToInt())
        val segs = ArrayList<LocomotionSegment>()
        var s = 0
        for (f in 1..n) {
            if (f == n || states[f] != states[s]) {
                val seg = LocomotionSegment(s, f - 1, states[s])
                if (segs.isNotEmpty() && (f - s) < minLen) {
                    val last = segs.removeAt(segs.size - 1)
                    segs.add(last.copy(end = f - 1))
                } else if (segs.isNotEmpty() && segs.last().state == seg.state) {
                    val last = segs.removeAt(segs.size - 1)
                    segs.add(last.copy(end = f - 1))
                } else segs.add(seg)
                s = f
            }
        }
        var steps = 0
        for (side in listOf(true, false)) for (f in 1 until n) if (clip.contact(f, side) && !clip.contact(f - 1, side)) steps++
        var dist = 0.0
        for (f in 1 until n) dist += hypot(sx[f] - sx[f - 1], sz[f] - sz[f - 1])
        val dur = clip.durationSeconds.coerceAtLeast(1e-6)
        val movingFrames = states.count { it == LocomotionState.WALK || it == LocomotionState.RUN }
        val cadence = if (movingFrames > fps) steps / (movingFrames / fps) * 60.0 else 0.0
        return LocomotionSummary(segs, steps, dist, dist / dur, speed.maxOrNull() ?: 0.0, cadence)
    }
}
