package com.kinetrace.mmd.anim

import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Vec3
import com.kinetrace.mmd.model.MmdModel
import com.kinetrace.mmd.model.MmdMorph
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2

/** Hook used by the runtime to run rigid-body simulation between the two bone passes. */
interface PhysicsHook {
    /** Called after the before-physics bones are posed; must write world transforms of physics-driven bones. */
    fun step(rt: MmdRuntime, dt: Float)
    /** Bones whose world transform the simulation owns. */
    val drivenBones: BooleanArray
}

/**
 * Evaluates an MMD model's pose: bone morphs, animation, append (付与) rotation/translation, CCD IK with
 * axis limits, deform layers and the after-physics pass, plus vertex/UV/material morphs.
 *
 * All math is done in MMD's own coordinate space; the renderer mirrors Z when drawing.
 */
class MmdRuntime(val model: MmdModel) {
    private val bones = model.bones
    val boneCount = bones.size

    // ---- inputs
    val animT = Array(boneCount) { Vec3.ZERO }
    val animR = Array(boneCount) { Quat.IDENTITY }
    val morphWeights = FloatArray(model.morphs.size)
    val ikEnabled = BooleanArray(boneCount) { true }

    // ---- bone state
    private val morphT = Array(boneCount) { Vec3.ZERO }
    private val morphR = Array(boneCount) { Quat.IDENTITY }
    private val ikR = Array(boneCount) { Quat.IDENTITY }
    private val appendT = Array(boneCount) { Vec3.ZERO }
    private val appendR = Array(boneCount) { Quat.IDENTITY }
    val localT = Array(boneCount) { Vec3.ZERO }
    val localR = Array(boneCount) { Quat.IDENTITY }
    val worldPos = Array(boneCount) { bones[it].position }
    val worldRot = Array(boneCount) { Quat.IDENTITY }
    /** Rest offset of each bone from its parent. */
    private val restOffset = Array(boneCount) { i ->
        val p = bones[i].parent
        if (p in 0 until boneCount) bones[i].position - bones[p].position else bones[i].position
    }
    private val children: Array<IntArray> = Array(boneCount) { i -> bones.indices.filter { bones[it].parent == i }.toIntArray() }
    private val order: IntArray = bones.indices.sortedWith(compareBy<Int>({ if (bones[it].afterPhysics) 1 else 0 }, { bones[it].layer }, { it })).toIntArray()
    private val validParent = BooleanArray(boneCount) { bones[it].parent in 0 until boneCount && bones[it].parent != it }

    // IK chain state
    private class ChainState { var prev = Vec3.ZERO; var plane = 0.0; var saved = Quat.IDENTITY }
    private val chainState = HashMap<Int, Array<ChainState>>()

    // ---- morph outputs
    val effectiveWeights = FloatArray(model.morphs.size)
    val positions: FloatArray = model.positions.copyOf()
    val uvs: FloatArray = model.uvs.copyOf()
    /** Incremented whenever [positions] or [uvs] change, so the renderer can re-upload. */
    var geometryVersion = 0; private set
    private val vertexMorphs = model.morphs.withIndex().filter { it.value is MmdMorph.Vertex }.map { it.index }
    private val uvMorphs = model.morphs.withIndex().filter { (it.value as? MmdMorph.Uv)?.channel == 0 }.map { it.index }
    private val morphVerts: IntArray = vertexMorphs.flatMap { (model.morphs[it] as MmdMorph.Vertex).vertices.toList() }.distinct().toIntArray()
    private val morphUvVerts: IntArray = uvMorphs.flatMap { (model.morphs[it] as MmdMorph.Uv).vertices.toList() }.distinct().toIntArray()
    private val lastVertexWeights = FloatArray(model.morphs.size) { Float.NaN }

    /** Per material: 28 multiplicative factors then 28 additive offsets (PMX material morph layout). */
    val materialMorph = FloatArray(model.materials.size * 56)

    // ------------------------------------------------------------------------------------------

    fun resetPose() {
        for (i in 0 until boneCount) { animT[i] = Vec3.ZERO; animR[i] = Quat.IDENTITY; ikEnabled[i] = true }
        morphWeights.fill(0f)
    }

    /** Full update: morphs, bones before physics, physics (optional), bones after physics. */
    fun update(physics: PhysicsHook? = null, dt: Float = 1f / 30f) {
        applyMorphs()
        updateBones(afterPhysics = false)
        if (physics != null) {
            physics.step(this, dt)
            refreshAfterPhysics(physics.drivenBones)
        }
        updateBones(afterPhysics = true)
    }

    // ---- bones

    private fun updateBones(afterPhysics: Boolean) {
        if (!afterPhysics) for (i in 0 until boneCount) ikR[i] = Quat.IDENTITY
        for (i in order) {
            if (bones[i].afterPhysics != afterPhysics) continue
            computeLocal(i)
            computeWorld(i)
        }
        for (i in order) {
            if (bones[i].afterPhysics != afterPhysics) continue
            val b = bones[i]
            if (b.appendParent in 0 until boneCount && (b.appendRotate || b.appendTranslate)) {
                computeAppend(i); computeLocal(i); updateSubtree(i)
            }
            if (b.isIk && b.ik != null && ikEnabled[i]) solveIk(i)
        }
    }

    private fun computeLocal(i: Int) {
        val b = bones[i]
        var t = animT[i] + morphT[i]
        if (b.appendTranslate) t += appendT[i]
        var r = animR[i] * morphR[i]
        r = ikR[i] * r
        if (b.appendRotate) r = r * appendR[i]
        localT[i] = t; localR[i] = r
    }

    private fun computeWorld(i: Int) {
        val off = restOffset[i] + localT[i]
        if (validParent[i]) {
            val p = bones[i].parent
            worldRot[i] = (worldRot[p] * localR[i]).normalized()
            worldPos[i] = worldPos[p] + worldRot[p].rotate(off)
        } else {
            worldRot[i] = localR[i]
            worldPos[i] = off
        }
    }

    private fun updateSubtree(i: Int, skip: BooleanArray? = null) {
        computeWorld(i)
        for (c in children[i]) if (skip == null || !skip[c]) updateSubtree(c, skip)
    }

    private fun computeAppend(i: Int) {
        val b = bones[i]; val s = b.appendParent; val sb = bones[s]
        if (b.appendRotate) {
            var q = if (b.appendLocal) animR[s] * morphR[s] else localR[s]
            if (b.appendLocal && ikEnabled[s]) q = ikR[s] * q
            appendR[i] = Quat.slerp(Quat.IDENTITY, q, b.appendRatio.toDouble())
        }
        if (b.appendTranslate) {
            val t = if (b.appendLocal) animT[s] + morphT[s] else localT[s]
            appendT[i] = t * b.appendRatio.toDouble()
        }
        @Suppress("UNUSED_VARIABLE") val unused = sb
    }

    /** After the simulation wrote physics-driven bones, recompute the bones that hang below them. */
    private fun refreshAfterPhysics(driven: BooleanArray) {
        val dirty = BooleanArray(boneCount)
        for (i in order) {
            if (bones[i].afterPhysics) continue
            if (driven[i]) {
                // local transform as seen from the (possibly moved) parent, for append consumers
                if (validParent[i]) {
                    val p = bones[i].parent
                    val inv = worldRot[p].conjugate()
                    localR[i] = (inv * worldRot[i]).normalized()
                    localT[i] = inv.rotate(worldPos[i] - worldPos[p]) - restOffset[i]
                }
                dirty[i] = true
            } else if (validParent[i] && dirty[bones[i].parent]) {
                computeWorld(i); dirty[i] = true
            }
        }
    }

    // ---- IK (CCD with MMD-style axis limits; single-axis links use a plane solver)

    private fun solveIk(ikBone: Int) {
        val ik = bones[ikBone].ik!!
        val target = ik.target
        if (target !in 0 until boneCount) return
        val links = ik.links.filter { it.bone in 0 until boneCount }
        val st = chainState.getOrPut(ikBone) { Array(links.size) { ChainState() } }
        for ((k, l) in links.withIndex()) {
            st[k].prev = Vec3.ZERO; st[k].plane = 0.0
            ikR[l.bone] = Quat.IDENTITY; computeLocal(l.bone)
        }
        if (links.isEmpty()) return
        updateSubtree(links.last().bone)
        var best = Double.MAX_VALUE
        val limit = ik.limitAngle.toDouble()
        for (it in 0 until ik.loopCount.coerceIn(1, 1000)) {
            for ((k, l) in links.withIndex()) {
                val node = l.bone
                if (node == target) continue
                if (l.hasLimit) {
                    val mn = l.min; val mx = l.max
                    if ((mn.x != 0.0 || mx.x != 0.0) && (mn.y == 0.0 || mx.y == 0.0) && (mn.z == 0.0 || mx.z == 0.0)) { solvePlane(it, ikBone, target, node, st[k], 0, mn.x, mx.x, limit); continue }
                    if ((mn.y != 0.0 || mx.y != 0.0) && (mn.x == 0.0 || mx.x == 0.0) && (mn.z == 0.0 || mx.z == 0.0)) { solvePlane(it, ikBone, target, node, st[k], 1, mn.y, mx.y, limit); continue }
                    if ((mn.z != 0.0 || mx.z != 0.0) && (mn.x == 0.0 || mx.x == 0.0) && (mn.y == 0.0 || mx.y == 0.0)) { solvePlane(it, ikBone, target, node, st[k], 2, mn.z, mx.z, limit); continue }
                }
                val inv = worldRot[node].conjugate()
                val ikVec = inv.rotate(worldPos[ikBone] - worldPos[node]).normalized(Vec3.ZERO)
                val tgVec = inv.rotate(worldPos[target] - worldPos[node]).normalized(Vec3.ZERO)
                val dot = (tgVec dot ikVec).coerceIn(-1.0, 1.0)
                var angle = acos(dot)
                if (Math.toDegrees(angle) < 1e-3) continue
                angle = angle.coerceIn(-limit, limit)
                val axis = (tgVec cross ikVec)
                if (axis.lengthSq() < 1e-20) continue
                val rot = Quat.axisAngle(axis.normalized(), angle)
                val base = animR[node] * morphR[node]
                var chainRot = ikR[node] * base * rot
                if (l.hasLimit) {
                    val e = decomposeXyz(chainRot, st[k].prev)
                    var c = Vec3(e.x.coerceIn(l.min.x, l.max.x), e.y.coerceIn(l.min.y, l.max.y), e.z.coerceIn(l.min.z, l.max.z))
                    val p = st[k].prev
                    c = Vec3((c.x - p.x).coerceIn(-limit, limit) + p.x, (c.y - p.y).coerceIn(-limit, limit) + p.y, (c.z - p.z).coerceIn(-limit, limit) + p.z)
                    chainRot = Quat.axisAngle(Vec3.UNIT_X, c.x) * Quat.axisAngle(Vec3.UNIT_Y, c.y) * Quat.axisAngle(Vec3.UNIT_Z, c.z)
                    st[k].prev = c
                }
                ikR[node] = (chainRot * base.conjugate()).normalized()
                computeLocal(node); updateSubtree(node)
            }
            val d = (worldPos[target] - worldPos[ikBone]).length()
            if (d < best) {
                best = d
                for ((k, l) in links.withIndex()) st[k].saved = ikR[l.bone]
            } else {
                for ((k, l) in links.withIndex()) { ikR[l.bone] = st[k].saved; computeLocal(l.bone) }
                updateSubtree(links.last().bone)
                break
            }
        }
    }

    private fun solvePlane(iteration: Int, ikBone: Int, target: Int, node: Int, st: ChainState, axisIdx: Int, mn: Double, mx: Double, limit: Double) {
        val axis = when (axisIdx) { 0 -> Vec3.UNIT_X; 1 -> Vec3.UNIT_Y; else -> Vec3.UNIT_Z }
        val inv = worldRot[node].conjugate()
        val ikVec = inv.rotate(worldPos[ikBone] - worldPos[node]).normalized(Vec3.ZERO)
        val tgVec = inv.rotate(worldPos[target] - worldPos[node]).normalized(Vec3.ZERO)
        val dot = (tgVec dot ikVec).coerceIn(-1.0, 1.0)
        val angle = acos(dot).coerceIn(-limit, limit)
        val d1 = Quat.axisAngle(axis, angle).rotate(tgVec) dot ikVec
        val d2 = Quat.axisAngle(axis, -angle).rotate(tgVec) dot ikVec
        var a = st.plane + if (d1 > d2) angle else -angle
        if (iteration == 0 && (a < mn || a > mx)) {
            if (-a > mn && -a < mx) a = -a
            else {
                val half = (mn + mx) * 0.5
                if (abs(half - a) > abs(half + a)) a = -a
            }
        }
        a = a.coerceIn(mn, mx)
        st.plane = a
        ikR[node] = (Quat.axisAngle(axis, a) * (animR[node] * morphR[node]).conjugate()).normalized()
        computeLocal(node); updateSubtree(node)
    }

    /** Euler angles for R = Rx * Ry * Rz, choosing the solution closest to [prev] near gimbal lock. */
    private fun decomposeXyz(q: Quat, prev: Vec3): Vec3 {
        val m = q.toMat3()
        val sy = m.m02.coerceIn(-1.0, 1.0)
        val y = asin(sy)
        return if (abs(sy) < 0.9999) {
            Vec3(atan2(-m.m12, m.m22), y, atan2(-m.m01, m.m00))
        } else {
            // gimbal lock: keep previous X, solve Z
            val x = prev.x
            Vec3(x, y, atan2(m.m10, m.m11) - if (sy > 0) x else -x)
        }
    }

    // ---- morphs

    private fun applyMorphs() {
        val morphs = model.morphs
        System.arraycopy(morphWeights, 0, effectiveWeights, 0, morphWeights.size)
        for ((i, m) in morphs.withIndex()) {
            if (m is MmdMorph.Group && morphWeights[i] != 0f) {
                for (k in m.morphs.indices) {
                    val c = m.morphs[k]
                    if (c in morphs.indices && morphs[c] !is MmdMorph.Group) effectiveWeights[c] += morphWeights[i] * m.weights[k]
                }
            }
        }
        // bone morphs
        for (i in 0 until boneCount) { morphT[i] = Vec3.ZERO; morphR[i] = Quat.IDENTITY }
        for ((i, m) in morphs.withIndex()) {
            val w = effectiveWeights[i]
            if (m !is MmdMorph.Bone || w == 0f) continue
            for (k in m.bones.indices) {
                val b = m.bones[k]; if (b !in 0 until boneCount) continue
                morphT[b] = morphT[b] + m.translations[k] * w.toDouble()
                morphR[b] = (Quat.slerp(Quat.IDENTITY, m.rotations[k], w.toDouble()) * morphR[b]).normalized()
            }
        }
        // vertex + uv morphs (only recomputed when a weight changed)
        var changed = false
        for (i in vertexMorphs) if (effectiveWeights[i] != lastVertexWeights[i]) changed = true
        for (i in uvMorphs) if (effectiveWeights[i] != lastVertexWeights[i]) changed = true
        if (changed) {
            val base = model.positions
            for (v in morphVerts) { positions[v * 3] = base[v * 3]; positions[v * 3 + 1] = base[v * 3 + 1]; positions[v * 3 + 2] = base[v * 3 + 2] }
            for (i in vertexMorphs) {
                val w = effectiveWeights[i]; lastVertexWeights[i] = w
                if (w == 0f) continue
                val m = morphs[i] as MmdMorph.Vertex
                for (k in m.vertices.indices) {
                    val v = m.vertices[k]
                    positions[v * 3] += m.offsets[k * 3] * w; positions[v * 3 + 1] += m.offsets[k * 3 + 1] * w; positions[v * 3 + 2] += m.offsets[k * 3 + 2] * w
                }
            }
            val baseUv = model.uvs
            for (v in morphUvVerts) { uvs[v * 2] = baseUv[v * 2]; uvs[v * 2 + 1] = baseUv[v * 2 + 1] }
            for (i in uvMorphs) {
                val w = effectiveWeights[i]; lastVertexWeights[i] = w
                if (w == 0f) continue
                val m = morphs[i] as MmdMorph.Uv
                for (k in m.vertices.indices) { val v = m.vertices[k]; uvs[v * 2] += m.offsets[k * 4] * w; uvs[v * 2 + 1] += m.offsets[k * 4 + 1] * w }
            }
            geometryVersion++
        }
        // material morphs
        val nMat = model.materials.size
        for (mi in 0 until nMat) { val o = mi * 56; materialMorph.fill(1f, o, o + 28); materialMorph.fill(0f, o + 28, o + 56) }
        for ((i, m) in morphs.withIndex()) {
            val w = effectiveWeights[i]
            if (m !is MmdMorph.Material || w == 0f) continue
            for (e in m.entries) {
                val targets = if (e.material in 0 until nMat) e.material..e.material else 0 until nMat
                for (mi in targets) {
                    val o = mi * 56
                    if (e.additive) for (k in 0 until 28) materialMorph[o + 28 + k] += e.values[k] * w
                    else for (k in 0 until 28) materialMorph[o + k] *= 1f + (e.values[k] - 1f) * w
                }
            }
        }
    }

    // ---- outputs for skinning

    /**
     * Writes, per bone, the skinning transform as 3 rows of a 3x4 matrix followed by the rotation quaternion
     * (x, y, z, w): 16 floats per bone.
     */
    fun writeSkinning(out: FloatArray) {
        for (i in 0 until boneCount) {
            val q = worldRot[i]
            val m = q.toMat3()
            val t = worldPos[i] - q.rotate(bones[i].position)
            val o = i * 16
            out[o] = m.m00.toFloat(); out[o + 1] = m.m01.toFloat(); out[o + 2] = m.m02.toFloat(); out[o + 3] = t.x.toFloat()
            out[o + 4] = m.m10.toFloat(); out[o + 5] = m.m11.toFloat(); out[o + 6] = m.m12.toFloat(); out[o + 7] = t.y.toFloat()
            out[o + 8] = m.m20.toFloat(); out[o + 9] = m.m21.toFloat(); out[o + 10] = m.m22.toFloat(); out[o + 11] = t.z.toFloat()
            out[o + 12] = q.x.toFloat(); out[o + 13] = q.y.toFloat(); out[o + 14] = q.z.toFloat(); out[o + 15] = q.w.toFloat()
        }
    }

    /** Ik rotation currently applied to a bone (for tests/debug). */
    fun ikRotation(i: Int): Quat = ikR[i]
}
