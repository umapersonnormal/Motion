package com.kinetrace.mocap.render

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Interleaved position+normal triangle meshes for instanced drawing. */
class SimpleMesh(val vertices: FloatArray, val indices: ShortArray)

object Meshes {
    fun sphere(rings: Int = 10, segments: Int = 16): SimpleMesh {
        val v = ArrayList<Float>(); val idx = ArrayList<Short>()
        for (r in 0..rings) {
            val phi = PI * r / rings
            for (s in 0..segments) {
                val th = 2 * PI * s / segments
                val x = (sin(phi) * cos(th)).toFloat(); val y = cos(phi).toFloat(); val z = (sin(phi) * sin(th)).toFloat()
                v.add(x); v.add(y); v.add(z); v.add(x); v.add(y); v.add(z)
            }
        }
        val st = segments + 1
        for (r in 0 until rings) for (s in 0 until segments) {
            val a = r * st + s; val b = a + st
            idx.add(a.toShort()); idx.add(b.toShort()); idx.add((a + 1).toShort())
            idx.add((a + 1).toShort()); idx.add(b.toShort()); idx.add((b + 1).toShort())
        }
        return SimpleMesh(v.toFloatArray(), idx.toShortArray())
    }

    /**
     * Classic "bone" shape: an elongated octahedron along +Y from 0 (joint) to 1 (child), widest at 0.18.
     * Flat-shaded so the direction of each bone is readable.
     */
    fun bone(): SimpleMesh {
        val w = 0.5f; val m = 0.18f
        val ring = arrayOf(floatArrayOf(w, m, 0f), floatArrayOf(0f, m, w), floatArrayOf(-w, m, 0f), floatArrayOf(0f, m, -w))
        val base = floatArrayOf(0f, 0f, 0f); val tip = floatArrayOf(0f, 1f, 0f)
        val v = ArrayList<Float>(); val idx = ArrayList<Short>()
        fun tri(a: FloatArray, b: FloatArray, c: FloatArray) {
            val ux = b[0] - a[0]; val uy = b[1] - a[1]; val uz = b[2] - a[2]
            val vx = c[0] - a[0]; val vy = c[1] - a[1]; val vz = c[2] - a[2]
            var nx = uy * vz - uz * vy; var ny = uz * vx - ux * vz; var nz = ux * vy - uy * vx
            val l = kotlin.math.sqrt(nx * nx + ny * ny + nz * nz); nx /= l; ny /= l; nz /= l
            for (p in listOf(a, b, c)) { v.add(p[0]); v.add(p[1]); v.add(p[2]); v.add(nx); v.add(ny); v.add(nz); idx.add((idx.size).toShort()) }
        }
        for (i in 0 until 4) {
            val a = ring[i]; val b = ring[(i + 1) % 4]
            tri(base, b, a)
            tri(a, b, tip)
        }
        return SimpleMesh(v.toFloatArray(), idx.toShortArray())
    }

    /** Flat disc in the XZ plane (radius 1), facing +Y. */
    fun disc(segments: Int = 24): SimpleMesh {
        val v = arrayListOf(0f, 0f, 0f, 0f, 1f, 0f)
        val idx = ArrayList<Short>()
        for (s in 0..segments) {
            val th = 2 * PI * s / segments
            v.addAll(listOf(cos(th).toFloat(), 0f, sin(th).toFloat(), 0f, 1f, 0f))
        }
        for (s in 1..segments) { idx.add(0); idx.add((s + 1).toShort()); idx.add(s.toShort()) }
        return SimpleMesh(v.toFloatArray(), idx.toShortArray())
    }
}
