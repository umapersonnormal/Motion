package com.kinetrace.core.ik

import com.kinetrace.core.filtering.SignalOps
import com.kinetrace.core.math.Stats
import com.kinetrace.core.motion.MotionClip
import com.kinetrace.core.skeleton.HumanSkeleton
import kotlin.math.abs
import kotlin.math.hypot

/**
 * How well the character stands on the ground:
 *  - [slide]: mean horizontal speed of planted feet (m/s);
 *  - [plantedDrift]: mean over contacts of the largest horizontal distance a planted foot moves away from where
 *    it landed (m);
 *  - [soleHeight]: median |height of the sole| of planted feet above the floor y = 0 (m): floating or sinking;
 *  - [stillRootDrift]: while both feet stay planted, how far the hips wander horizontally, beyond what the legs
 *    allow (m per second);
 *  - [airborne]: fraction of frames with no foot on the ground.
 */
data class GroundMetrics(val slide: Double, val plantedDrift: Double, val soleHeight: Double, val stillRootDrift: Double, val airborne: Double) {
    override fun toString() = "slide %.3f m/s, planted drift %.1f cm, sole %.1f cm, still root drift %.1f cm/s, airborne %.0f%%"
        .format(slide, plantedDrift * 100, soleHeight * 100, stillRootDrift * 100, airborne * 100)

    companion object {
        const val ANKLE_ABOVE_SOLE = 0.07
        const val TOE_ABOVE_SOLE = 0.02

        fun soleY(ankleY: Double, toeY: Double) = minOf(ankleY - ANKLE_ABOVE_SOLE, toeY - TOE_ABOVE_SOLE)

        fun measure(clip: MotionClip): GroundMetrics {
            val n = clip.frameCount
            val t = FootContactDetector.footTracks(clip)
            val drifts = ArrayList<Double>(); val soles = ArrayList<Double>()
            for (s in 0 until 2) {
                val c = BooleanArray(n) { clip.contact(it, s == 0) }
                for (run in SignalOps.runs(c)) {
                    val a = t.ankle[s][run.first]
                    drifts.add(run.maxOf { hypot(t.ankle[s][it].x - a.x, t.ankle[s][it].z - a.z) })
                    for (f in run) soles.add(abs(soleY(t.ankle[s][f].y, t.toe[s][f].y)))
                }
            }
            // still: both feet planted for the whole window; root speed beyond the foot motion
            var still = 0.0; var stillFrames = 0
            for (f in 1 until n) {
                if (!(clip.contact(f, true) && clip.contact(f, false) && clip.contact(f - 1, true) && clip.contact(f - 1, false))) continue
                val r0 = clip.root(f - 1); val r1 = clip.root(f)
                // feet move with the root when they slide; legs bending is fine: count the part of root
                // motion that the planted feet also show (the body as a whole drifting)
                val fx = (t.ankle[0][f].x - t.ankle[0][f - 1].x + t.ankle[1][f].x - t.ankle[1][f - 1].x) / 2
                val fz = (t.ankle[0][f].z - t.ankle[0][f - 1].z + t.ankle[1][f].z - t.ankle[1][f - 1].z) / 2
                still += hypot(fx, fz); stillFrames++
                if (r0 == r1) continue
            }
            var air = 0
            for (f in 0 until n) if (!clip.contact(f, true) && !clip.contact(f, false)) air++
            return GroundMetrics(
                slide = FootContactDetector.slideMetric(clip),
                plantedDrift = if (drifts.isEmpty()) 0.0 else drifts.average(),
                soleHeight = if (soles.isEmpty()) 0.0 else Stats.median(soles),
                stillRootDrift = if (stillFrames == 0) 0.0 else still / stillFrames * clip.fps,
                airborne = if (n == 0) 0.0 else air.toDouble() / n
            )
        }
    }
}
