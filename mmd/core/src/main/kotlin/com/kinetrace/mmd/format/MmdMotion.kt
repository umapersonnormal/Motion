package com.kinetrace.mmd.format

import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Vec3
import com.kinetrace.mmd.io.LeReader
import com.kinetrace.mmd.io.MmdFormatException
import java.nio.BufferUnderflowException

/** Bezier control points normalised to 0..1: x1, y1, x2, y2. */
class Bezier(val x1: Float, val y1: Float, val x2: Float, val y2: Float) {
    val linear get() = x1 == y1 && x2 == y2

    /** y for a given x in 0..1 (x(s) is monotonic for control points inside the unit square). */
    fun eval(t: Float): Float {
        if (linear || t <= 0f || t >= 1f) return t.coerceIn(0f, 1f)
        var lo = 0f; var hi = 1f; var s = t
        repeat(20) {
            val u = 1f - s
            val x = 3f * u * u * s * x1 + 3f * u * s * s * x2 + s * s * s
            if (kotlin.math.abs(x - t) < 1e-5f) return@repeat
            if (x < t) lo = s else hi = s
            s = (lo + hi) * 0.5f
        }
        val u = 1f - s
        return 3f * u * u * s * y1 + 3f * u * s * s * y2 + s * s * s
    }
    companion object { val LINEAR = Bezier(20f / 127, 20f / 127, 107f / 127, 107f / 127) }
}

class BoneKey(val frame: Int, val position: Vec3, val rotation: Quat, val ix: Bezier, val iy: Bezier, val iz: Bezier, val ir: Bezier)
class MorphKey(val frame: Int, val weight: Float)
class CameraKey(
    val frame: Int, val distance: Float, val target: Vec3, val rotation: Vec3, val fovDeg: Float, val perspective: Boolean,
    /** x, y, z, rotation, distance, fov */
    val curves: Array<Bezier>
)
class LightKey(val frame: Int, val color: Vec3, val direction: Vec3)
class ShadowKey(val frame: Int, val mode: Int, val distance: Float)
class IkKey(val frame: Int, val visible: Boolean, val enabled: Map<String, Boolean>)

/** VMD motion: bone/morph tracks for a model, and/or camera, light, self-shadow and IK switch tracks. */
class MmdMotion(
    val modelName: String,
    val bones: Map<String, List<BoneKey>>,
    val morphs: Map<String, List<MorphKey>>,
    val camera: List<CameraKey>,
    val light: List<LightKey>,
    val shadow: List<ShadowKey>,
    val ik: List<IkKey>
) {
    val maxFrame: Int = maxOf(
        bones.values.maxOfOrNull { l -> l.maxOf { it.frame } } ?: 0,
        morphs.values.maxOfOrNull { l -> l.maxOf { it.frame } } ?: 0,
        camera.maxOfOrNull { it.frame } ?: 0, light.maxOfOrNull { it.frame } ?: 0
    )
    val boneKeyCount get() = bones.values.sumOf { it.size }
    val morphKeyCount get() = morphs.values.sumOf { it.size }
    val hasModelMotion get() = bones.isNotEmpty() || morphs.isNotEmpty()

    companion object {
        /** A one-frame motion from a static pose (VPD). */
        fun fromPose(p: MmdPose): MmdMotion = MmdMotion(p.modelName,
            p.bones.mapValues { (_, v) -> listOf(BoneKey(0, v.first, v.second, Bezier.LINEAR, Bezier.LINEAR, Bezier.LINEAR, Bezier.LINEAR)) },
            p.morphs.mapValues { (_, w) -> listOf(MorphKey(0, w)) }, emptyList(), emptyList(), emptyList(), emptyList())
    }
}

object VmdParser {
    private fun b(v: Int) = (v and 0x7F) / 127f

    fun parse(bytes: ByteArray): MmdMotion {
        val r = LeReader(bytes)
        val sig = String(r.bytes(30), Charsets.US_ASCII)
        val nameLen = when {
            sig.startsWith("Vocaloid Motion Data 0002") -> 20
            sig.startsWith("Vocaloid Motion Data file") -> 10
            else -> throw MmdFormatException("Não é um arquivo VMD")
        }
        val model = r.fixedString(nameLen)
        val bones = HashMap<String, MutableList<BoneKey>>()
        val morphs = HashMap<String, MutableList<MorphKey>>()
        val camera = ArrayList<CameraKey>(); val light = ArrayList<LightKey>(); val shadow = ArrayList<ShadowKey>(); val ik = ArrayList<IkKey>()
        try {
            repeat(r.uint().toInt()) {
                val n = r.fixedString(15); val f = r.int(); val p = r.vec3()
                val x = r.float().toDouble(); val y = r.float().toDouble(); val z = r.float().toDouble(); val w = r.float().toDouble()
                val ip = r.bytes(64)
                fun curve(o: Int) = Bezier(b(ip[o].toInt()), b(ip[o + 4].toInt()), b(ip[o + 8].toInt()), b(ip[o + 12].toInt()))
                bones.getOrPut(n) { ArrayList() }.add(BoneKey(f, p, Quat(w, x, y, z).normalized(), curve(0), curve(16), curve(32), curve(48)))
            }
            repeat(r.uint().toInt()) { val n = r.fixedString(15); morphs.getOrPut(n) { ArrayList() }.add(MorphKey(r.int(), r.float())) }
            repeat(r.uint().toInt()) {
                val f = r.int(); val d = r.float(); val p = r.vec3(); val rot = r.vec3(); val ip = r.bytes(24)
                val curves = Array(6) { c -> val o = c * 4; Bezier(b(ip[o].toInt()), b(ip[o + 2].toInt()), b(ip[o + 1].toInt()), b(ip[o + 3].toInt())) }
                val angle = r.int(); val persp = r.byte() == 0
                camera.add(CameraKey(f, d, p, rot, angle.toFloat(), persp, curves))
            }
            repeat(r.uint().toInt()) { light.add(LightKey(r.int(), r.vec3(), r.vec3())) }
            repeat(r.uint().toInt()) { shadow.add(ShadowKey(r.int(), r.byte(), r.float())) }
            repeat(r.uint().toInt()) {
                val f = r.int(); val vis = r.byte() != 0
                val m = LinkedHashMap<String, Boolean>()
                repeat(r.uint().toInt()) { val n = r.fixedString(20); m[n] = r.byte() != 0 }
                ik.add(IkKey(f, vis, m))
            }
        } catch (e: BufferUnderflowException) {
            // sections are optional: older files end after the bone/morph/camera blocks
        }
        return MmdMotion(model,
            bones.mapValues { (_, v) -> v.sortedBy { it.frame }.distinctBy { it.frame } },
            morphs.mapValues { (_, v) -> v.sortedBy { it.frame }.distinctBy { it.frame } },
            camera.sortedBy { it.frame }, light.sortedBy { it.frame }, shadow.sortedBy { it.frame }, ik.sortedBy { it.frame })
    }
}

/** Static pose (VPD). */
class MmdPose(val modelName: String, val bones: Map<String, Pair<Vec3, Quat>>, val morphs: Map<String, Float>)

object VpdParser {
    fun parse(bytes: ByteArray): MmdPose {
        val text = String(bytes, LeReader.SJIS).replace("\r", "")
        if (!text.trimStart().startsWith("Vocaloid Pose Data file")) throw MmdFormatException("Não é um arquivo VPD")
        // strip // comments
        val clean = text.lines().joinToString("\n") { it.substringBefore("//") }
        val lines = clean.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val model = lines.getOrNull(1)?.removeSuffix(";")?.removeSuffix(".osm") ?: ""
        val bones = LinkedHashMap<String, Pair<Vec3, Quat>>()
        val morphs = LinkedHashMap<String, Float>()
        val boneRe = Regex("""Bone\d+\{(.*?)\s*\n\s*([-\d.eE+]+)\s*,\s*([-\d.eE+]+)\s*,\s*([-\d.eE+]+)\s*;\s*\n\s*([-\d.eE+]+)\s*,\s*([-\d.eE+]+)\s*,\s*([-\d.eE+]+)\s*,\s*([-\d.eE+]+)\s*;\s*\n?\s*}""")
        for (m in boneRe.findAll(clean)) {
            val g = m.groupValues
            bones[g[1].trim()] = Vec3(g[2].toDouble(), g[3].toDouble(), g[4].toDouble()) to
                Quat(g[8].toDouble(), g[5].toDouble(), g[6].toDouble(), g[7].toDouble()).normalized()
        }
        val morphRe = Regex("""Morph\d+\{(.*?)\s*\n\s*([-\d.eE+]+)\s*;\s*\n?\s*}""")
        for (m in morphRe.findAll(clean)) morphs[m.groupValues[1].trim()] = m.groupValues[2].toFloat()
        return MmdPose(model, bones, morphs)
    }
}
