package com.kinetrace.core.export

import com.kinetrace.core.motion.MotionClip
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Binary FBX 7.4 writer (own implementation of the publicly documented node-record format; no Autodesk
 * SDK). Writes a LimbNode skeleton under a Null root and one animation take with Euler XYZ rotation
 * curves per joint and translation curves on the hips. Units: centimetres, Y-up.
 */
object FbxExporter {
    private const val VERSION = 7400
    private const val KTIME_PER_SECOND = 46186158000L

    // ---- low level record encoding ------------------------------------------------------------
    sealed class Prop {
        class I(val v: Int) : Prop()
        class L(val v: Long) : Prop()
        class D(val v: Double) : Prop()
        class F(val v: Float) : Prop()
        class C(val v: Boolean) : Prop()
        class S(val v: String) : Prop()
        class Raw(val v: ByteArray) : Prop()
        class LA(val v: LongArray) : Prop()
        class FA(val v: FloatArray) : Prop()
        class IA(val v: IntArray) : Prop()
        class DA(val v: DoubleArray) : Prop()
    }

    class Node(val name: String, vararg props: Any) {
        val props: List<Prop> = props.map { toProp(it) }
        val children = ArrayList<Node>()
        fun add(n: Node): Node { children.add(n); return n }
        fun node(name: String, vararg p: Any, block: Node.() -> Unit = {}): Node = add(Node(name, *p).apply(block))
    }

    private fun toProp(v: Any): Prop = when (v) {
        is Prop -> v
        is Int -> Prop.I(v)
        is Long -> Prop.L(v)
        is Double -> Prop.D(v)
        is Float -> Prop.F(v)
        is Boolean -> Prop.C(v)
        is String -> Prop.S(v)
        is ByteArray -> Prop.Raw(v)
        is LongArray -> Prop.LA(v)
        is FloatArray -> Prop.FA(v)
        is IntArray -> Prop.IA(v)
        is DoubleArray -> Prop.DA(v)
        else -> error("unsupported FBX property $v")
    }

    private class Out {
        val bytes = ByteArrayOutputStream()
        val pos get() = bytes.size()
        fun u8(v: Int) = bytes.write(v and 0xFF)
        fun i32(v: Int) { val b = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v); bytes.write(b.array()) }
        fun i64(v: Long) { val b = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v); bytes.write(b.array()) }
        fun f64(v: Double) { val b = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putDouble(v); bytes.write(b.array()) }
        fun f32(v: Float) { val b = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(v); bytes.write(b.array()) }
        fun raw(b: ByteArray) = bytes.write(b)
        fun patchI32(at: Int, v: Int) { /* handled by buffer rewrite below */ patches.add(at to v) }
        val patches = ArrayList<Pair<Int, Int>>()
        fun result(): ByteArray {
            val arr = bytes.toByteArray()
            val bb = ByteBuffer.wrap(arr).order(ByteOrder.LITTLE_ENDIAN)
            for ((at, v) in patches) bb.putInt(at, v)
            return arr
        }
    }

    private fun propBytes(p: Prop): ByteArray {
        val o = Out()
        fun arrayHeader(type: Char, count: Int, byteLen: Int) { o.u8(type.code); o.i32(count); o.i32(0); o.i32(byteLen) }
        when (p) {
            is Prop.I -> { o.u8('I'.code); o.i32(p.v) }
            is Prop.L -> { o.u8('L'.code); o.i64(p.v) }
            is Prop.D -> { o.u8('D'.code); o.f64(p.v) }
            is Prop.F -> { o.u8('F'.code); o.f32(p.v) }
            is Prop.C -> { o.u8('C'.code); o.u8(if (p.v) 1 else 0) }
            is Prop.S -> { val b = p.v.toByteArray(Charsets.UTF_8); o.u8('S'.code); o.i32(b.size); o.raw(b) }
            is Prop.Raw -> { o.u8('R'.code); o.i32(p.v.size); o.raw(p.v) }
            is Prop.LA -> { arrayHeader('l', p.v.size, p.v.size * 8); p.v.forEach { o.i64(it) } }
            is Prop.FA -> { arrayHeader('f', p.v.size, p.v.size * 4); p.v.forEach { o.f32(it) } }
            is Prop.IA -> { arrayHeader('i', p.v.size, p.v.size * 4); p.v.forEach { o.i32(it) } }
            is Prop.DA -> { arrayHeader('d', p.v.size, p.v.size * 8); p.v.forEach { o.f64(it) } }
        }
        return o.result()
    }

    private fun writeNode(o: Out, n: Node) {
        val start = o.pos
        o.i32(0) // end offset (patched)
        o.i32(n.props.size)
        val pb = n.props.map { propBytes(it) }
        o.i32(pb.sumOf { it.size })
        val nameB = n.name.toByteArray(Charsets.UTF_8)
        o.u8(nameB.size); o.raw(nameB)
        pb.forEach { o.raw(it) }
        if (n.children.isNotEmpty() || n.props.isEmpty()) {
            n.children.forEach { writeNode(o, it) }
            o.raw(ByteArray(13))
        }
        o.patchI32(start, o.pos)
    }

    // ---- scene construction ------------------------------------------------------------------
    private fun Node.p70(vararg entries: Array<Any>) = node("Properties70") { entries.forEach { node("P", *it) } }
    private fun nameClass(name: String, cls: String) = name + "\u0000\u0001" + cls

    private val FILE_ID = byteArrayOf(0x28, 0xb3.toByte(), 0x2a, 0xeb.toByte(), 0xb6.toByte(), 0x24, 0xcc.toByte(), 0xc2.toByte(),
        0xbf.toByte(), 0xc8.toByte(), 0xb0.toByte(), 0x2a, 0xa9.toByte(), 0x2b, 0xfc.toByte(), 0xf1.toByte())
    private val FOOT_ID = byteArrayOf(0xfa.toByte(), 0xbc.toByte(), 0xab.toByte(), 0x09, 0xd0.toByte(), 0xc8.toByte(), 0xd4.toByte(), 0x66,
        0xb1.toByte(), 0x76, 0xfb.toByte(), 0x83.toByte(), 0x1c, 0xf7.toByte(), 0x26, 0x7e)
    private val FOOT_MAGIC = byteArrayOf(0xf8.toByte(), 0x5a, 0x8c.toByte(), 0x6a, 0xde.toByte(), 0xf5.toByte(), 0xd9.toByte(), 0x7e,
        0xec.toByte(), 0xe9.toByte(), 0x0c, 0xe3.toByte(), 0x75, 0x8f.toByte(), 0x29, 0x0b)

    fun write(clip: MotionClip, output: OutputStream, takeName: String = "KineTraceCapture", includeMesh: Boolean = true) {
        val sk = clip.skeleton
        val J = sk.size
        val n = clip.frameCount
        val cm = 100.0
        val stopTime = ((n - 1).coerceAtLeast(0) * KTIME_PER_SECOND / clip.fps).toLong()
        var nextId = 1_000_000L
        fun id() = nextId++

        val top = ArrayList<Node>()
        top += Node("FBXHeaderExtension").apply {
            node("FBXHeaderVersion", 1003)
            node("FBXVersion", VERSION)
            node("EncryptionType", 0)
            node("CreationTimeStamp") {
                node("Version", 1000); node("Year", 1970); node("Month", 1); node("Day", 1)
                node("Hour", 10); node("Minute", 0); node("Second", 0); node("Millisecond", 0)
            }
            node("Creator", "KineTrace Mocap FBX exporter")
        }
        top += Node("FileId", FILE_ID)
        top += Node("CreationTime", "1970-01-01 10:00:00:000")
        top += Node("Creator", "KineTrace Mocap")
        top += Node("GlobalSettings").apply {
            node("Version", 1000)
            p70(
                arrayOf("UpAxis", "int", "Integer", "", 1),
                arrayOf("UpAxisSign", "int", "Integer", "", 1),
                arrayOf("FrontAxis", "int", "Integer", "", 2),
                arrayOf("FrontAxisSign", "int", "Integer", "", 1),
                arrayOf("CoordAxis", "int", "Integer", "", 0),
                arrayOf("CoordAxisSign", "int", "Integer", "", 1),
                arrayOf("OriginalUpAxis", "int", "Integer", "", 1),
                arrayOf("OriginalUpAxisSign", "int", "Integer", "", 1),
                arrayOf("UnitScaleFactor", "double", "Number", "", 1.0),
                arrayOf("OriginalUnitScaleFactor", "double", "Number", "", 1.0),
                arrayOf("TimeMode", "enum", "", "", 14),
                arrayOf("CustomFrameRate", "double", "Number", "", clip.fps),
                arrayOf("TimeSpanStart", "KTime", "Time", "", 0L),
                arrayOf("TimeSpanStop", "KTime", "Time", "", stopTime)
            )
        }
        val docId = id()
        top += Node("Documents").apply {
            node("Count", 1)
            node("Document", docId, "", "Scene") {
                p70(arrayOf("SourceObject", "object", "", ""), arrayOf("ActiveAnimStackName", "KString", "", "", takeName))
                node("RootNode", 0L)
            }
        }
        top += Node("References")

        val objects = Node("Objects")
        val connections = Node("Connections")
        fun oo(child: Long, parent: Long) = connections.node("C", "OO", child, parent)
        fun op(child: Long, parent: Long, prop: String) = connections.node("C", "OP", child, parent, prop)

        // Root null
        val rootModel = id(); val rootAttr = id()
        objects.node("NodeAttribute", rootAttr, nameClass("KineTrace", "NodeAttribute"), "Null") { node("TypeFlags", "Null") }
        objects.node("Model", rootModel, nameClass("KineTrace", "Model"), "Null") {
            node("Version", 232)
            p70(arrayOf("DefaultAttributeIndex", "int", "Integer", "", 0), arrayOf("InheritType", "enum", "", "", 1))
            node("Shading", true); node("Culling", "CullingOff")
        }
        oo(rootAttr, rootModel); oo(rootModel, 0L)

        val modelIds = LongArray(J)
        for (j in 0 until J) {
            val mid = id(); val aid = id()
            modelIds[j] = mid
            val o = sk.restOffsets[j] * cm
            val r0 = Triple(0.0, 0.0, 0.0) // rest/bind orientation = T-pose; the animation curves drive the motion
            objects.node("NodeAttribute", aid, nameClass(sk.name(j), "NodeAttribute"), "LimbNode") {
                p70(arrayOf("Size", "double", "Number", "", 3.0))
                node("TypeFlags", "Skeleton")
            }
            objects.node("Model", mid, nameClass(sk.name(j), "Model"), "LimbNode") {
                node("Version", 232)
                p70(
                    arrayOf("InheritType", "enum", "", "", 1),
                    arrayOf("DefaultAttributeIndex", "int", "Integer", "", 0),
                    arrayOf("Lcl Translation", "Lcl Translation", "", "A", o.x, o.y, o.z),
                    arrayOf("Lcl Rotation", "Lcl Rotation", "", "A", r0.first, r0.second, r0.third)
                )
                node("Shading", true); node("Culling", "CullingOff")
            }
            oo(aid, mid)
            val parent = sk.parent(j)
            oo(mid, if (parent < 0) rootModel else modelIds[parent])
        }

        // Skinned mannequin mesh (same geometry as the GLB): rigid one-bone-per-vertex skin, bind pose = T-pose.
        var meshObjects = 0
        if (includeMesh) {
            val m = MannequinMesh.build(sk)
            val rest = sk.restPositions()
            val geomId = id(); val meshModelId = id(); val matId = id(); val skinId = id(); val poseId = id()
            val verts = DoubleArray(m.vertexCount * 3) { m.positions[it] * cm }
            val polys = IntArray(m.indices.size) { i -> if (i % 3 == 2) -(m.indices[i] + 1) else m.indices[i] }
            val normals = DoubleArray(m.vertexCount * 3) { m.normals[it].toDouble() }
            objects.node("Geometry", geomId, nameClass("Mannequin", "Geometry"), "Mesh") {
                p70()
                node("GeometryVersion", 124)
                node("Vertices", verts)
                node("PolygonVertexIndex", polys)
                node("LayerElementNormal", 0) {
                    node("Version", 101); node("Name", "")
                    node("MappingInformationType", "ByVertice"); node("ReferenceInformationType", "Direct")
                    node("Normals", normals)
                }
                node("LayerElementMaterial", 0) {
                    node("Version", 101); node("Name", "")
                    node("MappingInformationType", "AllSame"); node("ReferenceInformationType", "IndexToDirect")
                    node("Materials", intArrayOf(0))
                }
                node("Layer", 0) {
                    node("Version", 100)
                    node("LayerElement") { node("Type", "LayerElementNormal"); node("TypedIndex", 0) }
                    node("LayerElement") { node("Type", "LayerElementMaterial"); node("TypedIndex", 0) }
                }
            }
            objects.node("Model", meshModelId, nameClass("Mannequin", "Model"), "Mesh") {
                node("Version", 232)
                p70(arrayOf("DefaultAttributeIndex", "int", "Integer", "", 0), arrayOf("InheritType", "enum", "", "", 1))
                node("Shading", true); node("Culling", "CullingOff")
            }
            objects.node("Material", matId, nameClass("Mannequin", "Material"), "") {
                node("Version", 102); node("ShadingModel", "phong"); node("MultiLayer", 0)
                p70(
                    arrayOf("DiffuseColor", "Color", "", "A", 0.62, 0.66, 0.72),
                    arrayOf("SpecularColor", "Color", "", "A", 0.2, 0.2, 0.2),
                    arrayOf("Shininess", "double", "Number", "", 20.0)
                )
            }
            objects.node("Deformer", skinId, nameClass("", "Deformer"), "Skin") {
                node("Version", 101); node("Link_DeformAcuracy", 50.0)
            }
            fun translation(x: Double, y: Double, z: Double) = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, x, y, z, 1.0)
            oo(geomId, meshModelId); oo(meshModelId, 0L); oo(matId, meshModelId); oo(skinId, geomId)
            meshObjects = 1
            for (j in 0 until J) {
                val idx = (0 until m.vertexCount).filter { m.joints[it] == j }.toIntArray()
                if (idx.isEmpty()) continue
                val cid = id()
                val p = rest[j] * cm
                objects.node("Deformer", cid, nameClass("", "SubDeformer"), "Cluster") {
                    node("Version", 100)
                    node("UserData", "", "")
                    node("Indexes", idx)
                    node("Weights", DoubleArray(idx.size) { 1.0 })
                    node("Transform", translation(-p.x, -p.y, -p.z))   // mesh relative to the bone at bind time
                    node("TransformLink", translation(p.x, p.y, p.z))  // bone global matrix at bind time
                }
                oo(cid, skinId); oo(modelIds[j], cid)
                meshObjects++
            }
            objects.node("Pose", poseId, nameClass("BindPose", "Pose"), "BindPose") {
                node("Type", "BindPose"); node("Version", 100); node("NbPoseNodes", J + 1)
                node("PoseNode") { node("Node", meshModelId); node("Matrix", translation(0.0, 0.0, 0.0)) }
                for (j in 0 until J) {
                    val p = rest[j] * cm
                    node("PoseNode") { node("Node", modelIds[j]); node("Matrix", translation(p.x, p.y, p.z)) }
                }
            }
        }
        val clusterCount = (meshObjects - 1).coerceAtLeast(0)

        // Animation
        val stackId = id(); val layerId = id()
        objects.node("AnimationStack", stackId, nameClass(takeName, "AnimStack"), "") {
            p70(
                arrayOf("LocalStart", "KTime", "Time", "", 0L), arrayOf("LocalStop", "KTime", "Time", "", stopTime),
                arrayOf("ReferenceStart", "KTime", "Time", "", 0L), arrayOf("ReferenceStop", "KTime", "Time", "", stopTime)
            )
        }
        // Strict readers (Autodesk SDK, Assimp) require every object record to have a child scope.
        objects.node("AnimationLayer", layerId, nameClass("BaseLayer", "AnimLayer"), "") { p70() }
        oo(layerId, stackId)
        val keyTimes = LongArray(n) { (it * KTIME_PER_SECOND / clip.fps).toLong() }

        fun curve(values: FloatArray): Long {
            val cid = id()
            objects.node("AnimationCurve", cid, nameClass("", "AnimCurve"), "") {
                node("Default", values.firstOrNull()?.toDouble() ?: 0.0)
                node("KeyVer", 4008)
                node("KeyTime", keyTimes)
                node("KeyValueFloat", values)
                node("KeyAttrFlags", intArrayOf(0x00000104)) // linear interpolation, constant tangents
                node("KeyAttrDataFloat", floatArrayOf(0f, 0f, java.lang.Float.intBitsToFloat(218434821), 0f))
                node("KeyAttrRefCount", intArrayOf(n))
            }
            return cid
        }
        fun curveNode(kind: String, model: Long, prop: String, xs: FloatArray, ys: FloatArray, zs: FloatArray) {
            val cn = id()
            objects.node("AnimationCurveNode", cn, nameClass(kind, "AnimCurveNode"), "") {
                p70(
                    arrayOf("d|X", "Number", "", "A", xs.firstOrNull()?.toDouble() ?: 0.0),
                    arrayOf("d|Y", "Number", "", "A", ys.firstOrNull()?.toDouble() ?: 0.0),
                    arrayOf("d|Z", "Number", "", "A", zs.firstOrNull()?.toDouble() ?: 0.0)
                )
            }
            oo(cn, layerId)
            op(cn, model, prop)
            op(curve(xs), cn, "d|X"); op(curve(ys), cn, "d|Y"); op(curve(zs), cn, "d|Z")
        }
        if (n > 0) {
            val tx = FloatArray(n) { (clip.root(it).x * cm).toFloat() }
            val ty = FloatArray(n) { (clip.root(it).y * cm).toFloat() }
            val tz = FloatArray(n) { (clip.root(it).z * cm).toFloat() }
            curveNode("T", modelIds[0], "Lcl Translation", tx, ty, tz)
            for (j in 0 until J) {
                val rx = FloatArray(n); val ry = FloatArray(n); val rz = FloatArray(n)
                for (f in 0 until n) {
                    val (x, y, z) = clip.rotation(f, j).toEulerXYZ()
                    var vx = x; var vy = y; var vz = z
                    if (f > 0) { vx = unwrap(vx, rx[f - 1]); vy = unwrap(vy, ry[f - 1]); vz = unwrap(vz, rz[f - 1]) }
                    rx[f] = vx.toFloat(); ry[f] = vy.toFloat(); rz[f] = vz.toFloat()
                }
                curveNode("R", modelIds[j], "Lcl Rotation", rx, ry, rz)
            }
        }

        val defs = Node("Definitions").apply {
            node("Version", 100)
            val counts = listOf("GlobalSettings" to 1, "Model" to J + 1 + (if (includeMesh) 1 else 0), "NodeAttribute" to J + 1,
                "Geometry" to (if (includeMesh) 1 else 0), "Material" to (if (includeMesh) 1 else 0),
                "Deformer" to (if (includeMesh) 1 + clusterCount else 0), "Pose" to (if (includeMesh) 1 else 0),
                "AnimationStack" to 1, "AnimationLayer" to 1,
                "AnimationCurveNode" to (if (n > 0) J + 1 else 0), "AnimationCurve" to (if (n > 0) 3 * (J + 1) else 0))
            node("Count", counts.sumOf { it.second })
            for ((t, c) in counts) if (c > 0) node("ObjectType", t) { node("Count", c) }
        }
        top += defs
        top += objects
        top += connections
        top += Node("Takes").apply {
            node("Current", takeName)
            node("Take", takeName) {
                node("FileName", "$takeName.tak")
                node("LocalTime", 0L, stopTime)
                node("ReferenceTime", 0L, stopTime)
            }
        }

        val o = Out()
        o.raw("Kaydara FBX Binary  ".toByteArray(Charsets.US_ASCII)); o.u8(0); o.u8(0x1A); o.u8(0)
        o.i32(VERSION)
        top.forEach { writeNode(o, it) }
        o.raw(ByteArray(13))
        // footer
        o.raw(FOOT_ID)
        var pad = ((o.pos + 15) and 15.inv()) - o.pos
        if (pad == 0) pad = 16
        o.raw(ByteArray(pad))
        o.i32(0)
        o.i32(VERSION)
        o.raw(ByteArray(120))
        o.raw(FOOT_MAGIC)
        output.write(o.result())
        output.flush()
    }

    private fun unwrap(v: Double, prev: Float): Double {
        var x = v
        while (x - prev > 180.0) x -= 360.0
        while (x - prev < -180.0) x += 360.0
        return x
    }
}
