package com.kinetrace.mmd.format

import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Vec3
import com.kinetrace.mmd.io.LeReader
import com.kinetrace.mmd.io.MmdFormatException
import com.kinetrace.mmd.io.parsing
import com.kinetrace.mmd.model.DeformType
import com.kinetrace.mmd.model.DisplayFrame
import com.kinetrace.mmd.model.MaterialOffset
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
import java.nio.charset.Charset

/** Reader for PMX 2.0 / 2.1 models (own implementation of the published PMX specification). */
object PmxParser {

    fun parse(bytes: ByteArray): MmdModel = parsing("PMX") {
        val r = LeReader(bytes)
        if (String(r.bytes(4), Charsets.US_ASCII) != "PMX ") throw MmdFormatException("Não é um arquivo PMX")
        val version = r.float()
        if (version < 2.0f || version > 2.11f) throw MmdFormatException("Versão PMX $version não suportada")
        val gcount = r.ubyte()
        val g = IntArray(maxOf(gcount, 8)) { if (it < gcount) r.ubyte() else 1 }
        if (gcount > 8) Unit
        val cs: Charset = if (g[0] == 0) Charsets.UTF_16LE else Charsets.UTF_8
        val addUv = g[1]; val vSize = g[2]; val tSize = g[3]; val mSize = g[4]; val bSize = g[5]; val morphSize = g[6]; val rSize = g[7]
        fun text(): String { val n = r.int(); return if (n <= 0) "" else String(r.bytes(n), cs) }

        val name = text(); val nameEn = text(); val comment = text(); val commentEn = text()

        // ---- vertices
        val nv = r.count()
        val pos = FloatArray(nv * 3); val nrm = FloatArray(nv * 3); val uv = FloatArray(nv * 2)
        val bi = IntArray(nv * 4); val bw = FloatArray(nv * 4); val dt = ByteArray(nv); val edge = FloatArray(nv)
        var sdef: FloatArray? = null
        for (i in 0 until nv) {
            pos[i * 3] = r.float(); pos[i * 3 + 1] = r.float(); pos[i * 3 + 2] = r.float()
            nrm[i * 3] = r.float(); nrm[i * 3 + 1] = r.float(); nrm[i * 3 + 2] = r.float()
            uv[i * 2] = r.float(); uv[i * 2 + 1] = r.float()
            r.skip(16 * addUv)
            val type = r.ubyte()
            when (type) {
                0 -> { bi[i * 4] = r.index(bSize); bw[i * 4] = 1f; for (k in 1..3) bi[i * 4 + k] = -1 }
                1 -> { bi[i * 4] = r.index(bSize); bi[i * 4 + 1] = r.index(bSize); val w = r.float(); bw[i * 4] = w; bw[i * 4 + 1] = 1 - w; bi[i * 4 + 2] = -1; bi[i * 4 + 3] = -1 }
                2, 4 -> { for (k in 0..3) bi[i * 4 + k] = r.index(bSize); for (k in 0..3) bw[i * 4 + k] = r.float() }
                3 -> {
                    bi[i * 4] = r.index(bSize); bi[i * 4 + 1] = r.index(bSize); val w = r.float(); bw[i * 4] = w; bw[i * 4 + 1] = 1 - w; bi[i * 4 + 2] = -1; bi[i * 4 + 3] = -1
                    val s = sdef ?: FloatArray(nv * 9).also { sdef = it }
                    for (k in 0 until 9) s[i * 9 + k] = r.float()
                }
                else -> throw MmdFormatException("tipo de deformação $type desconhecido")
            }
            dt[i] = when (type) { 0 -> DeformType.BDEF1; 1 -> DeformType.BDEF2; 2 -> DeformType.BDEF4; 3 -> DeformType.SDEF; else -> DeformType.QDEF }.ordinal.toByte()
            edge[i] = r.float()
        }
        // ---- faces
        val ni = r.count()
        val idx = IntArray(ni) { r.uindex(vSize) }
        // ---- textures
        val textures = List(r.count()) { text().replace('\\', '/') }
        fun tex(i: Int) = if (i in textures.indices) i else -1
        // ---- materials
        val materials = List(r.count()) {
            val mn = text(); val mne = text()
            val diffuse = r.floats(4); val spec = r.floats(3); val power = r.float(); val amb = r.floats(3)
            val flags = r.ubyte(); val edgeColor = r.floats(4); val edgeSize = r.float()
            val t = tex(r.index(tSize)); val sph = tex(r.index(tSize)); val sphMode = r.ubyte()
            val shared = r.ubyte() == 1
            val toon = if (shared) r.ubyte() else tex(r.index(tSize))
            val memo = text(); val count = r.count()
            MmdMaterial(mn, mne, diffuse, spec, power, amb, flags, edgeColor, edgeSize, t, if (sphMode == 0) -1 else sph,
                SphereMode.entries.getOrElse(sphMode) { SphereMode.NONE }, shared, toon, memo, count)
        }
        // ---- bones
        val bones = List(r.count()) {
            val bn = text(); val bne = text(); val p = r.vec3(); val parent = r.index(bSize); val layer = r.int()
            val flags = r.ushort()
            var tailBone = -1; var tailOff = Vec3.ZERO
            if (flags and 0x0001 != 0) tailBone = r.index(bSize) else tailOff = r.vec3()
            var ap = -1; var ar = 0f
            if (flags and (0x0100 or 0x0200) != 0) { ap = r.index(bSize); ar = r.float() }
            val axis = if (flags and 0x0400 != 0) r.vec3() else null
            var lx: Vec3? = null; var lz: Vec3? = null
            if (flags and 0x0800 != 0) { lx = r.vec3(); lz = r.vec3() }
            if (flags and 0x2000 != 0) r.int()
            val ik = if (flags and 0x0020 != 0) {
                val target = r.index(bSize); val loops = r.int(); val limit = r.float()
                val links = List(r.count()) {
                    val lb = r.index(bSize); val has = r.ubyte() == 1
                    if (has) MmdIkLink(lb, true, r.vec3(), r.vec3()) else MmdIkLink(lb, false, Vec3.ZERO, Vec3.ZERO)
                }
                MmdIk(target, loops, limit, links)
            } else null
            MmdBone(bn, bne, p, parent, layer, flags, tailBone, tailOff, ap, ar, axis, lx, lz, ik)
        }
        // ---- morphs
        val morphs = List(r.count()) {
            val mn = text(); val mne = text()
            val panel = MorphPanel.entries.getOrElse(r.ubyte()) { MorphPanel.OTHER }
            val type = r.ubyte(); val n = r.count()
            when (type) {
                0, 9 -> { val ms = IntArray(n); val ws = FloatArray(n); for (k in 0 until n) { ms[k] = r.index(morphSize); ws[k] = r.float() }; MmdMorph.Group(mn, mne, panel, ms, ws, type == 9) }
                1 -> { val vs = IntArray(n); val off = FloatArray(n * 3); for (k in 0 until n) { vs[k] = r.uindex(vSize); off[k * 3] = r.float(); off[k * 3 + 1] = r.float(); off[k * 3 + 2] = r.float() }; MmdMorph.Vertex(mn, mne, panel, vs, off) }
                2 -> {
                    val bs = IntArray(n); val ts = arrayOfNulls<Vec3>(n); val qs = arrayOfNulls<Quat>(n)
                    for (k in 0 until n) {
                        bs[k] = r.index(bSize); ts[k] = r.vec3()
                        val x = r.float().toDouble(); val y = r.float().toDouble(); val z = r.float().toDouble(); val w = r.float().toDouble()
                        qs[k] = Quat(w, x, y, z).normalized()
                    }
                    @Suppress("UNCHECKED_CAST") MmdMorph.Bone(mn, mne, panel, bs, ts as Array<Vec3>, qs as Array<Quat>)
                }
                in 3..7 -> { val vs = IntArray(n); val off = FloatArray(n * 4); for (k in 0 until n) { vs[k] = r.uindex(vSize); for (c in 0..3) off[k * 4 + c] = r.float() }; MmdMorph.Uv(mn, mne, panel, type - 3, vs, off) }
                8 -> MmdMorph.Material(mn, mne, panel, List(n) { val m = r.index(mSize); val add = r.ubyte() == 1; MaterialOffset(m, add, r.floats(28)) })
                10 -> { repeat(n) { r.index(rSize); r.ubyte(); r.skip(24) }; MmdMorph.Impulse(mn, mne, panel) }
                else -> throw MmdFormatException("tipo de morph $type desconhecido")
            }
        }
        // ---- display frames
        val frames = List(r.count()) {
            val fn = text(); text(); val special = r.ubyte() == 1
            val bl = ArrayList<Int>(); val ml = ArrayList<Int>()
            repeat(r.count()) { if (r.ubyte() == 0) bl.add(r.index(bSize)) else ml.add(r.index(morphSize)) }
            DisplayFrame(fn, special, bl, ml)
        }
        // ---- rigid bodies
        val rigids = if (r.remaining < 4) emptyList() else List(r.count()) {
            val rn = text(); text(); val bone = r.index(bSize); val group = r.ubyte(); val mask = r.ushort()
            val shape = RigidShape.entries.getOrElse(r.ubyte()) { RigidShape.SPHERE }
            val size = r.vec3(); val p = r.vec3(); val rot = r.vec3()
            val mass = r.float(); val ld = r.float(); val ad = r.float(); val rest = r.float(); val fr = r.float()
            val mode = RigidMode.entries.getOrElse(r.ubyte()) { RigidMode.PHYSICS }
            MmdRigidBody(rn, bone, group, mask, shape, size, p, rot, mass, ld, ad, rest, fr, mode)
        }
        // ---- joints
        val joints = if (r.remaining < 4) emptyList() else List(r.count()) {
            val jn = text(); text(); val type = r.ubyte()
            val a = r.index(rSize); val b = r.index(rSize)
            MmdJoint(jn, type, a, b, r.vec3(), r.vec3(), r.vec3(), r.vec3(), r.vec3(), r.vec3(), r.vec3(), r.vec3())
        }
        // PMX 2.1 soft bodies are not supported (ignored).
        MmdModel("PMX %.1f".format(java.util.Locale.US, version), name, nameEn, comment, commentEn, pos, nrm, uv, bi, bw, dt, sdef, edge, idx,
            textures, materials, bones, morphs, frames, rigids, joints)
    }
}
