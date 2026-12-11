package com.kinetrace.core.editor

import com.kinetrace.core.filtering.QuatFilters
import com.kinetrace.core.filtering.SignalOps
import com.kinetrace.core.ik.FootContactDetector
import com.kinetrace.core.ik.FootLocker
import com.kinetrace.core.ik.TwoBoneIK
import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Vec3
import com.kinetrace.core.motion.ClipSnapshot
import com.kinetrace.core.motion.LocomotionAnalyzer
import com.kinetrace.core.motion.MotionClip
import com.kinetrace.core.skeleton.HumanSkeleton
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos

enum class Effector(val label: String) {
    LEFT_HAND("Mão esquerda"), RIGHT_HAND("Mão direita"), LEFT_FOOT("Pé esquerdo"), RIGHT_FOOT("Pé direito");

    /** (root, mid, end) joints of the IK chain. */
    fun chain(): Triple<Int, Int, Int> {
        val H = HumanSkeleton
        return when (this) {
            LEFT_HAND -> Triple(H.L_ARM, H.L_FOREARM, H.L_HAND)
            RIGHT_HAND -> Triple(H.R_ARM, H.R_FOREARM, H.R_HAND)
            LEFT_FOOT -> Triple(H.L_UPLEG, H.L_LEG, H.L_FOOT)
            RIGHT_FOOT -> Triple(H.R_UPLEG, H.R_LEG, H.R_FOOT)
        }
    }
}

data class EditKey(val frame: Int, val joint: Int, val label: String)

/**
 * Non-destructive-feeling editing of a reconstructed clip with full undo/redo. Every operation records
 * the affected frame range before and after the change. Edits made by hand are marked as keys.
 */
class MotionEditor(val clip: MotionClip) {
    private val original: MotionClip = clip.copy()

    private class Record(val label: String, val before: ClipSnapshot, var after: ClipSnapshot?, val keysBefore: List<EditKey>, var keysAfter: List<EditKey>?)

    private val undoStack = ArrayDeque<Record>()
    private val redoStack = ArrayDeque<Record>()
    private val _keys = ArrayList<EditKey>()
    val keys: List<EditKey> get() = _keys
    var maxUndo = 40

    val canUndo get() = undoStack.isNotEmpty()
    val canRedo get() = redoStack.isNotEmpty()
    val undoLabel get() = undoStack.lastOrNull()?.label
    val redoLabel get() = redoStack.lastOrNull()?.label

    private inline fun <T> edit(label: String, start: Int, end: Int, block: () -> T): T {
        val s = start.coerceIn(0, clip.frameCount - 1); val e = end.coerceIn(s, clip.frameCount - 1)
        val rec = Record(label, clip.snapshot(s, e), null, ArrayList(_keys), null)
        val r = block()
        rec.after = clip.snapshot(s, e)
        rec.keysAfter = ArrayList(_keys)
        undoStack.addLast(rec)
        while (undoStack.size > maxUndo) undoStack.removeFirst()
        redoStack.clear()
        return r
    }

    fun undo(): Boolean {
        val r = undoStack.removeLastOrNull() ?: return false
        clip.restore(r.before)
        _keys.clear(); _keys.addAll(r.keysBefore)
        redoStack.addLast(r)
        return true
    }

    fun redo(): Boolean {
        val r = redoStack.removeLastOrNull() ?: return false
        r.after?.let { clip.restore(it) }
        r.keysAfter?.let { _keys.clear(); _keys.addAll(it) }
        undoStack.addLast(r)
        return true
    }

    /** Raised-cosine falloff weight. */
    private fun falloff(f: Int, center: Int, radius: Int): Double {
        if (radius <= 0) return if (f == center) 1.0 else 0.0
        val d = abs(f - center).toDouble()
        if (d > radius) return 0.0
        return 0.5 * (1 + cos(PI * d / (radius + 1)))
    }

    private fun addKey(frame: Int, joint: Int, label: String) {
        _keys.removeAll { it.frame == frame && it.joint == joint }
        _keys.add(EditKey(frame, joint, label))
        _keys.sortBy { it.frame }
    }

    /** Applies a rotation offset [delta] (expressed in the parent's space) to [joint] around [frame]. */
    fun rotateJoint(frame: Int, joint: Int, delta: Quat, radius: Int) = edit("Rotacionar ${clip.skeleton.name(joint)}", frame - radius, frame + radius) {
        for (f in (frame - radius).coerceAtLeast(0)..(frame + radius).coerceAtMost(clip.frameCount - 1)) {
            val w = falloff(f, frame, radius)
            if (w <= 0) continue
            val d = Quat.slerp(Quat.IDENTITY, delta, w)
            clip.setRotation(f, joint, d * clip.rotation(f, joint))
            clip.setConfidence(f, joint, maxOf(clip.confidence(f, joint), (w * 1.0).toFloat()))
        }
        addKey(frame, joint, "rotação")
    }

    /** Sets the local rotation of a joint at a frame (blending neighbours with falloff). */
    fun setJointRotation(frame: Int, joint: Int, rotation: Quat, radius: Int) {
        val delta = rotation * clip.rotation(frame, joint).conjugate()
        rotateJoint(frame, joint, delta, radius)
    }

    /** Moves the hips by [delta] (metres, world) around [frame]. */
    fun moveRoot(frame: Int, delta: Vec3, radius: Int) = edit("Mover quadril", frame - radius, frame + radius) {
        for (f in (frame - radius).coerceAtLeast(0)..(frame + radius).coerceAtMost(clip.frameCount - 1)) {
            val w = falloff(f, frame, radius)
            if (w > 0) clip.setRoot(f, clip.root(f) + delta * w)
        }
        addKey(frame, HumanSkeleton.HIPS, "posição")
    }

    /**
     * Inverse-kinematics edit: moves a hand/foot by [delta] (world metres) at [frame], solving the
     * two-bone chain for every affected frame. The end joint keeps its global orientation.
     */
    fun moveEffector(frame: Int, effector: Effector, delta: Vec3, radius: Int): Boolean = edit("IK ${effector.label}", frame - radius, frame + radius) {
        val (a, b, c) = effector.chain()
        val pos = Array(clip.jointCount) { Vec3.ZERO }
        val rot = Array(clip.jointCount) { Quat.IDENTITY }
        var reachedCenter = true
        for (f in (frame - radius).coerceAtLeast(0)..(frame + radius).coerceAtMost(clip.frameCount - 1)) {
            val w = falloff(f, frame, radius)
            if (w <= 0) continue
            clip.skeleton.forwardKinematics(clip.root(f), clip.localRotations(f), pos, rot)
            val target = pos[c] + delta * w
            val sol = TwoBoneIK.solve(pos[a], pos[b], pos[c], rot[a], rot[b], target, pole = pos[b])
            if (f == frame) reachedCenter = sol.reached
            val pa = rot[clip.skeleton.parent(a)]
            clip.setRotation(f, a, pa.conjugate() * sol.rootRotation)
            clip.setRotation(f, b, sol.rootRotation.conjugate() * sol.midRotation)
            clip.setRotation(f, c, sol.midRotation.conjugate() * rot[c])
        }
        addKey(frame, c, "IK")
        reachedCenter
    }

    private fun jointsOrAll(joints: Collection<Int>?) = joints ?: (0 until clip.jointCount).toList()

    /** Gaussian smoothing of rotations (and root) inside [start..end]; strength 0..1. */
    fun smooth(start: Int, end: Int, strength: Double, joints: Collection<Int>? = null, includeRoot: Boolean = true) =
        edit("Suavizar", start, end) {
            val sigma = 0.5 + strength.coerceIn(0.0, 1.0) * 0.12 * clip.fps
            val pad = (3 * sigma).toInt() + 1
            val s0 = (start - pad).coerceAtLeast(0); val e0 = (end + pad).coerceAtMost(clip.frameCount - 1)
            for (j in jointsOrAll(joints)) {
                val track = Array(e0 - s0 + 1) { clip.rotation(s0 + it, j) }
                val sm = QuatFilters.gaussianSmooth(track, sigma)
                for (f in start.coerceAtLeast(0)..end.coerceAtMost(clip.frameCount - 1)) clip.setRotation(f, j, sm[f - s0])
            }
            if (includeRoot && (joints == null || HumanSkeleton.HIPS in joints)) {
                for (a in 0 until 3) {
                    val series = DoubleArray(e0 - s0 + 1) { clip.rootPositions[(s0 + it) * 3 + a].toDouble() }
                    val sm = SignalOps.gaussian(series, sigma)
                    for (f in start.coerceAtLeast(0)..end.coerceAtMost(clip.frameCount - 1)) clip.rootPositions[f * 3 + a] = sm[f - s0].toFloat()
                }
            }
        }

    /** Removes high-frequency tremor with an adaptive (One-Euro) filter; strength 0..1. */
    fun removeJitter(start: Int, end: Int, strength: Double, joints: Collection<Int>? = null) = edit("Remover tremores", start, end) {
        val st = strength.coerceIn(0.05, 1.0)
        val minCutoff = 4.0 * (1.0 - st) + 0.6
        val pad = (clip.fps * 0.5).toInt()
        val s0 = (start - pad).coerceAtLeast(0); val e0 = (end + pad).coerceAtMost(clip.frameCount - 1)
        for (j in jointsOrAll(joints)) {
            val track = Array(e0 - s0 + 1) { clip.rotation(s0 + it, j) }
            val f = QuatFilters.oneEuro(track, clip.fps, minCutoff, 0.3)
            for (k in start.coerceAtLeast(0)..end.coerceAtMost(clip.frameCount - 1)) clip.setRotation(k, j, f[k - s0])
        }
    }

    /**
     * Detects physically implausible spikes (angular velocity outliers, i.e. sudden flips) and replaces
     * them by spherical interpolation between the surrounding good frames. Returns number of fixed samples.
     */
    fun fixAnomalies(start: Int, end: Int, maxRunSeconds: Double = 0.3): Int = edit("Corrigir anomalias", start, end) {
        val s = start.coerceAtLeast(0); val e = end.coerceAtMost(clip.frameCount - 1)
        if (e - s < 4) return@edit 0
        var fixed = 0
        val maxRun = (maxRunSeconds * clip.fps).toInt().coerceAtLeast(1)
        for (j in 0 until clip.jointCount) {
            val track = Array(e - s + 1) { clip.rotation(s + it, j) }
            val bad = QuatFilters.repairSpikes(track, clip.fps, maxRun)
            for (m in track.indices) if (bad[m]) {
                clip.setRotation(s + m, j, track[m])
                clip.setConfidence(s + m, j, minOf(clip.confidence(s + m, j), 0.45f))
                fixed++
            }
        }
        fixed
    }

    /** Replaces frames strictly between [start] and [end] by interpolation of the two boundary poses. */
    fun interpolateRange(start: Int, end: Int, joints: Collection<Int>? = null) = edit("Interpolar trecho", start, end) {
        if (end - start < 2) return@edit
        for (f in start + 1 until end) {
            val t = (f - start).toDouble() / (end - start)
            for (j in jointsOrAll(joints)) clip.setRotation(f, j, Quat.slerp(clip.rotation(start, j), clip.rotation(end, j), t))
            if (joints == null || HumanSkeleton.HIPS in joints) clip.setRoot(f, clip.root(start).lerp(clip.root(end), t))
        }
        addKey(start, HumanSkeleton.HIPS, "interp"); addKey(end, HumanSkeleton.HIPS, "interp")
    }

    /** Restores the AI result for [start..end]. */
    fun revertRange(start: Int, end: Int) = edit("Reverter para captura", start, end) {
        val s = start.coerceAtLeast(0); val e = end.coerceAtMost(clip.frameCount - 1)
        clip.restore(original.snapshot(s, e))
        _keys.removeAll { it.frame in s..e }
    }

    /** Re-runs contact detection and foot locking over the whole clip. */
    fun relockFeet(rootStabilization: Double = 0.8) = edit("Travar pés", 0, clip.frameCount - 1) {
        FootContactDetector.detect(clip)
        FootLocker.apply(clip, rootStabilization)
        clip.locomotion = LocomotionAnalyzer.analyze(clip)
    }

    /** Toggles the contact flag of a foot over a range (manual correction of contact detection). */
    fun setContact(start: Int, end: Int, left: Boolean, contact: Boolean) = edit("Editar contato", start, end) {
        for (f in start.coerceAtLeast(0)..end.coerceAtMost(clip.frameCount - 1)) clip.setContact(f, left, contact)
    }
}
