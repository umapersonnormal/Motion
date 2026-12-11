package com.kinetrace.mocap.render

import com.kinetrace.core.export.MannequinMesh
import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Vec3
import com.kinetrace.core.motion.MotionClip
import com.kinetrace.core.skeleton.Side

/** Static data for a skeleton (uploaded once). */
class RenderScene(
    val parents: IntArray,
    val sides: Array<Side>,
    val restPositions: FloatArray,
    /** end-site offset per joint (local, rest frame) or null */
    val endSites: Array<FloatArray?>,
    val mesh: MannequinMesh,
    val trajectory: FloatArray,
    val cameraPos: FloatArray,
    val cameraRot: Quat
) {
    val jointCount get() = parents.size

    companion object {
        fun from(clip: MotionClip): RenderScene {
            val sk = clip.skeleton
            val rest = sk.restPositions()
            val traj = FloatArray(clip.frameCount * 3)
            for (f in 0 until clip.frameCount) { val r = clip.root(f); traj[f * 3] = r.x.toFloat(); traj[f * 3 + 1] = 0.003f; traj[f * 3 + 2] = r.z.toFloat() }
            val cp = clip.meta.cameraPosition
            return RenderScene(
                IntArray(sk.size) { sk.parent(it) },
                Array(sk.size) { sk.joints[it].side },
                FloatArray(sk.size * 3) { i -> rest[i / 3].let { v -> when (i % 3) { 0 -> v.x; 1 -> v.y; else -> v.z } }.toFloat() },
                Array(sk.size) { j -> sk.endSites[j]?.let { floatArrayOf(it.x.toFloat(), it.y.toFloat(), it.z.toFloat()) } },
                MannequinMesh.build(sk),
                traj,
                floatArrayOf(cp.x.toFloat(), cp.y.toFloat(), cp.z.toFloat()),
                clip.meta.cameraRotation
            )
        }
    }
}

data class ViewOptions(
    val showBones: Boolean = true,
    val showJoints: Boolean = true,
    val showMannequin: Boolean = false,
    val showGrid: Boolean = true,
    val showTrajectory: Boolean = true,
    val showContacts: Boolean = true,
    val highlightInferred: Boolean = true,
    val showCamera: Boolean = false
)

/** One pose to draw (global positions/rotations of every joint). */
class RenderFrame(
    val positions: FloatArray,
    val rotations: FloatArray,
    val confidence: FloatArray,
    val contactLeft: Boolean,
    val contactRight: Boolean,
    val selectedJoint: Int,
    val frameIndex: Int
) {
    fun pos(j: Int) = Vec3(positions[j * 3].toDouble(), positions[j * 3 + 1].toDouble(), positions[j * 3 + 2].toDouble())

    companion object {
        fun from(clip: MotionClip, root: Vec3, local: Array<Quat>, frame: Int, selected: Int): RenderFrame {
            val (p, r) = clip.skeleton.forwardKinematics(root, local)
            val n = p.size
            val pos = FloatArray(n * 3); val rot = FloatArray(n * 4); val conf = FloatArray(n)
            for (j in 0 until n) {
                pos[j * 3] = p[j].x.toFloat(); pos[j * 3 + 1] = p[j].y.toFloat(); pos[j * 3 + 2] = p[j].z.toFloat()
                rot[j * 4] = r[j].w.toFloat(); rot[j * 4 + 1] = r[j].x.toFloat(); rot[j * 4 + 2] = r[j].y.toFloat(); rot[j * 4 + 3] = r[j].z.toFloat()
                conf[j] = clip.confidence(frame, j)
            }
            return RenderFrame(pos, rot, conf, clip.contact(frame, true), clip.contact(frame, false), selected, frame)
        }
    }
}
