package com.kinetrace.mmd.anim

import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Vec3
import com.kinetrace.mmd.format.BoneKey
import com.kinetrace.mmd.format.MmdMotion
import com.kinetrace.mmd.format.MorphKey
import com.kinetrace.mmd.io.LeReader
import com.kinetrace.mmd.model.MmdModel

/** A VMD/VPD motion bound to a model by (truncated) bone and morph names. */
class MotionBinding(val model: MmdModel, val motion: MmdMotion) {
    private val boneTracks: Array<List<BoneKey>?> = Array(model.bones.size) { i ->
        val n = model.bones[i].name
        motion.bones[n] ?: motion.bones[LeReader.vmdKey(n, 15)]
    }
    private val morphTracks: Array<List<MorphKey>?> = Array(model.morphs.size) { i ->
        val n = model.morphs[i].name
        motion.morphs[n] ?: motion.morphs[LeReader.vmdKey(n, 15)]
    }
    private val ikBones = model.bones.withIndex().filter { it.value.isIk }.map { it.index }

    fun hasMorphTrack(i: Int) = morphTracks.getOrNull(i) != null

    val boundBones get() = boneTracks.count { it != null }
    val boundMorphs get() = morphTracks.count { it != null }
    val unboundBoneNames get() = motion.bones.keys.filter { k -> model.bones.none { it.name == k || LeReader.vmdKey(it.name, 15) == k } }

    /** Writes the sampled pose at [frame] (30 fps frames, fractional allowed) into the runtime inputs. */
    fun apply(frame: Float, rt: MmdRuntime) {
        for (i in boneTracks.indices) {
            val tr = boneTracks[i]
            if (tr == null) { rt.animT[i] = Vec3.ZERO; rt.animR[i] = Quat.IDENTITY; continue }
            sampleBone(tr, frame, i, rt)
        }
        for (i in morphTracks.indices) {
            val tr = morphTracks[i] ?: continue
            rt.morphWeights[i] = sampleMorph(tr, frame)
        }
        if (motion.ik.isNotEmpty()) {
            val k = findKey(motion.ik.size, frame) { motion.ik[it].frame }
            val key = motion.ik[maxOf(k, 0)]
            for (b in ikBones) {
                val n = model.bones[b].name
                val e = key.enabled[n] ?: key.enabled[LeReader.vmdKey(n, 20)]
                if (e != null) rt.ikEnabled[b] = e
            }
        }
    }

    private fun sampleBone(tr: List<BoneKey>, frame: Float, i: Int, rt: MmdRuntime) {
        val k = findKey(tr.size, frame) { tr[it].frame }
        if (k < 0) { rt.animT[i] = tr[0].position; rt.animR[i] = tr[0].rotation; return }
        if (k >= tr.size - 1) { rt.animT[i] = tr[k].position; rt.animR[i] = tr[k].rotation; return }
        val a = tr[k]; val b = tr[k + 1]
        val t = ((frame - a.frame) / (b.frame - a.frame)).coerceIn(0f, 1f)
        rt.animT[i] = Vec3(
            lerp(a.position.x, b.position.x, b.ix.eval(t)),
            lerp(a.position.y, b.position.y, b.iy.eval(t)),
            lerp(a.position.z, b.position.z, b.iz.eval(t)))
        rt.animR[i] = Quat.slerp(a.rotation, b.rotation, b.ir.eval(t).toDouble())
    }

    private fun sampleMorph(tr: List<MorphKey>, frame: Float): Float {
        val k = findKey(tr.size, frame) { tr[it].frame }
        if (k < 0) return tr[0].weight
        if (k >= tr.size - 1) return tr[k].weight
        val a = tr[k]; val b = tr[k + 1]
        val t = ((frame - a.frame) / (b.frame - a.frame)).coerceIn(0f, 1f)
        return a.weight + (b.weight - a.weight) * t
    }

    private fun lerp(a: Double, b: Double, t: Float) = a + (b - a) * t

    companion object {
        /** Index of the last key with frame <= [frame], or -1 if [frame] is before the first key. */
        inline fun findKey(n: Int, frame: Float, f: (Int) -> Int): Int {
            var lo = 0; var hi = n - 1; var ans = -1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (f(mid) <= frame) { ans = mid; lo = mid + 1 } else hi = mid - 1
            }
            return ans
        }
    }
}
