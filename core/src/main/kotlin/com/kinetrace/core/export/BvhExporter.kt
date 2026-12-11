package com.kinetrace.core.export

import com.kinetrace.core.math.Vec3
import com.kinetrace.core.motion.MotionClip
import java.io.Writer
import java.util.Locale

/**
 * Biovision Hierarchy (BVH) writer. Rest pose = T-pose with identity joint orientations, Y-up, character
 * facing +Z. Rotation channels use Z X Y order (R = Rz * Rx * Ry), the de-facto standard read by Blender,
 * MotionBuilder, Unity/Unreal importers and Godot plugins. Euler angles are unwrapped for continuity.
 */
object BvhExporter {

    data class Options(val unitScale: Double = 100.0 /* metres -> centimetres */, val decimals: Int = 4)

    fun dfsOrder(clip: MotionClip): List<Int> {
        val out = ArrayList<Int>()
        fun visit(j: Int) { out.add(j); clip.skeleton.childrenOf[j].forEach { visit(it) } }
        clip.skeleton.joints.indices.filter { clip.skeleton.parent(it) < 0 }.forEach { visit(it) }
        return out
    }

    fun write(clip: MotionClip, out: Writer, options: Options = Options()) {
        val sk = clip.skeleton
        val s = options.unitScale
        val fmt = "%.${options.decimals}f"
        fun f(v: Double) = String.format(Locale.US, fmt, v)
        fun v3(v: Vec3) = "${f(v.x * s)} ${f(v.y * s)} ${f(v.z * s)}"
        val sb = StringBuilder()
        sb.append("HIERARCHY\n")
        fun writeJoint(j: Int, depth: Int) {
            val ind = "\t".repeat(depth)
            val isRoot = sk.parent(j) < 0
            sb.append(ind).append(if (isRoot) "ROOT " else "JOINT ").append(sk.name(j)).append('\n')
            sb.append(ind).append("{\n")
            sb.append(ind).append("\tOFFSET ").append(if (isRoot) "0.0000 0.0000 0.0000" else v3(sk.restOffsets[j])).append('\n')
            if (isRoot) sb.append(ind).append("\tCHANNELS 6 Xposition Yposition Zposition Zrotation Xrotation Yrotation\n")
            else sb.append(ind).append("\tCHANNELS 3 Zrotation Xrotation Yrotation\n")
            val ch = sk.childrenOf[j]
            if (ch.isEmpty()) {
                val end = sk.endSites[j] ?: (sk.restOffsets[j].normalized() * 0.03)
                sb.append(ind).append("\tEnd Site\n").append(ind).append("\t{\n")
                sb.append(ind).append("\t\tOFFSET ").append(v3(end)).append('\n')
                sb.append(ind).append("\t}\n")
            } else ch.forEach { writeJoint(it, depth + 1) }
            sb.append(ind).append("}\n")
        }
        sk.joints.indices.filter { sk.parent(it) < 0 }.forEach { writeJoint(it, 0) }
        out.write(sb.toString())
        sb.setLength(0)

        out.write("MOTION\n")
        out.write("Frames: ${clip.frameCount}\n")
        out.write("Frame Time: ${String.format(Locale.US, "%.7f", 1.0 / clip.fps)}\n")
        val order = dfsOrder(clip)
        val prev = DoubleArray(order.size * 3)
        for (fr in 0 until clip.frameCount) {
            val r = clip.root(fr)
            sb.append(v3(r))
            for ((k, j) in order.withIndex()) {
                val (z, x, y) = clip.rotation(fr, j).toEulerZXY()
                val e = doubleArrayOf(z, x, y)
                for (a in 0 until 3) {
                    var v = e[a]
                    if (fr > 0) {
                        val p = prev[k * 3 + a]
                        while (v - p > 180.0) v -= 360.0
                        while (v - p < -180.0) v += 360.0
                    }
                    prev[k * 3 + a] = v
                    sb.append(' ').append(f(v))
                }
            }
            sb.append('\n')
            if (sb.length > 1 shl 16) { out.write(sb.toString()); sb.setLength(0) }
        }
        out.write(sb.toString())
        out.flush()
    }
}
