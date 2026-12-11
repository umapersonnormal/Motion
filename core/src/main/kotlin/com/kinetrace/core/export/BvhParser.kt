package com.kinetrace.core.export

import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Vec3
import java.io.Reader

/** Minimal BVH reader (any channel order) used to verify exports and to re-import BVH files. */
class BvhFile(
    val names: List<String>,
    val parents: IntArray,
    val offsets: List<Vec3>,
    val channels: List<List<String>>,
    val frameTime: Double,
    val frames: List<DoubleArray>
) {
    /** Local rotation of joint j at frame f from its Euler channels. */
    fun localRotation(f: Int, j: Int): Quat {
        var q = Quat.IDENTITY
        var c = channelOffset(j)
        for (ch in channels[j]) {
            val v = frames[f][c++]
            val axis = when (ch) { "Xrotation" -> Vec3.UNIT_X; "Yrotation" -> Vec3.UNIT_Y; "Zrotation" -> Vec3.UNIT_Z; else -> null }
            if (axis != null) q = q * Quat.axisAngle(axis, Math.toRadians(v))
        }
        return q
    }

    fun rootPosition(f: Int): Vec3 {
        var x = 0.0; var y = 0.0; var z = 0.0
        var c = channelOffset(0)
        for (ch in channels[0]) {
            val v = frames[f][c++]
            when (ch) { "Xposition" -> x = v; "Yposition" -> y = v; "Zposition" -> z = v }
        }
        return Vec3(x, y, z) + offsets[0]
    }

    private val channelStart: IntArray by lazy {
        val a = IntArray(names.size); var acc = 0
        for (j in names.indices) { a[j] = acc; acc += channels[j].size }
        a
    }

    fun channelOffset(j: Int) = channelStart[j]

    /** Global joint positions at frame f (same units as the file). */
    fun globalPositions(f: Int): Array<Vec3> {
        val pos = Array(names.size) { Vec3.ZERO }
        val rot = Array(names.size) { Quat.IDENTITY }
        for (j in names.indices) {
            val p = parents[j]
            val lr = localRotation(f, j)
            if (p < 0) { pos[j] = rootPosition(f); rot[j] = lr }
            else { pos[j] = pos[p] + rot[p].rotate(offsets[j]); rot[j] = rot[p] * lr }
        }
        return pos
    }

    companion object {
        fun parse(reader: Reader): BvhFile {
            val tokens = reader.readText().split(Regex("\\s+")).filter { it.isNotEmpty() }
            var i = 0
            fun next() = tokens[i++]
            require(next() == "HIERARCHY")
            val names = ArrayList<String>(); val parents = ArrayList<Int>(); val offsets = ArrayList<Vec3>(); val channels = ArrayList<List<String>>()
            val stack = ArrayList<Int>()
            var pendingEnd = false
            while (true) {
                val t = next()
                when (t) {
                    "ROOT", "JOINT" -> {
                        names.add(next()); parents.add(stack.lastOrNull() ?: -1); offsets.add(Vec3.ZERO); channels.add(emptyList())
                    }
                    "End" -> { next(); pendingEnd = true }
                    "{" -> stack.add(if (pendingEnd) -2 else names.size - 1)
                    "}" -> { val top = stack.removeAt(stack.size - 1); if (top == -2) pendingEnd = false }
                    "OFFSET" -> {
                        val v = Vec3(next().toDouble(), next().toDouble(), next().toDouble())
                        if (!pendingEnd) offsets[names.size - 1] = v
                    }
                    "CHANNELS" -> { val n = next().toInt(); channels[names.size - 1] = List(n) { next() } }
                    "MOTION" -> break
                }
                // End-site braces push -2 so parents of following joints resolve correctly.
                if (stack.isNotEmpty() && stack.last() == -2 && t == "{") Unit
            }
            // fix parent indices that were captured while an End Site was on the stack (never happens for valid files)
            require(next() == "Frames:")
            val nFrames = next().toInt()
            require(next() == "Frame"); require(next() == "Time:")
            val ft = next().toDouble()
            val total = channels.sumOf { it.size }
            val frames = ArrayList<DoubleArray>(nFrames)
            repeat(nFrames) { frames.add(DoubleArray(total) { next().toDouble() }) }
            return BvhFile(names, parents.toIntArray(), offsets, channels, ft, frames)
        }
    }
}
