package com.kinetrace.core

import com.kinetrace.core.export.BvhFile
import com.kinetrace.core.ik.FootContactDetector
import com.kinetrace.core.ik.GroundMetrics
import com.kinetrace.core.math.Vec3
import com.kinetrace.core.motion.MotionClip
import com.kinetrace.core.skeleton.HumanSkeleton
import com.kinetrace.core.skeleton.Skeleton
import java.io.File
import com.kinetrace.core.reconstruction.Pose3DReconstructor
import com.kinetrace.core.ik.FootLocker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Test

/** A KineTrace BVH (centimetres, HumanSkeleton names) back into a clip, to measure the user's real captures. */
fun clipFromBvh(file: File): MotionClip {
    val b = file.reader().use { BvhFile.parse(it) }
    val H = HumanSkeleton
    val idx = b.names.map { H.indexOf(it) ?: error("unknown joint $it") }
    val offsets = Array(H.count) { Vec3.ZERO }
    for ((bi, hi) in idx.withIndex()) offsets[hi] = b.offsets[bi] / 100.0
    val sk = Skeleton(H.joints, offsets, emptyMap())
    val fps = 1.0 / b.frameTime
    val c = MotionClip(sk, fps, b.frames.size)
    for (f in b.frames.indices) {
        c.setRoot(f, b.rootPosition(f) / 100.0 + offsets[H.HIPS])
        for ((bi, hi) in idx.withIndex()) c.setRotation(f, hi, b.localRotation(f, bi))
    }
    return c
}

/** How much the correction changed the motion: root shift, hip sway over the feet, leg shape. */
fun preservation(a: MotionClip, b: MotionClip): String {
    val H = HumanSkeleton
    var maxShift = 0.0; var maxShiftY = 0.0; var atY = -1
    val swayA = ArrayList<Double>(); val swayB = ArrayList<Double>()
    var kneeDiff = 0.0; var kneeMax = 0.0
    for (f in 0 until a.frameCount) {
        val ra = a.root(f); val rb = b.root(f)
        maxShift = maxOf(maxShift, kotlin.math.hypot(rb.x - ra.x, rb.z - ra.z)); if (kotlin.math.abs(rb.y - ra.y) > maxShiftY) { maxShiftY = kotlin.math.abs(rb.y - ra.y); atY = f }
        val (pa, _) = a.pose(f); val (pb, _) = b.pose(f)
        // hips relative to the middle of the feet (horizontal): sway over the feet
        fun rel(p: Array<Vec3>) = p[H.HIPS] - Vec3.mid(p[H.foot(true)], p[H.foot(false)])
        swayA.add(rel(pa).x); swayB.add(rel(pb).x)
        for (l in listOf(true, false)) {
            fun knee(p: Array<Vec3>) = Math.toDegrees(kotlin.math.acos(((p[H.upLeg(l)] - p[H.leg(l)]).normalized() dot (p[H.foot(l)] - p[H.leg(l)]).normalized()).coerceIn(-1.0, 1.0)))
            val d = kotlin.math.abs(knee(pa) - knee(pb)); kneeDiff += d; kneeMax = maxOf(kneeMax, d)
        }
    }
    fun range(v: List<Double>) = (v.sorted()[v.size * 95 / 100] - v.sorted()[v.size * 5 / 100]) * 100
    val air = (maxOf(0, atY - 3)..minOf(a.frameCount - 1, atY + 3)).joinToString("") { if (b.contact(it, true) || b.contact(it, false)) "c" else "-" }
    return "[max vertical at frame $atY of ${a.frameCount}, contacts around: $air] root shifted up to %.1f cm sideways / %.1f cm vertically; hip sway over the feet %.1f -> %.1f cm (5-95%% range); knee angle change mean %.1f° max %.1f°"
        .format(maxShift * 100, maxShiftY * 100, range(swayA), range(swayB), kneeDiff / (2 * a.frameCount), kneeMax)
}

/** Precision / recall of detected contacts against the synthetic ground truth. */
fun contactAccuracy(c: MotionClip, scene: SyntheticScene): String {
    var tp = 0; var fp = 0; var fn = 0
    for (s in 0 until 2) for (f in 0 until minOf(c.frameCount, scene.gtContacts[s].size)) {
        val d = c.contact(f, s == 0); val g = scene.gtContacts[s][f]
        if (d && g) tp++ else if (d) fp++ else if (g) fn++
    }
    return "precision %.2f recall %.2f".format(tp.toDouble() / maxOf(1, tp + fp), tp.toDouble() / maxOf(1, tp + fn))
}

/** Lowest sole of each frame (m above the floor). */
fun lowestSoles(c: MotionClip): DoubleArray {
    val t = FootContactDetector.footTracks(c)
    return DoubleArray(c.frameCount) { f -> minOf(GroundMetrics.soleY(t.ankle[0][f].y, t.toe[0][f].y), GroundMetrics.soleY(t.ankle[1][f].y, t.toe[1][f].y)) }
}

/** Frames that belong to a stretch without contact no longer than a real jump (with contact on one side). */
fun inShortFlight(c: MotionClip): BooleanArray {
    val n = c.frameCount
    val air = BooleanArray(n) { !c.contact(it, true) && !c.contact(it, false) }
    val out = BooleanArray(n)
    for (run in com.kinetrace.core.filtering.SignalOps.runs(air))
        if (run.count() <= (com.kinetrace.core.ik.FootLocker.MAX_FLIGHT_SECONDS * c.fps).toInt() && (run.first > 0 || run.last < n - 1)) for (f in run) out[f] = true
    return out
}

class GroundingTest {
    /** Real videos: planted feet do not slide, the body never floats outside a short jump and never sinks. */
    @Test fun realVideosStandOnTheFloor() {
        for (name in listOf("warrior.ktcap", "people-detection.ktcap", "face-demographics-walking.ktcap", "openpose.ktcap")) {
            val c = Pose3DReconstructor().reconstruct(Fixtures.capture(name))
            val m = GroundMetrics.measure(c)
            val soles = lowestSoles(c); val flight = inShortFlight(c)
            val floating = soles.indices.count { !flight[it] && soles[it] > 0.03 }
            val sinking = soles.count { it < -0.01 }
            println("GROUND $name: $m; frames floating $floating, below the floor $sinking")
            assertTrue("[$name] slide ${m.slide}", m.slide < 0.02)
            assertTrue("[$name] planted drift ${m.plantedDrift}", m.plantedDrift < 0.01)
            assertEquals("[$name] floating frames", 0, floating)
            assertEquals("[$name] frames below the floor", 0, sinking)
        }
    }

    /** Dancing in place with noisy landmarks: the feet stay put and the hips keep swaying like the ground truth. */
    @Test fun dancingInPlaceDoesNotDrift() {
        val scene = SyntheticScene(inPlace = true, worldNoise = 0.015, pixelNoise = 2.0, seconds = 6.0)
        val c = Pose3DReconstructor().reconstruct(scene.capture())
        val m = GroundMetrics.measure(c)
        println("GROUND dance in place: $m; contacts ${contactAccuracy(c, scene)}")
        assertTrue(m.stillRootDrift < 0.005)
        assertTrue(m.plantedDrift < 0.005)
        // the feet stay where the ground truth has them (whole-body drift would move them)
        val t = FootContactDetector.footTracks(c)
        val g = FootContactDetector.footTracks(scene.gtClip)
        var worst = 0.0
        for (f in 0 until c.frameCount) for (s in 0 until 2) {
            val d = (t.ankle[s][f] - t.ankle[s][0]) - (g.ankle[s][f] - g.ankle[s][0])
            worst = maxOf(worst, kotlin.math.hypot(d.x, d.z))
        }
        // hip sway relative to the feet is kept
        fun sway(cl: MotionClip) = (0 until cl.frameCount).map { f -> val (p, _) = cl.pose(f); (p[HumanSkeleton.HIPS] - Vec3.mid(p[HumanSkeleton.L_FOOT], p[HumanSkeleton.R_FOOT])).x }
        fun range(v: List<Double>) = v.max() - v.min()
        println("GROUND dance in place: feet moved at most %.1f cm; hip sway %.1f cm (ground truth %.1f cm)".format(worst * 100, range(sway(c)) * 100, range(sway(scene.gtClip)) * 100))
        assertTrue(worst < 0.02)
        assertEquals(range(sway(scene.gtClip)), range(sway(c)), 0.03)
    }

    @Test fun walkingContactsMatchGroundTruth() {
        val scene = SyntheticScene(worldNoise = 0.015, pixelNoise = 2.0)
        val c = Pose3DReconstructor().reconstruct(scene.capture())
        val acc = contactAccuracy(c, scene)
        println("GROUND synthetic walk: ${GroundMetrics.measure(c)}; contacts $acc")
        val (p, r) = Regex("precision ([0-9.]+) recall ([0-9.]+)").find(acc)!!.destructured
        assertTrue(p.toDouble() > 0.9 && r.toDouble() > 0.9)
    }

    /**
     * The user's own captures (KineTrace BVH exports, not committed; KT_USER_BVH): after grounding the body no
     * longer drifts while both feet are planted, and the dance itself is unchanged.
     */
    @Test fun userCaptures() {
        val dir = System.getProperty("kt.userBvh")?.takeIf { it.isNotBlank() }?.let(::File)
        Assume.assumeTrue("KT_USER_BVH not set", dir != null && dir.isDirectory)
        for (f in dir!!.listFiles { x -> x.extension == "bvh" }!!.sorted()) {
            val c = clipFromBvh(f)
            FootContactDetector.detect(c)
            val before = GroundMetrics.measure(c)
            val orig = c.copy()
            FootLocker.apply(c)
            val after = GroundMetrics.measure(c)
            val p = preservation(orig, c)
            println("GROUND user ${f.name}: $before\n       -> $after\n       $p")
            assertTrue(after.stillRootDrift < 0.005 && after.slide < 0.01)
            val (s0, s1) = Regex("hip sway over the feet ([0-9.]+) -> ([0-9.]+)").find(p)!!.destructured
            assertEquals(s0.toDouble(), s1.toDouble(), 1.0)
        }
    }
}
