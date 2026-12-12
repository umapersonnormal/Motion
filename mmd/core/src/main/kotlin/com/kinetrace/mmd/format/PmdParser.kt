package com.kinetrace.mmd.format

import com.kinetrace.core.math.Vec3
import com.kinetrace.mmd.io.LeReader
import com.kinetrace.mmd.io.MmdFormatException
import com.kinetrace.mmd.io.parsing
import com.kinetrace.mmd.model.DeformType
import com.kinetrace.mmd.model.DisplayFrame
import com.kinetrace.mmd.model.MmdBone
import com.kinetrace.mmd.model.MmdIk
import com.kinetrace.mmd.model.MmdIkLink
import com.kinetrace.mmd.model.MmdJoint
import com.kinetrace.mmd.model.MmdMaterial
import com.kinetrace.mmd.model.MmdModel
import com.kinetrace.mmd.model.MmdMorph
import com.kinetrace.mmd.model.MmdRigidBody
import com.kinetrace.mmd.model.MorphPanel
import com.kinetrace.mmd.model.RigidMode
import com.kinetrace.mmd.model.RigidShape
import com.kinetrace.mmd.model.SphereMode

/**
 * Reader for PMD 1.0 models. The model is converted to PMX semantics, applying the conventions MMD
 * uses for PMD: bone types -> flags/append, IK control weight x4 as the per-iteration angle limit,
 * knee ("ひざ") links limited to the X axis, rigid-body positions relative to their bone.
 */
object PmdParser {

    private class B(var name: String, var nameEn: String = "", var parent: Int, val tail: Int, val type: Int, val ikBone: Int, val pos: Vec3) {
        var layer = 0; var flags = 0x0002 or 0x0008 or 0x0010; var appendParent = -1; var appendRatio = 0f
        var axis: Vec3? = null; var ik: MmdIk? = null; var tailBone = -1
    }

    fun parse(bytes: ByteArray): MmdModel = parsing("PMD") {
        val r = LeReader(bytes)
        if (String(r.bytes(3), Charsets.US_ASCII) != "Pmd") throw MmdFormatException("Não é um arquivo PMD")
        if (r.float() != 1.0f) throw MmdFormatException("Versão PMD não suportada")
        var name = r.fixedString(20); var comment = r.fixedString(256)
        // vertices
        val nv = r.uint().toInt()
        val pos = FloatArray(nv * 3); val nrm = FloatArray(nv * 3); val uv = FloatArray(nv * 2)
        val bi = IntArray(nv * 4); val bw = FloatArray(nv * 4); val dt = ByteArray(nv); val edge = FloatArray(nv)
        for (i in 0 until nv) {
            for (k in 0..2) pos[i * 3 + k] = r.float()
            for (k in 0..2) nrm[i * 3 + k] = r.float()
            uv[i * 2] = r.float(); uv[i * 2 + 1] = r.float()
            val b0 = r.ushort(); val b1 = r.ushort(); val w = r.ubyte(); val noEdge = r.ubyte()
            bi[i * 4] = b0; bi[i * 4 + 1] = b1; bi[i * 4 + 2] = -1; bi[i * 4 + 3] = -1
            bw[i * 4] = w / 100f; bw[i * 4 + 1] = 1f - w / 100f
            dt[i] = DeformType.BDEF2.ordinal.toByte()
            edge[i] = if (noEdge == 0) 1f else 0f
        }
        val ni = r.uint().toInt()
        val idx = IntArray(ni) { r.ushort() }
        // materials
        val textures = ArrayList<String>()
        fun texIndex(path: String): Int {
            if (path.isEmpty()) return -1
            val p = path.replace('\\', '/')
            val i = textures.indexOf(p)
            if (i >= 0) return i
            textures.add(p); return textures.size - 1
        }
        data class PM(val diffuse: FloatArray, val power: Float, val spec: FloatArray, val amb: FloatArray, val toon: Int, val edge: Int, val count: Int, val tex: String)
        val pms = List(r.uint().toInt()) {
            PM(r.floats(4), r.float(), r.floats(3), r.floats(3), r.byte(), r.ubyte(), r.uint().toInt(), r.fixedString(20))
        }
        // bones
        val nb = r.ushort()
        val bs = List(nb) {
            val bn = r.fixedString(20); val parent = r.ushort().let { if (it == 0xFFFF) -1 else it }
            val tail = r.ushort().let { if (it == 0xFFFF) -1 else it }
            val type = r.ubyte()
            val ikb = if (type == 9) r.short() else r.ushort()
            B(bn, parent = parent, tail = tail, type = type, ikBone = ikb, pos = r.vec3())
        }.toMutableList()
        for (b in bs) {
            if (b.type != 8 && b.type != 9 && b.tail > 0) { b.tailBone = b.tail; b.flags = b.flags or 0x0001 }
            when (b.type) {
                1 -> b.flags = b.flags or 0x0004
                2 -> { b.flags = b.flags or 0x0004; b.layer = 1 }
                5 -> { b.layer = 2; b.flags = b.flags or 0x0100; b.appendParent = b.ikBone; b.appendRatio = 1f }
                6, 7 -> b.flags = b.flags and 0x0008.inv()
                8 -> if (b.tail in bs.indices) { b.flags = b.flags or 0x0400; b.axis = (bs[b.tail].pos - b.pos).normalized() }
                9 -> { b.flags = (b.flags and 0x0008.inv()) or 0x0100; b.appendParent = b.tail; b.appendRatio = b.ikBone / 100f }
            }
        }
        for (b in bs) if (b.parent in bs.indices && b.layer < bs[b.parent].layer) b.layer = bs[b.parent].layer
        // IK
        val nik = r.ushort()
        val usedIk = HashSet<Int>()
        repeat(nik) {
            var ikBone = r.ushort(); val target = r.ushort(); val chain = r.ubyte(); val iterations = r.ushort(); val weight = r.float()
            val links = List(chain) { r.ushort() }
            if (ikBone !in bs.indices) return@repeat
            if (!usedIk.add(ikBone)) {
                val src = bs[ikBone]
                bs.add(B(src.name + "+", parent = ikBone, tail = -1, type = 2, ikBone = 0, pos = src.pos).also { it.layer = src.layer; it.flags = src.flags })
                ikBone = bs.size - 1
            }
            val knee = Regex("ひざ$")
            bs[ikBone].flags = bs[ikBone].flags or 0x0020
            bs[ikBone].ik = MmdIk(target, iterations, weight * 4f, links.map { l ->
                if (l in bs.indices && knee.containsMatchIn(bs[l].name))
                    MmdIkLink(l, true, Vec3(Math.toRadians(-180.0), 0.0, 0.0), Vec3(Math.toRadians(-0.5), 0.0, 0.0))
                else MmdIkLink(l, false, Vec3.ZERO, Vec3.ZERO)
            })
        }
        // morphs (first one is the "base" holding absolute positions of the morphed vertices)
        val nm = r.ushort()
        var base = IntArray(0)
        data class RM(val name: String, val panel: Int, val idx: IntArray, val off: FloatArray)
        val raw = ArrayList<RM>()
        repeat(nm) {
            val mn = r.fixedString(20); val n = r.uint().toInt(); val type = r.ubyte()
            val ids = IntArray(n); val off = FloatArray(n * 3)
            for (k in 0 until n) { ids[k] = r.uint().toInt(); off[k * 3] = r.float(); off[k * 3 + 1] = r.float(); off[k * 3 + 2] = r.float() }
            if (type == 0 && raw.isEmpty() && base.isEmpty()) base = ids else raw.add(RM(mn, type, ids, off))
        }
        val morphNames = raw.map { it.name }.toMutableList()
        // display lists
        val morphDisp = List(r.ubyte()) { r.ushort() }
        val boneFrameNames = List(r.ubyte()) { r.fixedString(50) }
        val boneDisp = List(r.uint().toInt()) { r.ushort() to r.ubyte() }
        // optional english extension
        var nameEn = ""; var commentEn = ""
        if (r.remaining > 0 && r.ubyte() == 1) {
            nameEn = r.fixedString(20); commentEn = r.fixedString(256)
            for (b in bs.take(nb)) b.nameEn = r.fixedString(20)
            repeat(maxOf(0, nm - 1)) { r.fixedString(20) }
            repeat(boneFrameNames.size) { r.fixedString(50) }
        }
        val toonNames = if (r.remaining >= 1000) List(10) { r.fixedString(100) } else List(10) { "toon%02d.bmp".format(it + 1) }
        val rigids = ArrayList<MmdRigidBody>()
        if (r.remaining >= 4) repeat(r.uint().toInt()) {
            val rn = r.fixedString(20); val bone = r.ushort().let { if (it == 0xFFFF) -1 else it }
            val group = r.ubyte(); val mask = r.ushort(); val shape = RigidShape.entries.getOrElse(r.ubyte()) { RigidShape.SPHERE }
            val size = r.vec3(); val p = r.vec3(); val rot = r.vec3()
            val mass = r.float(); val ld = r.float(); val ad = r.float(); val rest = r.float(); val fr = r.float()
            val mode = RigidMode.entries.getOrElse(r.ubyte()) { RigidMode.PHYSICS }
            val ref = if (bone in bs.indices) bone else 0
            rigids.add(MmdRigidBody(rn, bone, group, mask, shape, size, bs[ref].pos + p, rot, mass, ld, ad, rest, fr, mode))
        }
        val joints = ArrayList<MmdJoint>()
        if (r.remaining >= 4) repeat(r.uint().toInt()) {
            val jn = r.fixedString(20); val a = r.int(); val b = r.int()
            joints.add(MmdJoint(jn, 0, a, b, r.vec3(), r.vec3(), r.vec3(), r.vec3(), r.vec3(), r.vec3(), r.vec3(), r.vec3()))
        }

        // ---- assemble in PMX semantics
        val materials = pms.mapIndexed { i, m ->
            val parts = m.tex.split('*')
            var main = ""; var sphere = ""
            for (p in parts) if (Regex("\\.sp[ha]$", RegexOption.IGNORE_CASE).containsMatchIn(p)) sphere = p else if (main.isEmpty()) main = p
            val sm = when { sphere.isEmpty() -> SphereMode.NONE; sphere.lowercase().endsWith(".spa") -> SphereMode.ADD; else -> SphereMode.MULTIPLY }
            var flags = 0
            if (m.diffuse[3] < 1f) flags = flags or 0x01
            if (m.edge != 0) flags = flags or 0x02 or 0x10
            if (kotlin.math.abs(m.diffuse[3] - 0.98f) > 1e-6f) flags = flags or 0x04 or 0x08
            // MMD's own shared toons (toon01..10.bmp) are flagged as shared so the renderer uses its built-in ramps
            val tn = if (m.toon in 0..9) toonNames[m.toon] else ""
            val shared = Regex("^toon(0[1-9]|10)\\.bmp$", RegexOption.IGNORE_CASE).matches(tn)
            val toon = when { tn.isEmpty() -> -1; shared -> tn.substring(4, 6).toInt() - 1; else -> texIndex(tn) }
            MmdMaterial("材質${i + 1}", "Material${i + 1}", floatArrayOf(m.diffuse[0], m.diffuse[1], m.diffuse[2], m.diffuse[3]),
                m.spec, m.power, m.amb, flags, floatArrayOf(0f, 0f, 0f, 1f), 1f, texIndex(main), texIndex(sphere), sm, shared, toon, "", m.count)
        }
        val bones = bs.map { b -> MmdBone(b.name, b.nameEn, b.pos, b.parent, b.layer, b.flags, b.tailBone, Vec3.ZERO, b.appendParent, b.appendRatio, b.axis, null, null, b.ik) }
        val morphs = raw.map { m ->
            val vs = IntArray(m.idx.size) { k -> base.getOrElse(m.idx[k]) { 0 } }
            MmdMorph.Vertex(m.name, "", MorphPanel.entries.getOrElse(m.panel) { MorphPanel.OTHER }, vs, m.off)
        }
        val frames = ArrayList<DisplayFrame>()
        frames.add(DisplayFrame("表情", true, emptyList(), morphDisp.map { it - 1 }.filter { it in morphs.indices }))
        boneFrameNames.forEachIndexed { fi, fn -> frames.add(DisplayFrame(fn, false, boneDisp.filter { it.second == fi + 1 }.map { it.first }, emptyList())) }
        @Suppress("UNUSED_VARIABLE") val unused = morphNames
        MmdModel("PMD 1.0", name, nameEn, comment, commentEn, pos, nrm, uv, bi, bw, dt, null, edge, idx, textures, materials, bones, morphs,
            frames, rigids, joints, toonNames)
    }
}
