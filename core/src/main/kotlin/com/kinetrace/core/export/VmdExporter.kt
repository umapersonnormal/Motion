package com.kinetrace.core.export

import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Vec3
import com.kinetrace.core.motion.MotionClip
import com.kinetrace.core.skeleton.HumanSkeleton as H
import com.kinetrace.core.timeline.AnimationTimeline
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset

/**
 * VMD (Vocaloid Motion Data) for MikuMikuDance-style models with the standard Japanese bone names
 * (センター, 上半身, 左腕, 右ひざ ...).
 *
 * VMD rotations are relative to the model's rest pose, so the capture is retargeted onto a reference MMD
 * rest pose (A-pose arms, typical proportions; positions in MMD units, 1 unit = 8 cm):
 *  - every mapped bone takes the world rotation of its KineTrace joint since rest, after an alignment that
 *    maps the reference bone direction onto KineTrace's T-pose direction (limbs and fingers);
 *  - the hips move like the capture, scaled by leg height, starting at the centre of the stage;
 *  - motion is sampled by time at MMD's 30 frames per second, whatever the clip's frame rate;
 *  - the upper body turns as one piece from the waist (上半身), so models with or without 上半身2 agree;
 *  - leg IK is switched off from frame 0 (VMD IK key), so MMD plays the captured legs exactly; the leg IK
 *    bones still follow the feet, so switching IK back on in MMD keeps the legs close to the capture.
 *
 * Coordinates: KineTrace is right-handed (Y up, character facing +Z); MMD is left-handed with the model
 * facing -Z. Mirroring Z converts positions (x, y, -z) and rotations (w, -x, -y, z).
 */
object VmdExporter {
    const val FPS = 30.0

    /** Reference rest pose (left side; the right side mirrors X). Positions in MMD space. */
    private class RestBone(val name: String, val x: Double, val y: Double, val z: Double, val parent: String?)

    private val LEFT_AND_CENTRE = listOf(
        RestBone("センター", 0.0, 8.0, 0.0, null),
        RestBone("下半身", 0.0, 12.7094, -0.1880, "センター"),
        RestBone("上半身", 0.0, 12.7687, -0.1880, "センター"),
        RestBone("上半身2", 0.0, 13.5310, -0.2582, "上半身"),
        RestBone("首", 0.0, 16.0545, 0.2340, "上半身2"),
        RestBone("頭", 0.0, 16.7991, 0.2340, "首"),
        RestBone("左肩", 0.1379, 15.7800, 0.2679, "上半身2"),
        RestBone("左腕", 1.0582, 15.7595, 0.3214, "左肩"),
        RestBone("左ひじ", 3.1477, 14.1198, 0.3472, "左腕"),
        RestBone("左手首", 5.4160, 12.3816, 0.2751, "左ひじ"),
        RestBone("左親指０", 5.6188, 12.0442, 0.1915, "左手首"),
        RestBone("左親指１", 5.7468, 11.8710, -0.0819, "左親指０"),
        RestBone("左親指２", 5.9328, 11.6397, -0.2021, "左親指１"),
        RestBone("左親指先", 6.1590, 11.4330, -0.3147, "左親指２"),
        RestBone("左人指１", 6.1877, 11.7458, 0.1438, "左手首"),
        RestBone("左人指２", 6.4554, 11.5435, 0.1458, "左人指１"),
        RestBone("左人指３", 6.6294, 11.4171, 0.1403, "左人指２"),
        RestBone("左人差指先", 6.9168, 11.2375, 0.1430, "左人指３"),
        RestBone("左中指１", 6.1808, 11.7965, 0.2895, "左手首"),
        RestBone("左中指２", 6.5050, 11.5576, 0.2870, "左中指１"),
        RestBone("左中指３", 6.7237, 11.3998, 0.2810, "左中指２"),
        RestBone("左中指先", 7.0083, 11.1905, 0.2796, "左中指３"),
        RestBone("左薬指１", 6.1461, 11.7771, 0.4315, "左手首"),
        RestBone("左薬指２", 6.4109, 11.5552, 0.4284, "左薬指１"),
        RestBone("左薬指３", 6.6057, 11.3924, 0.4357, "左薬指２"),
        RestBone("左薬指先", 6.8785, 11.2233, 0.4310, "左薬指３"),
        RestBone("左小指１", 6.0545, 11.7280, 0.5791, "左手首"),
        RestBone("左小指２", 6.2705, 11.5660, 0.5718, "左小指１"),
        RestBone("左小指３", 6.4288, 11.4567, 0.5615, "左小指２"),
        RestBone("左小指先", 6.6356, 11.3307, 0.5565, "左小指３"),
        RestBone("左足", 0.9111, 11.2544, 0.0590, "下半身"),
        RestBone("左ひざ", 0.6335, 6.4063, 0.0077, "左足"),
        RestBone("左足首", 0.5640, 0.9836, 0.2442, "左ひざ"),
        RestBone("左つま先", 0.6179, 0.0138, -1.7635, "左足首"),
        RestBone("左足ＩＫ", 0.5640, 0.9836, 0.2442, null),
        RestBone("左つま先ＩＫ", 0.6179, 0.0138, -1.7635, "左足ＩＫ")
    )

    /** name -> (position in KineTrace space, parent name) */
    private val REST: Map<String, Pair<Vec3, String?>> = HashMap<String, Pair<Vec3, String?>>().apply {
        for (b in LEFT_AND_CENTRE) {
            put(b.name, Vec3(b.x, b.y, -b.z) to b.parent)
            if (b.name.startsWith("左")) put("右" + b.name.substring(1), Vec3(-b.x, b.y, -b.z) to b.parent?.let { if (it.startsWith("左")) "右" + it.substring(1) else it })
        }
    }
    private fun rest(n: String) = REST.getValue(n).first

    /** Target bone driven by a KineTrace joint; [tChild]/[sChild] give the bone directions used for alignment. */
    private class Map1(val target: String, val source: Int, val tChild: String?, val sChild: Int?, val align: Boolean)

    private fun mapping(): List<Map1> {
        val m = ArrayList<Map1>()
        m += Map1("下半身", H.HIPS, null, null, false)
        // 上半身 takes the chest's whole rotation (上半身2 stays at rest): models with and without 上半身2
        // then receive the same arms, neck and head
        m += Map1("上半身", H.SPINE2, null, null, false)
        m += Map1("首", H.NECK, null, null, false)
        m += Map1("頭", H.HEAD, null, null, false)
        for (left in listOf(true, false)) {
            val s = if (left) "左" else "右"; val si = if (left) 0 else 1
            m += Map1("${s}肩", H.shoulder(left), "${s}腕", H.arm(left), true)
            m += Map1("${s}腕", H.arm(left), "${s}ひじ", H.foreArm(left), true)
            m += Map1("${s}ひじ", H.foreArm(left), "${s}手首", H.hand(left), true)
            m += Map1("${s}手首", H.hand(left), "${s}中指１", H.FINGERS[si][2][0], true)
            val names = listOf(listOf("親指０", "親指１", "親指２", "親指先"), listOf("人指１", "人指２", "人指３", "人差指先"),
                listOf("中指１", "中指２", "中指３", "中指先"), listOf("薬指１", "薬指２", "薬指３", "薬指先"), listOf("小指１", "小指２", "小指３", "小指先"))
            for (fi in 0 until 5) for (k in 0 until 3)
                m += Map1(s + names[fi][k], H.FINGERS[si][fi][k], s + names[fi][k + 1], if (k < 2) H.FINGERS[si][fi][k + 1] else null, true)
            m += Map1("${s}足", H.upLeg(left), "${s}ひざ", H.leg(left), true)
            m += Map1("${s}ひざ", H.leg(left), "${s}足首", H.foot(left), true)
            m += Map1("${s}足首", H.foot(left), "${s}つま先", H.toe(left), true)
        }
        return m
    }

    class Result(val frames: Int, val boneKeys: Int, val bytes: Int, val morphKeys: Int = 0)

    fun write(clip: MotionClip, out: OutputStream, modelName: String = "KineTrace"): Result {
        val sk = clip.skeleton
        val restPos = sk.restPositions()
        fun sRestDir(j: Int, child: Int?): Vec3 {
            val end = when {
                child != null -> restPos[child]
                sk.endSites[j] != null -> restPos[j] + sk.endSites.getValue(j)
                else -> restPos[j] + sk.restOffsets[j]   // continue the parent's direction
            }
            return (end - restPos[j]).normalized()
        }
        val maps = mapping()
        val align = maps.associate { mp ->
            mp.target to (if (mp.align && mp.tChild != null) Quat.fromTo((rest(mp.tChild) - rest(mp.target)).normalized(), sRestDir(mp.source, mp.sChild)) else Quat.IDENTITY)
        }
        // nearest mapped ancestor (unmapped bones in between have no rotation)
        val mapped = maps.map { it.target }.toSet()
        fun mappedParent(n: String): String? { var p = REST.getValue(n).second; while (p != null && p !in mapped) p = REST.getValue(p).second; return p }

        // scale: hip joints above the toes, capture vs reference
        val sHip = Vec3.mid(restPos[H.upLeg(true)], restPos[H.upLeg(false)])
        val sToe = Vec3.mid(restPos[H.toe(true)], restPos[H.toe(false)])
        val tHipRest = Vec3.mid(rest("左足"), rest("右足"))
        val tToe = Vec3.mid(rest("左つま先"), rest("右つま先"))
        val k = (tHipRest.y - tToe.y) / (sHip.y - sToe.y)

        val duration = (clip.frameCount - 1) / clip.fps
        val n = (duration * FPS + 1e-6).toInt()
        val localRot = Array(clip.jointCount) { Quat.IDENTITY }
        val gPos = Array(clip.jointCount) { Vec3.ZERO }; val gRot = Array(clip.jointCount) { Quat.IDENTITY }
        data class Key(val name: String, val frame: Int, val pos: Vec3, val rot: Quat)
        val keys = ArrayList<Key>(maps.size * (n + 1) + 5 * (n + 1))
        var origin: Vec3? = null
        val prevQ = HashMap<String, Quat>()
        fun mmdQuat(q: Quat) = Quat(q.w, -q.x, -q.y, q.z)
        fun mmdVec(v: Vec3) = Vec3(v.x, v.y, -v.z)

        for (f in 0..n) {
            val root = AnimationTimeline.sample(clip, f / FPS * clip.fps, localRot)
            sk.forwardKinematics(root, localRot, gPos, gRot)
            val world = HashMap<String, Quat>()
            for (mp in maps) world[mp.target] = (gRot[mp.source] * align.getValue(mp.target)).normalized()
            fun worldOf(n: String?): Quat = if (n == null) Quat.IDENTITY else world.getValue(n)
            for (mp in maps) {
                var q = mmdQuat((worldOf(mappedParent(mp.target)).conjugate() * world.getValue(mp.target)).normalized())
                prevQ[mp.target]?.let { if (it.dot(q) < 0) q = q.negate() }
                prevQ[mp.target] = q
                keys += Key(mp.target, f, Vec3.ZERO, q)
            }
            // centre: put the hip-joint centre where the (scaled) capture has it
            val sHipNow = Vec3.mid(gPos[H.upLeg(true)], gPos[H.upLeg(false)]) * k
            if (origin == null) origin = Vec3(sHipNow.x, 0.0, sHipNow.z)
            val want = sHipNow - origin
            val lower = world.getValue("下半身")
            fun posFrom(base: Vec3, baseRest: Vec3, rot: Quat, childRest: Vec3) = base + rot.rotate(childRest - baseRest)
            val have = posFrom(rest("下半身"), rest("下半身"), lower, tHipRest)
            val delta = want - have
            keys += Key("センター", f, mmdVec(delta), Quat.IDENTITY)
            // leg IK bones on the feet (forward kinematics of the reference legs)
            for (s in listOf("左", "右")) {
                val lowerPos = rest("下半身") + delta
                val thigh = posFrom(lowerPos, rest("下半身"), lower, rest("${s}足"))
                val knee = posFrom(thigh, rest("${s}足"), world.getValue("${s}足"), rest("${s}ひざ"))
                val ankle = posFrom(knee, rest("${s}ひざ"), world.getValue("${s}ひざ"), rest("${s}足首"))
                val toe = posFrom(ankle, rest("${s}足首"), world.getValue("${s}足首"), rest("${s}つま先"))
                keys += Key("${s}足ＩＫ", f, mmdVec(ankle - rest("${s}足ＩＫ")), Quat.IDENTITY)
                keys += Key("${s}つま先ＩＫ", f, mmdVec(toe - ankle - (rest("${s}つま先ＩＫ") - rest("${s}足ＩＫ"))), Quat.IDENTITY)
            }
        }

        // ---- face: standard morphs and the eye bone (両目), when the face was tracked
        data class MorphKey(val name: String, val frame: Int, val weight: Float)
        val morphKeys = ArrayList<MorphKey>()
        clip.face?.let { fc ->
            val keyed = HashMap<String, Float>(); val keyedAt = HashMap<String, Int>(); val prev = HashMap<String, Float>()
            for (f in 0..n) {
                val st = com.kinetrace.core.face.FaceState.at(fc, f / FPS * clip.fps)
                for ((name, w) in com.kinetrace.core.face.MmdFaceMapping.morphs(st)) {
                    val v = w.toFloat()
                    // keys only where the value changes (small files); the previous frame is keyed too when the
                    // value had been held, so MMD's linear interpolation does not stretch the change back in time
                    if (f == 0 || f == n || kotlin.math.abs(v - keyed.getValue(name)) > 0.004f) {
                        if (f > 0 && keyedAt.getValue(name) < f - 1) morphKeys += MorphKey(name, f - 1, prev.getValue(name))
                        morphKeys += MorphKey(name, f, v); keyed[name] = v; keyedAt[name] = f
                    }
                    prev[name] = v
                }
                val k = com.kinetrace.core.face.MmdFaceMapping.EYE_BONE_SCALE
                val yaw = Math.toRadians(st.gazeYawDeg * k); val pitch = Math.toRadians(st.gazePitchDeg * k)
                // KineTrace axes: + yaw about Y turns the eyes towards the subject's left (+X), up = -X rotation
                val eye = Quat.axisAngle(Vec3.UNIT_Y, yaw) * Quat.axisAngle(Vec3.UNIT_X, -pitch)
                keys += Key("両目", f, Vec3.ZERO, mmdQuat(eye))
            }
        }

        // ---- binary VMD
        val sjis: Charset = try { Charset.forName("windows-31j") } catch (e: Exception) { Charset.forName("Shift_JIS") }
        fun fixed(s: String, len: Int): ByteArray { val b = s.toByteArray(sjis); return ByteArray(len).also { System.arraycopy(b, 0, it, 0, minOf(b.size, len)) } }
        val ikNames = listOf("左足ＩＫ", "右足ＩＫ", "左つま先ＩＫ", "右つま先ＩＫ")
        val size = 30 + 20 + 4 + keys.size * 111 + 4 + morphKeys.size * 23 + 4 + 4 + 4 + 4 + (4 + 1 + 4 + ikNames.size * 21)
        val buf = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        buf.put(fixed("Vocaloid Motion Data 0002", 30))
        buf.put(fixed(modelName, 20))
        buf.putInt(keys.size)
        // linear interpolation for X, Y, Z and rotation: (x1, y1) = (20, 20), (x2, y2) = (107, 107)
        val row = byteArrayOf(20, 20, 20, 20, 20, 20, 20, 20, 107, 107, 107, 107, 107, 107, 107, 107)
        val interp = ByteArray(64) { i -> val r = i / 16; val c = i % 16; if (c + r < 16) row[c + r] else 0 }
        for (key in keys) {
            buf.put(fixed(key.name, 15)); buf.putInt(key.frame)
            buf.putFloat(key.pos.x.toFloat()); buf.putFloat(key.pos.y.toFloat()); buf.putFloat(key.pos.z.toFloat())
            buf.putFloat(key.rot.x.toFloat()); buf.putFloat(key.rot.y.toFloat()); buf.putFloat(key.rot.z.toFloat()); buf.putFloat(key.rot.w.toFloat())
            buf.put(interp)
        }
        buf.putInt(morphKeys.size)
        for (m in morphKeys) { buf.put(fixed(m.name, 15)); buf.putInt(m.frame); buf.putFloat(m.weight) }
        buf.putInt(0) // camera
        buf.putInt(0) // light
        buf.putInt(0) // self shadow
        buf.putInt(1) // IK / display keys: one, at frame 0
        buf.putInt(0); buf.put(1.toByte()); buf.putInt(ikNames.size)
        for (nme in ikNames) { buf.put(fixed(nme, 20)); buf.put(0.toByte()) }
        out.write(buf.array(), 0, buf.position())
        return Result(n + 1, keys.size, buf.position(), morphKeys.size)
    }
}
