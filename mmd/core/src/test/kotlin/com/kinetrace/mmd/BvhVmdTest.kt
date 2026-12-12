package com.kinetrace.mmd

import com.kinetrace.core.math.Vec3
import com.kinetrace.mmd.anim.MmdRuntime
import com.kinetrace.mmd.anim.MotionBinding
import com.kinetrace.mmd.format.MmdLoader
import com.kinetrace.mmd.format.VmdParser
import com.kinetrace.mmd.io.LeReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A KineTrace capture (BVH) retargeted onto Teto and exported as VMD (tools/mmd/bvh_to_vmd.py):
 * every bone name must exist in the model, and playing it with MMD's leg IK on must reproduce the captured
 * pose (the retarget's own forward-kinematics pose, exported next to the VMD).
 */
class BvhVmdTest {
    /** 30 fps capture (20261211_171652.bvh). */
    @Test fun tetoCapture() = check("oracle/teto_bvh.vmd", "oracle/teto_bvh_ref.tsv", 704)

    /** 60 fps capture (jamal.bvh, 767 frames, constant head tilt removed): resampled to 30 fps, head level. */
    @Test fun tetoCapture60fps() = check("oracle/teto_jamal.vmd", "oracle/teto_jamal_ref.tsv", 383, maxHeadTilt = 3.0)

    private fun check(vmd: String, refFile: String, lastFrame: Int, maxHeadTilt: Double? = null) {
        val model = MmdLoader.loadModel(TestAssets.file("teto/Kasane Teto SV_TEX.pmx").readBytes())
        val bytes = TestAssets.file(vmd).readBytes()
        val motion = VmdParser.parse(bytes)
        println("VMD model name '${motion.modelName}', ${motion.bones.size} bone tracks, ${motion.boneKeyCount} keys, ${motion.morphs.size} morph tracks, maxFrame ${motion.maxFrame}, ik keys ${motion.ik.size}")
        // every name must be a Teto bone (VMD stores names truncated to 15 Shift-JIS bytes)
        val modelKeys = model.bones.map { LeReader.vmdKey(it.name, 15) }.toSet()
        val unknown = motion.bones.keys.filter { it !in modelKeys }
        println("bone tracks: " + motion.bones.keys.sorted().joinToString(" "))
        assertTrue("names not in Teto: $unknown", unknown.isEmpty())
        val bind = MotionBinding(model, motion)
        assertEquals(motion.bones.size, bind.boundBones)
        assertTrue(bind.unboundBoneNames.isEmpty())
        // duplicated names inside the model would make a track ambiguous
        val dup = model.bones.groupBy { LeReader.vmdKey(it.name, 15) }.filter { it.value.size > 1 }.keys
        assertTrue("ambiguous bone names in model: $dup", dup.none { it in motion.bones.keys })

        val ref = HashMap<Int, HashMap<String, Vec3>>()
        TestAssets.file(refFile).forEachLine { l ->
            val p = l.split('\t'); ref.getOrPut(p[0].toInt()) { HashMap() }[p[1]] = Vec3(p[2].toDouble(), p[3].toDouble(), p[4].toDouble())
        }
        val rt = MmdRuntime(model)
        val check = listOf("センター", "下半身", "上半身", "上半身2", "首", "頭", "左腕", "右腕", "左ひじ", "右ひじ", "左手首", "右手首", "左足", "右足", "左ひざ", "右ひざ", "左足首", "右足首", "左つま先", "右つま先", "左中指１", "右中指１")
        val worst = HashMap<String, Double>(); var sum = 0.0; var n = 0
        val headTilt = ArrayList<Double>()
        val hist = HashMap<String, ArrayList<Double>>()
        for ((f, bones) in ref.toSortedMap()) {
            bind.apply(f.toFloat(), rt); rt.update()
            // sideways tilt of the head relative to the floor (MMD: +X is the model's left)
            val hx = rt.worldRot[model.boneByName.getValue("頭")].rotate(Vec3.UNIT_X)
            headTilt.add(Math.toDegrees(kotlin.math.atan2(hx.y, kotlin.math.hypot(hx.x, hx.z))))
            for (name in check) {
                val i = model.boneByName[name] ?: continue
                val p = bones[name] ?: continue
                val e = (rt.worldPos[i] - p).length()
                worst[name] = maxOf(worst[name] ?: 0.0, e); sum += e; n++
                if (name == "左ひざ" || name == "左足首") hist.getOrPut(name) { ArrayList() }.add(e)
            }
        }
        println("frames ${ref.size}, mean error %.4f MMD units (%.2f mm)".format(sum / n, sum / n * 80))
        val ht = headTilt.sorted()
        println("head sideways tilt vs floor: median %.1f°, p10 %.1f°, p90 %.1f°".format(ht[ht.size / 2], ht[ht.size / 10], ht[ht.size * 9 / 10]))
        if (maxHeadTilt != null) assertTrue("head leans to one side: ${ht[ht.size / 2]}", kotlin.math.abs(ht[ht.size / 2]) < maxHeadTilt)
        for ((k, v) in hist) { val so = v.sorted(); println("  $k: median %.4f p90 %.4f p99 %.4f; frames > 0.05: ${v.count { it > 0.05 }}".format(so[so.size / 2], so[so.size * 9 / 10], so[so.size * 99 / 100])) }
        for (name in check) println("  %-6s worst %.4f".format(name, worst[name] ?: -1.0))
        assertEquals(lastFrame, motion.maxFrame)
        assertEquals(lastFrame + 1, ref.size)
        assertTrue("upper body differs", check.filter { !it.contains("足") && !it.contains("ひざ") && !it.contains("つま先") }.all { (worst[it] ?: 0.0) < 0.05 })
        assertTrue("legs differ", listOf("左足首", "右足首", "左ひざ", "右ひざ", "左つま先", "右つま先").all { (worst[it] ?: 0.0) < 0.5 })
    }
}
