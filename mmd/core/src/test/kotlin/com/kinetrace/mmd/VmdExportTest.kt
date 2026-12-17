package com.kinetrace.mmd

import com.kinetrace.core.capture.CaptureIO
import com.kinetrace.core.export.VmdExporter
import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Vec3
import com.kinetrace.core.motion.MotionClip
import com.kinetrace.core.reconstruction.Pose3DReconstructor
import com.kinetrace.core.skeleton.HumanSkeleton as H
import com.kinetrace.core.timeline.AnimationTimeline
import com.kinetrace.mmd.anim.MmdRuntime
import com.kinetrace.mmd.anim.MotionBinding
import com.kinetrace.mmd.format.MmdLoader
import com.kinetrace.mmd.format.VmdParser
import com.kinetrace.mmd.io.LeReader
import com.kinetrace.mmd.model.MmdModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * KineTrace's own VMD export (no Blender): real-video captures are reconstructed, exported and played in the
 * MMD runtime on two different MMD models; every limb must point where the capture points.
 */
class VmdExportTest {
    private val fixtures = File("../../core/src/test/resources/fixtures")
    private fun clip(name: String): MotionClip = Pose3DReconstructor().reconstruct(File(fixtures, name).inputStream().use { CaptureIO.read(it) })

    private fun export(c: MotionClip): ByteArray = ByteArrayOutputStream().also { VmdExporter.write(c, it) }.toByteArray()

    @Test fun formatAndNames() {
        val c = clip("warrior.ktcap")
        val bytes = export(c)
        File("build/vmd_export_warrior.vmd").writeBytes(bytes)   // for the MMD Tools cross-check
        val m = VmdParser.parse(bytes)
        val expectedLast = ((c.frameCount - 1) / c.fps * 30 + 1e-6).toInt()
        println("warrior: ${c.frameCount} frames @ ${c.fps} fps -> VMD frames 0-${m.maxFrame}, ${m.bones.size} bone tracks, ${m.boneKeyCount} keys, ${bytes.size} bytes")
        assertEquals(expectedLast, m.maxFrame)
        assertEquals(1, m.ik.size); assertTrue(m.ik[0].enabled.values.none { it })
        assertTrue(m.bones.keys.all { LeReader.SJIS.newEncoder().canEncode(it) && it.toByteArray(LeReader.SJIS).size <= 15 })
        // every bone name is a real bone of a standard MMD model
        val teto = MmdLoader.loadModel(TestAssets.file("teto/Kasane Teto SV_TEX.pmx").readBytes())
        val unknown = m.bones.keys - teto.bones.map { LeReader.vmdKey(it.name, 15) }.toSet()
        assertTrue("unknown names: $unknown", unknown.isEmpty())
    }

    @Test fun pmxModelFollowsCapture() = follow("teto/Kasane Teto SV_TEX.pmx", maxLimbDeg = 1.0)

    /** An older PMD model with slightly different rest angles and no 上半身2 / 親指０: still close. */
    @Test fun pmdModelFollowsCapture() = follow("three/miku/miku_v2.pmd", maxLimbDeg = 10.0)

    /** A 60 fps clip of the same motion gives the same 30 fps VMD (sampling by time). */
    @Test fun frameRateIndependent() {
        val c30 = clip("people-detection.ktcap")
        val n60 = (c30.frameCount - 1) * 2 + 1
        val c60 = MotionClip(c30.skeleton, c30.fps * 2, n60)
        val rot = Array(c30.jointCount) { Quat.IDENTITY }
        for (f in 0 until n60) {
            val root = AnimationTimeline.sample(c30, f / 2.0, rot)
            c60.setRoot(f, root); for (j in rot.indices) c60.setRotation(f, j, rot[j])
        }
        val a = VmdParser.parse(export(c30)); val b = VmdParser.parse(export(c60))
        assertEquals(a.maxFrame, b.maxFrame)
        var worst = 0.0
        for ((name, ka) in a.bones) {
            val kb = b.bones.getValue(name)
            for (i in ka.indices) {
                worst = maxOf(worst, Math.toDegrees(Quat.angleBetween(ka[i].rotation, kb[i].rotation)), (ka[i].position - kb[i].position).length())
            }
        }
        println("30 vs 60 fps clip: ${c30.fps} fps ${c30.frameCount} frames / ${c60.fps} fps ${c60.frameCount} frames -> VMD 0-${a.maxFrame}; worst difference %.4f".format(worst))
        assertTrue(worst < 0.05)
    }

    private fun follow(modelPath: String, maxLimbDeg: Double) {
        val model = MmdLoader.loadModel(TestAssets.file(modelPath).readBytes())
        for (fx in listOf("warrior.ktcap", "people-detection.ktcap", "face-demographics-walking.ktcap")) {
            val c = clip(fx)
            val motion = VmdParser.parse(export(c))
            val bind = MotionBinding(model, motion)
            val rt = MmdRuntime(model)
            val segs = ArrayList<Triple<String, Pair<String, String>, Pair<Int, Int>>>()
            for (left in listOf(true, false)) {
                val s = if (left) "左" else "右"; val si = if (left) 0 else 1
                segs += Triple("braço $s", "${s}腕" to "${s}ひじ", H.arm(left) to H.foreArm(left))
                segs += Triple("antebraço $s", "${s}ひじ" to "${s}手首", H.foreArm(left) to H.hand(left))
                segs += Triple("coxa $s", "${s}足" to "${s}ひざ", H.upLeg(left) to H.leg(left))
                segs += Triple("canela $s", "${s}ひざ" to "${s}足首", H.leg(left) to H.foot(left))
                segs += Triple("pé $s", "${s}足首" to "${s}つま先", H.foot(left) to H.toe(left))
                segs += Triple("indicador $s", "${s}人指１" to "${s}人指２", H.FINGERS[si][1][0] to H.FINGERS[si][1][1])
            }
            segs += Triple("pescoço", "首" to "頭", H.NECK to H.HEAD)
            val err = HashMap<String, Double>()
            val rot = Array(c.jointCount) { Quat.IDENTITY }
            for (f in 0..motion.maxFrame step 3) {
                bind.apply(f.toFloat(), rt); rt.update()
                val root = AnimationTimeline.sample(c, f / 30.0 * c.fps, rot)
                val (p, _) = c.skeleton.forwardKinematics(root, rot)
                for ((label, t, sj) in segs) {
                    val a = model.boneByName[t.first] ?: continue; val b = model.boneByName[t.second] ?: continue
                    val tv = rt.worldPos[b] - rt.worldPos[a]
                    val td = Vec3(tv.x, tv.y, -tv.z).normalized()          // MMD -> KineTrace axes
                    val sd = (p[sj.second] - p[sj.first]).normalized()
                    val e = Math.toDegrees(kotlin.math.acos((td dot sd).coerceIn(-1.0, 1.0)))
                    err[label] = maxOf(err[label] ?: 0.0, e)
                }
            }
            println("$modelPath / $fx: " + err.entries.sortedBy { it.key }.joinToString(", ") { "%s %.1f°".format(it.key, it.value) })
            val limbs = err.filterKeys { !it.startsWith("pescoço") && !it.startsWith("indicador") }
            assertTrue("$fx: ${limbs.maxByOrNull { it.value }}", limbs.values.all { it < maxLimbDeg })
        }
    }

    /** MMD Tools (Blender) loading the same exported file: oracle/vmd_export_warrior.tsv (Blender frame = VMD + 1). */
    @Test fun mmdToolsReadsTheSamePose() {
        val model = MmdLoader.loadModel(TestAssets.file("teto/Kasane Teto SV_TEX.pmx").readBytes())
        // the exported file the oracle was produced from (tools/mmd/oracle_dump_pose.py), kept next to it
        val motion = VmdParser.parse(TestAssets.file("oracle/vmd_export_warrior.vmd").readBytes())
        val bind = MotionBinding(model, motion); val rt = MmdRuntime(model)
        val ref = HashMap<String, HashMap<String, Vec3>>()
        TestAssets.file("oracle/vmd_export_warrior.tsv").forEachLine { l -> val p = l.split('\t'); ref.getOrPut(p[0]) { HashMap() }[p[1]] = Vec3(p[2].toDouble(), p[3].toDouble(), p[4].toDouble()) }
        var worst = 0.0; var wn = ""
        for ((fr, bones) in ref) {
            if (fr == "rest") continue
            bind.apply(fr.toFloat() - 1f, rt); rt.update()
            for ((n, p) in bones) { val i = model.boneByName[n] ?: continue; val e = (rt.worldPos[i] - p).length(); if (e > worst) { worst = e; wn = "$n@$fr" } }
        }
        println("MMD Tools vs KineStage on the exported VMD: worst bone error %.5f MMD units ($wn)".format(worst))
        assertTrue(worst < 1e-3)
    }

    /** The head's rotation relative to the chest must survive the export (yaw / pitch / roll). */
    @Test fun headOrientationTransfers() {
        val model = MmdLoader.loadModel(TestAssets.file("teto/Kasane Teto SV_TEX.pmx").readBytes())
        for (fx in listOf("warrior.ktcap", "people-detection.ktcap", "face-demographics-walking.ktcap")) {
            val c = clip(fx)
            val motion = VmdParser.parse(export(c)); val bind = MotionBinding(model, motion); val rt = MmdRuntime(model)
            val rot = Array(c.jointCount) { Quat.IDENTITY }
            var worst = 0.0
            val kt = ArrayList<Double>()
            for (f in 0..motion.maxFrame step 2) {
                bind.apply(f.toFloat(), rt); rt.update()
                val root = AnimationTimeline.sample(c, f / 30.0 * c.fps, rot)
                val (_, g) = c.skeleton.forwardKinematics(root, rot)
                val relKt = g[H.SPINE2].conjugate() * g[H.HEAD]
                val relKtMmd = Quat(relKt.w, -relKt.x, -relKt.y, relKt.z)          // KineTrace -> MMD axes
                val relMmd = rt.worldRot[model.boneByName.getValue("上半身2")].conjugate() * rt.worldRot[model.boneByName.getValue("頭")]
                worst = maxOf(worst, Math.toDegrees(Quat.angleBetween(relKtMmd, relMmd)))
                val fw = relKt.rotate(Vec3.UNIT_Z); kt.add(Math.toDegrees(kotlin.math.atan2(fw.x, fw.z)))
            }
            println("head transfer $fx: worst difference %.2f°, KineTrace head yaw vs chest median %.1f°".format(worst, kt.sorted()[kt.size / 2]))
            assertTrue(worst < 0.5)
        }
    }

    /** Face: every exported morph exists in a standard model, and the eyes turn towards the side the person looks. */
    @Test fun faceMorphsAndGaze() {
        val model = MmdLoader.loadModel(TestAssets.file("teto/Kasane Teto SV_TEX.pmx").readBytes())
        val c = clip("warrior.ktcap")
        val L = com.kinetrace.core.capture.FaceLm
        val fc = com.kinetrace.core.motion.FaceTrack(c.frameCount)
        for (f in 0 until c.frameCount) {
            fc.confidence[f] = 1f
            // first half: looks to the subject's left with the left eye closed; second half: mouth open "a"
            if (f < c.frameCount / 2) { fc.set(f, L.LOOK_OUT_L, 1f); fc.set(f, L.LOOK_IN_R, 1f); fc.set(f, L.BLINK_L, 1f) }
            else fc.set(f, L.JAW_OPEN, 0.6f)
        }
        c.face = fc
        val motion = VmdParser.parse(export(c))
        val names = model.morphs.map { LeReader.vmdKey(it.name, 15) }.toSet()
        println("face morphs in VMD: ${motion.morphs.keys}; missing in model: ${motion.morphs.keys - names}")
        assertTrue(motion.morphs.keys.containsAll(com.kinetrace.core.face.MmdFaceMapping.MORPHS))
        assertTrue((motion.morphs.keys - names).isEmpty())
        val bind = MotionBinding(model, motion); val rt = MmdRuntime(model)
        bind.apply(2f, rt); rt.update()
        // relative to the head (the warrior pose turns the head itself); MMD: the model looks towards -Z, left is +X
        val eye = model.boneByName.getValue("左目"); val head = model.boneByName.getValue("頭")
        val look = (rt.worldRot[head].conjugate() * rt.worldRot[eye]).rotate(Vec3(0.0, 0.0, -1.0))
        println("left eye, in the head's frame, looks towards %s (model's left is +X)".format(look))
        assertTrue(look.x > 0.1)
        assertEquals(1f, rt.morphWeights[model.morphByName.getValue("ウィンク")], 0.01f)
        bind.apply(motion.maxFrame - 2f, rt); rt.update()
        assertTrue(rt.morphWeights[model.morphByName.getValue("あ")] > 0.5f)
        assertEquals(0f, rt.morphWeights[model.morphByName.getValue("ウィンク")], 0.01f)
    }
}
