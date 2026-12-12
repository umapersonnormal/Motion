package com.kinetrace.mmd

import com.kinetrace.core.math.Vec3
import com.kinetrace.mmd.anim.MmdRuntime
import com.kinetrace.mmd.anim.MotionBinding
import com.kinetrace.mmd.format.MmdLoader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Compares bone positions with Blender + MMD Tools posing the same model under the same VMD
 * (oracle produced by tools/mmd/oracle_dump_pose.py; MMD Tools puts VMD frame 0 on Blender frame 1).
 *
 * Bones outside IK chains must match (exactly on key frames; between keys Blender interpolates quaternion
 * components separately while MMD slerps, which leaves a few millimetres at finger tips). IK chains are solved by different algorithms (MMD's CCD with a
 * per-iteration angle limit here, Blender's unconstrained solver there), so for them only the leg effectors
 * are required to land where the oracle puts them.
 */
class OracleTest {
    @Test fun mikuWavefile() = compare("oracle/miku_wave.tsv", 0.06)

    /** The first key frame and a frame after the last key: every track sits on a key, nothing is interpolated. */
    @Test fun mikuOnKeys() = compare("oracle/miku_keys.tsv", 1e-3)

    /** PMX with append (付与) bones: D-bones of the legs, twist distribution, eye/shoulder helpers. */
    @Test fun tetoWavefile() = compare("oracle/teto_wave.tsv", 0.06, model = "teto/Kasane Teto SV_TEX.pmx")

    private fun compare(oracle: String, fkTol: Double, only: Set<String>? = null, model: String = "three/miku/miku_v2.pmd") {
        val model = MmdLoader.loadModel(TestAssets.file(model).readBytes())
        val motion = MmdLoader.loadMotion(TestAssets.file("three/vmds/wavefile_v2.vmd").readBytes())
        val ref = LinkedHashMap<String, HashMap<String, Vec3>>()
        TestAssets.file(oracle).forEachLine { l ->
            val p = l.split('\t')
            ref.getOrPut(p[0]) { HashMap() }[p[1]] = Vec3(p[2].toDouble(), p[3].toDouble(), p[4].toDouble())
        }
        val rt = MmdRuntime(model)
        val bind = MotionBinding(model, motion)
        println("bound ${bind.boundBones}/${model.bones.size}")
        for ((n, p) in ref.getValue("rest")) {
            val i = model.boneByName[n] ?: continue
            assertTrue("rest $n", (model.bones[i].position - p).length() < 1e-3)
        }
        // bones moved by an IK chain: the links and everything below them
        val ikAffected = BooleanArray(model.bones.size)
        for (b in model.bones) b.ik?.links?.forEach { ikAffected[it.bone] = true }
        for (i in model.bones.indices) { var p = model.bones[i].parent; while (p >= 0 && !ikAffected[i]) { if (ikAffected[p]) ikAffected[i] = true; p = model.bones[p].parent } }
        val effectors = listOf("左足首", "右足首")
        var worstFk = 0.0; var worstFkName = ""; var worstEff = 0.0
        for ((frame, bones) in ref) {
            if (frame == "rest" || (only != null && frame !in only)) continue
            bind.apply(frame.toFloat() - 1f, rt); rt.update()
            for ((name, p) in bones) {
                val i = model.boneByName[name] ?: continue
                val e = (rt.worldPos[i] - p).length()
                if (frame == "2811" && e > 1e-3) println("  2811 $name %.4f".format(e))
                if (!ikAffected[i] && e > worstFk) { worstFk = e; worstFkName = "$name@$frame" }
                if (name in effectors) worstEff = maxOf(worstEff, e)
            }
        }
        println("worst FK error %.6f ($worstFkName); worst ankle error %.4f".format(worstFk, worstEff))
        assertTrue("FK error $worstFk at $worstFkName", worstFk < fkTol)
        assertTrue("ankle error $worstEff", worstEff < 0.2)
    }
}
