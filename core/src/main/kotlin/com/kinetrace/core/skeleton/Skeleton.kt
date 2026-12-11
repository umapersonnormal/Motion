package com.kinetrace.core.skeleton

import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Vec3

/**
 * Skeleton with a concrete rest pose (T-pose, Y-up, character facing +Z, metres).
 * Rest orientation of every joint is identity: a joint's local rotation is relative to the rest pose,
 * which is exactly the BVH convention and maps directly to glTF node rotations.
 */
class Skeleton(
    val joints: List<JointDef>,
    /** Offset of each joint from its parent in the rest pose (root: rest position of the hips). */
    val restOffsets: Array<Vec3>,
    /** End-site offsets for leaf joints (used by BVH and bone visualisation). */
    val endSites: Map<Int, Vec3>
) {
    val size get() = joints.size

    init {
        require(restOffsets.size == joints.size)
        for ((i, j) in joints.withIndex()) require(j.parent < i) { "joints must be topologically ordered" }
    }

    fun parent(j: Int) = joints[j].parent
    fun name(j: Int) = joints[j].name
    val childrenOf: List<List<Int>> by lazy { joints.indices.map { p -> joints.indices.filter { joints[it].parent == p } } }

    /** Rest pose global positions. */
    fun restPositions(): Array<Vec3> {
        val out = Array(size) { Vec3.ZERO }
        for (j in 0 until size) {
            val p = parent(j)
            out[j] = if (p < 0) restOffsets[j] else out[p] + restOffsets[j]
        }
        return out
    }

    /** Forward kinematics; [localRotations] relative to rest; returns global positions and rotations. */
    fun forwardKinematics(rootPosition: Vec3, localRotations: Array<Quat>, outPos: Array<Vec3>, outRot: Array<Quat>) {
        for (j in 0 until size) {
            val p = parent(j)
            if (p < 0) {
                outRot[j] = localRotations[j]
                outPos[j] = rootPosition
            } else {
                outRot[j] = outRot[p] * localRotations[j]
                outPos[j] = outPos[p] + outRot[p].rotate(restOffsets[j])
            }
        }
    }

    fun forwardKinematics(rootPosition: Vec3, localRotations: Array<Quat>): Pair<Array<Vec3>, Array<Quat>> {
        val pos = Array(size) { Vec3.ZERO }
        val rot = Array(size) { Quat.IDENTITY }
        forwardKinematics(rootPosition, localRotations, pos, rot)
        return pos to rot
    }

    /** Length of the bone from joint j to its first child (or end site). */
    fun boneLength(j: Int): Double {
        val c = childrenOf[j].firstOrNull()
        return when {
            c != null -> restOffsets[c].length()
            endSites[j] != null -> endSites.getValue(j).length()
            else -> 0.0
        }
    }

    /** Total rest height (top of head end-site to lowest foot point). */
    fun restHeight(): Double {
        val rp = restPositions()
        var maxY = Double.NEGATIVE_INFINITY; var minY = Double.POSITIVE_INFINITY
        for (j in 0 until size) {
            maxY = maxOf(maxY, rp[j].y); minY = minOf(minY, rp[j].y)
            endSites[j]?.let { maxY = maxOf(maxY, (rp[j] + it).y); minY = minOf(minY, (rp[j] + it).y) }
        }
        return maxY - minY
    }
}
