package com.kinetrace.core.export

import com.kinetrace.core.math.Vec3
import com.kinetrace.core.skeleton.BodyPart
import com.kinetrace.core.skeleton.HumanSkeleton
import com.kinetrace.core.skeleton.Skeleton
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Procedural, rigidly-skinned low-poly human body built from capsules along the bones of a skeleton
 * in its rest pose. Used as the "human model" view in the app and as the mesh embedded in GLB exports
 * (so the animation can be previewed in any glTF viewer). Vertices are in rest (bind) space.
 */
class MannequinMesh(
    val positions: FloatArray,
    val normals: FloatArray,
    /** One joint index per vertex (rigid skinning). */
    val joints: IntArray,
    val indices: IntArray
) {
    val vertexCount get() = joints.size

    companion object {
        private const val SEG = 12
        private const val HEMI = 3

        fun build(sk: Skeleton): MannequinMesh {
            val H = HumanSkeleton
            val rest = sk.restPositions()
            val scale = (sk.restHeight() / 1.75).coerceIn(0.5, 1.5)
            val pos = ArrayList<Float>(); val nrm = ArrayList<Float>(); val jnt = ArrayList<Int>(); val idx = ArrayList<Int>()

            fun capsule(a: Vec3, b: Vec3, ra: Double, rb: Double, joint: Int) {
                val axisV = b - a
                val len = axisV.length()
                if (len < 1e-5) return
                val ax = axisV / len
                val helper = if (kotlin.math.abs(ax.y) < 0.9) Vec3.UNIT_Y else Vec3.UNIT_X
                val u = (ax cross helper).normalized()
                val v = ax cross u
                data class Ring(val center: Vec3, val radius: Double, val nAxis: Double, val nRad: Double)
                val rings = ArrayList<Ring>()
                for (k in 0..HEMI) { // hemisphere at a: from pole to equator
                    val phi = -PI / 2 + (PI / 2) * k / HEMI
                    rings.add(Ring(a + ax * (ra * sin(phi)), ra * cos(phi), sin(phi), cos(phi)))
                }
                for (k in 0..HEMI) {
                    val phi = (PI / 2) * k / HEMI
                    rings.add(Ring(b + ax * (rb * sin(phi)), rb * cos(phi), sin(phi), cos(phi)))
                }
                val base = jnt.size
                for (r in rings) for (s in 0..SEG) {
                    val t = 2 * PI * s / SEG
                    val dir = u * cos(t) + v * sin(t)
                    val p = r.center + dir * r.radius
                    val n = (dir * r.nRad + ax * r.nAxis).normalized()
                    pos.add(p.x.toFloat()); pos.add(p.y.toFloat()); pos.add(p.z.toFloat())
                    nrm.add(n.x.toFloat()); nrm.add(n.y.toFloat()); nrm.add(n.z.toFloat())
                    jnt.add(joint)
                }
                val stride = SEG + 1
                for (ri in 0 until rings.size - 1) for (s in 0 until SEG) {
                    val i0 = base + ri * stride + s; val i1 = i0 + 1; val i2 = i0 + stride; val i3 = i2 + 1
                    idx.add(i0); idx.add(i2); idx.add(i1)
                    idx.add(i1); idx.add(i2); idx.add(i3)
                }
            }

            fun radius(j: Int): Pair<Double, Double> {
                val part = sk.joints[j].part
                val r = when {
                    j == H.HIPS -> 0.11 to 0.12
                    j == H.SPINE -> 0.12 to 0.13
                    j == H.SPINE1 -> 0.13 to 0.14
                    j == H.SPINE2 -> 0.14 to 0.07
                    j == H.NECK -> 0.05 to 0.05
                    j == H.L_SHOULDER || j == H.R_SHOULDER -> 0.05 to 0.055
                    j == H.L_ARM || j == H.R_ARM -> 0.05 to 0.042
                    j == H.L_FOREARM || j == H.R_FOREARM -> 0.04 to 0.03
                    j == H.L_UPLEG || j == H.R_UPLEG -> 0.075 to 0.055
                    j == H.L_LEG || j == H.R_LEG -> 0.05 to 0.038
                    part == BodyPart.FINGER -> 0.0095 to 0.0085
                    part == BodyPart.FOOT -> 0.035 to 0.03
                    else -> 0.03 to 0.03
                }
                return r.first * scale to r.second * scale
            }

            for (j in 0 until sk.size) {
                if (j == H.HEAD) continue
                val part = sk.joints[j].part
                val children = sk.childrenOf[j]
                val target: Vec3? = when {
                    j == H.L_HAND || j == H.R_HAND -> null
                    children.isNotEmpty() -> rest[children.first()]
                    sk.endSites[j] != null -> rest[j] + sk.endSites.getValue(j)
                    else -> null
                }
                val (ra, rb) = radius(j)
                if (target != null) capsule(rest[j], target, ra, rb, j)
                if (j == H.HIPS) capsule(rest[H.L_UPLEG], rest[H.R_UPLEG], 0.085 * scale, 0.085 * scale, j)
                if (j == H.SPINE2) capsule(rest[H.L_SHOULDER] + Vec3(0.0, -0.02, 0.0), rest[H.R_SHOULDER] + Vec3(0.0, -0.02, 0.0), 0.075 * scale, 0.075 * scale, j)
                if (j == H.L_HAND || j == H.R_HAND) {
                    // palm: from wrist to the middle of the knuckles
                    val si = if (j == H.L_HAND) 0 else 1
                    val k1 = rest[H.FINGERS[si][1][0]]; val k4 = rest[H.FINGERS[si][4][0]]
                    capsule(rest[j], Vec3.mid(k1, k4), 0.028 * scale, 0.03 * scale, j)
                }
                if (part == BodyPart.FOOT && sk.childrenOf[j].isNotEmpty()) {
                    // heel
                    capsule(rest[j] + Vec3(0.0, -0.03 * scale, -0.04 * scale), rest[j] + Vec3(0.0, -0.02 * scale, 0.0), 0.035 * scale, 0.035 * scale, j)
                }
            }
            // head: elongated capsule centred on the head bone
            val headTop = rest[H.HEAD] + (sk.endSites[H.HEAD] ?: Vec3(0.0, 0.2, 0.0))
            val hr = 0.085 * scale
            capsule(rest[H.HEAD] + Vec3(0.0, 0.01, 0.01), headTop - Vec3(0.0, hr * 0.7, -0.01), hr, hr * 0.95, H.HEAD)

            return MannequinMesh(pos.toFloatArray(), nrm.toFloatArray(), jnt.toIntArray(), idx.toIntArray())
        }
    }
}
