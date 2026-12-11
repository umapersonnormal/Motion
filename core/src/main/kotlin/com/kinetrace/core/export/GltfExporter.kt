package com.kinetrace.core.export

import com.kinetrace.core.motion.MotionClip
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * glTF 2.0 binary (GLB) exporter: joint node hierarchy (rest offsets as translations), a skin with
 * inverse bind matrices, an optional rigidly skinned mannequin mesh, and one animation with LINEAR
 * rotation samplers for every joint plus root translation.
 * Units: metres, Y-up, character faces +Z (glTF convention).
 */
object GltfExporter {

    data class Options(val includeMesh: Boolean = true, val animationName: String = "KineTraceCapture")

    private class Bin {
        val out = ByteArrayOutputStream()
        fun align() { while (out.size() % 4 != 0) out.write(0) }
        fun floats(a: FloatArray): Pair<Int, Int> {
            align(); val off = out.size()
            val bb = ByteBuffer.allocate(a.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            for (v in a) bb.putFloat(v)
            out.write(bb.array()); return off to a.size * 4
        }
        fun ushorts(a: IntArray): Pair<Int, Int> {
            align(); val off = out.size()
            val bb = ByteBuffer.allocate(a.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            for (v in a) bb.putShort(v.toShort())
            out.write(bb.array()); return off to a.size * 2
        }
        fun uints(a: IntArray): Pair<Int, Int> {
            align(); val off = out.size()
            val bb = ByteBuffer.allocate(a.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            for (v in a) bb.putInt(v)
            out.write(bb.array()); return off to a.size * 4
        }
        fun ubytes(a: IntArray): Pair<Int, Int> {
            align(); val off = out.size()
            for (v in a) out.write(v and 0xFF)
            return off to a.size
        }
    }

    fun writeGlb(clip: MotionClip, output: OutputStream, options: Options = Options()) {
        val sk = clip.skeleton
        val J = sk.size
        val bin = Bin()
        val bufferViews = ArrayList<Map<String, Any?>>()
        val accessors = ArrayList<Map<String, Any?>>()

        fun view(range: Pair<Int, Int>, target: Int? = null): Int {
            bufferViews.add(mapOf("buffer" to 0, "byteOffset" to range.first, "byteLength" to range.second, "target" to target))
            return bufferViews.size - 1
        }
        fun accessor(view: Int, componentType: Int, count: Int, type: String, min: List<Number>? = null, max: List<Number>? = null, normalized: Boolean? = null): Int {
            accessors.add(mapOf("bufferView" to view, "componentType" to componentType, "count" to count, "type" to type, "min" to min, "max" to max, "normalized" to normalized))
            return accessors.size - 1
        }

        // ---- nodes -----------------------------------------------------------------------------
        val nodes = ArrayList<Map<String, Any?>>()
        for (j in 0 until J) {
            val o = sk.restOffsets[j]
            val children = sk.childrenOf[j]
            nodes.add(mapOf(
                "name" to sk.name(j),
                "translation" to listOf(o.x, o.y, o.z),
                "children" to children.ifEmpty { null }
            ))
        }
        val armatureNode = J
        nodes.add(mapOf("name" to "Armature", "children" to listOf(0)))
        val sceneNodes = arrayListOf(armatureNode)

        // ---- skin -------------------------------------------------------------------------------
        val rest = sk.restPositions()
        val ibm = FloatArray(J * 16)
        for (j in 0 until J) {
            // column-major inverse bind matrix = translation(-restPos)
            val o = j * 16
            ibm[o] = 1f; ibm[o + 5] = 1f; ibm[o + 10] = 1f; ibm[o + 15] = 1f
            ibm[o + 12] = (-rest[j].x).toFloat(); ibm[o + 13] = (-rest[j].y).toFloat(); ibm[o + 14] = (-rest[j].z).toFloat()
        }
        val ibmAcc = accessor(view(bin.floats(ibm)), 5126, J, "MAT4")
        val skins = listOf(mapOf("name" to "KineTraceSkin", "joints" to (0 until J).toList(), "skeleton" to 0, "inverseBindMatrices" to ibmAcc))

        // ---- mesh -------------------------------------------------------------------------------
        var meshes: List<Map<String, Any?>>? = null
        var materials: List<Map<String, Any?>>? = null
        if (options.includeMesh) {
            val m = MannequinMesh.build(sk)
            val vc = m.vertexCount
            var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
            for (i in 0 until vc) {
                minX = minOf(minX, m.positions[i * 3]); maxX = maxOf(maxX, m.positions[i * 3])
                minY = minOf(minY, m.positions[i * 3 + 1]); maxY = maxOf(maxY, m.positions[i * 3 + 1])
                minZ = minOf(minZ, m.positions[i * 3 + 2]); maxZ = maxOf(maxZ, m.positions[i * 3 + 2])
            }
            val posAcc = accessor(view(bin.floats(m.positions), 34962), 5126, vc, "VEC3", listOf(minX, minY, minZ), listOf(maxX, maxY, maxZ))
            val nrmAcc = accessor(view(bin.floats(m.normals), 34962), 5126, vc, "VEC3")
            val jointsAttr = IntArray(vc * 4); val weights = FloatArray(vc * 4)
            for (i in 0 until vc) { jointsAttr[i * 4] = m.joints[i]; weights[i * 4] = 1f }
            val jntAcc = if (J <= 255) accessor(view(bin.ubytes(jointsAttr), 34962), 5121, vc, "VEC4")
            else accessor(view(bin.ushorts(jointsAttr), 34962), 5123, vc, "VEC4")
            val wAcc = accessor(view(bin.floats(weights), 34962), 5126, vc, "VEC4")
            val idxAcc = if (vc < 65535) accessor(view(bin.ushorts(m.indices), 34963), 5123, m.indices.size, "SCALAR")
            else accessor(view(bin.uints(m.indices), 34963), 5125, m.indices.size, "SCALAR")
            materials = listOf(mapOf(
                "name" to "Mannequin",
                "pbrMetallicRoughness" to mapOf("baseColorFactor" to listOf(0.62, 0.66, 0.72, 1.0), "metallicFactor" to 0.0, "roughnessFactor" to 0.55)
            ))
            meshes = listOf(mapOf("name" to "Mannequin", "primitives" to listOf(mapOf(
                "attributes" to mapOf("POSITION" to posAcc, "NORMAL" to nrmAcc, "JOINTS_0" to jntAcc, "WEIGHTS_0" to wAcc),
                "indices" to idxAcc, "material" to 0, "mode" to 4
            ))))
            nodes.add(mapOf("name" to "Body", "mesh" to 0, "skin" to 0))
            sceneNodes.add(nodes.size - 1)
        }

        // ---- animation --------------------------------------------------------------------------
        val n = clip.frameCount
        val samplers = ArrayList<Map<String, Any?>>()
        val channels = ArrayList<Map<String, Any?>>()
        if (n > 0) {
            val times = FloatArray(n) { (it / clip.fps).toFloat() }
            val timeAcc = accessor(view(bin.floats(times)), 5126, n, "SCALAR", listOf(times.first()), listOf(times.last()))
            val tr = FloatArray(n * 3) { clip.rootPositions[it] }
            val trAcc = accessor(view(bin.floats(tr)), 5126, n, "VEC3")
            samplers.add(mapOf("input" to timeAcc, "output" to trAcc, "interpolation" to "LINEAR"))
            channels.add(mapOf("sampler" to samplers.size - 1, "target" to mapOf("node" to 0, "path" to "translation")))
            for (j in 0 until J) {
                val rot = FloatArray(n * 4)
                var prev: com.kinetrace.core.math.Quat? = null
                for (f in 0 until n) {
                    var q = clip.rotation(f, j)
                    if (prev != null) q = q.alignedTo(prev)
                    prev = q
                    // glTF quaternion order: x, y, z, w
                    rot[f * 4] = q.x.toFloat(); rot[f * 4 + 1] = q.y.toFloat(); rot[f * 4 + 2] = q.z.toFloat(); rot[f * 4 + 3] = q.w.toFloat()
                }
                val rAcc = accessor(view(bin.floats(rot)), 5126, n, "VEC4")
                samplers.add(mapOf("input" to timeAcc, "output" to rAcc, "interpolation" to "LINEAR"))
                channels.add(mapOf("sampler" to samplers.size - 1, "target" to mapOf("node" to j, "path" to "rotation")))
            }
        }
        bin.align()
        val binBytes = bin.out.toByteArray()

        val gltf = linkedMapOf<String, Any?>(
            "asset" to mapOf("version" to "2.0", "generator" to "KineTrace Mocap", "extras" to mapOf(
                "fps" to clip.fps, "depthIsInferred" to true, "source" to clip.meta.sourceName
            )),
            "scene" to 0,
            "scenes" to listOf(mapOf("name" to "Scene", "nodes" to sceneNodes)),
            "nodes" to nodes,
            "skins" to skins,
            "meshes" to meshes,
            "materials" to materials,
            "animations" to if (n > 0) listOf(mapOf("name" to options.animationName, "samplers" to samplers, "channels" to channels)) else null,
            "accessors" to accessors,
            "bufferViews" to bufferViews,
            "buffers" to listOf(mapOf("byteLength" to binBytes.size))
        )
        var jsonBytes = Json.stringify(gltf).toByteArray(Charsets.UTF_8)
        val pad = (4 - jsonBytes.size % 4) % 4
        if (pad > 0) jsonBytes = jsonBytes + ByteArray(pad) { ' '.code.toByte() }
        val total = 12 + 8 + jsonBytes.size + 8 + binBytes.size
        val header = ByteBuffer.allocate(12 + 8).order(ByteOrder.LITTLE_ENDIAN)
        header.putInt(0x46546C67).putInt(2).putInt(total)
        header.putInt(jsonBytes.size).putInt(0x4E4F534A)
        output.write(header.array())
        output.write(jsonBytes)
        val binHeader = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putInt(binBytes.size).putInt(0x004E4942)
        output.write(binHeader.array())
        output.write(binBytes)
        output.flush()
    }
}
