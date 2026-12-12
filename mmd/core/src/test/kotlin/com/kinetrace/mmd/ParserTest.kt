package com.kinetrace.mmd

import com.kinetrace.mmd.format.MmdLoader
import com.kinetrace.mmd.format.VmdParser
import com.kinetrace.mmd.format.VpdParser
import com.kinetrace.mmd.model.MmdMorph
import com.kinetrace.mmd.model.RigidMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Counts and sample values are the ones reported by Blender + MMD Tools for the same files. */
class ParserTest {
    private val teto = "teto/Kasane Teto SV_TEX.pmx"

    @Test fun pmxTeto() {
        val m = MmdLoader.loadModel(TestAssets.file(teto).readBytes())
        assertEquals("重音テト", m.name)
        assertEquals(67006, m.vertexCount)
        assertEquals(108224, m.indices.size / 3)
        assertEquals(26, m.textures.size)
        assertEquals(56, m.materials.size)
        assertEquals(108224 * 3, m.materials.sumOf { it.indexCount })
        assertEquals(232, m.bones.size)
        assertEquals("全ての親", m.bones[0].name)
        assertEquals(6, m.bones.count { it.isIk })
        assertEquals(18, m.bones.count { it.appendRotate || it.appendTranslate })
        assertEquals(100, m.morphs.size)
        assertEquals(24, m.morphs.count { it is MmdMorph.Material })
        assertEquals(1, m.morphs.count { it is MmdMorph.Group })
        assertEquals(73, m.morphs.count { it is MmdMorph.Vertex })
        assertEquals(2, m.morphs.count { it is MmdMorph.Bone })
        assertEquals(11, m.displayFrames.size)
        assertEquals(130, m.rigidBodies.size)
        assertEquals(198, m.joints.size)
        val r0 = m.rigidBodies[0]
        assertEquals("頭", r0.name); assertEquals(RigidMode.FOLLOW_BONE, r0.mode); assertEquals(0, r0.group); assertEquals(65523, r0.collisionMask)
        assertEquals(0.06104699522256851, m.positions[0].toDouble(), 1e-6)
        assertEquals(17.732954025268555, m.positions[1].toDouble(), 1e-6)
        assertEquals(-0.9974449276924133, m.positions[2].toDouble(), 1e-6)
        assertTrue(m.indices.all { it in 0 until m.vertexCount })
    }

    @Test fun pmxTetoSv() {
        val m = MmdLoader.loadModel(TestAssets.file("teto/Kasane Teto SV.pmx").readBytes())
        assertEquals(15, m.textures.size); assertEquals(112, m.morphs.size)
        assertEquals(36, m.morphs.count { it is MmdMorph.Material })
    }

    @Test fun pmdMiku() {
        val m = MmdLoader.loadModel(TestAssets.file("three/miku/miku_v2.pmd").readBytes())
        assertEquals("初音ミク", m.name)
        assertEquals(12354, m.vertexCount)
        assertEquals(22961, m.indices.size / 3)
        assertEquals(17, m.materials.size)
        assertEquals(7275, m.materials[0].indexCount)
        assertEquals(140, m.bones.size)
        assertEquals("センター", m.bones[0].name)
        assertEquals(7, m.bones.count { it.isIk })
        assertEquals(0.03f * 4, m.bones.first { it.isIk }.ik!!.limitAngle, 1e-4f)
        assertEquals(31 - 1, m.morphs.size) // 31 records in the file, the first is the PMD "base" morph
        assertEquals(45, m.rigidBodies.size)
        assertEquals(27, m.joints.size)
        assertEquals("toon01.bmp", m.pmdToonNames!![0])
        assertTrue(m.materials[0].sharedToon); assertEquals(0, m.materials[0].toon)
        // knee links get the MMD X-axis limit
        assertTrue(m.bones.filter { it.isIk }.flatMap { it.ik!!.links }.any { it.hasLimit })
        for (mo in m.morphs) if (mo is MmdMorph.Vertex) assertTrue(mo.vertices.all { it in 0 until m.vertexCount })
    }

    @Test fun vmdDance() {
        val v = VmdParser.parse(TestAssets.file("three/vmds/wavefile_v2.vmd").readBytes())
        assertEquals("初音ミク", v.modelName)
        assertEquals(140, v.bones.size); assertEquals(14160, v.boneKeyCount)
        assertEquals(31, v.morphs.size); assertEquals(1279, v.morphKeyCount)
        assertEquals(0, v.camera.size); assertEquals(2809, v.maxFrame)
        val c = v.bones.getValue("センター")[0]
        assertEquals(0, c.frame)
        assertEquals(-0.05, c.position.y, 1e-6); assertEquals(-0.45, c.position.z, 1e-6)
        // interp bytes 20,64,64,20 ... : X curve = (ip[0], ip[4], ip[8], ip[12]) = (20,20,107,107)
        assertEquals(20f / 127, c.ix.x1, 1e-6f); assertEquals(107f / 127, c.ix.x2, 1e-6f)
        val u = v.bones.getValue("上半身")[0]
        assertEquals(0.9893575310707092, u.rotation.w, 1e-6); assertEquals(0.14438223838806152, u.rotation.y, 1e-6)
    }

    @Test fun vmdCamera() {
        val v = VmdParser.parse(TestAssets.file("three/vmds/wavefile_camera.vmd").readBytes())
        assertEquals(70, v.camera.size); assertEquals(2816, v.maxFrame); assertTrue(!v.hasModelMotion)
        val c = v.camera[0]
        assertEquals(-103.88623046875f, c.distance, 1e-4f)
        assertEquals(-11.066984176635742, c.target.x, 1e-5)
        assertEquals(-0.3903590440750122, c.rotation.x, 1e-6)
        assertEquals(33f, c.fovDeg)
    }

    @Test fun vpd() {
        val p = VpdParser.parse(TestAssets.file("three/vpds/01.vpd").readBytes())
        assertEquals(93, p.bones.size); assertEquals(0, p.morphs.size)
        val (loc, rot) = p.bones.getValue("センター")
        assertEquals(-1.994186, loc.x, 1e-6); assertEquals(0.417201, rot.y / Math.sqrt(rot.w * rot.w + rot.x * rot.x + rot.y * rot.y + rot.z * rot.z), 1e-3)
        assertEquals(93, VpdParser.parse(TestAssets.file("three/vpds/02.vpd").readBytes()).bones.size)
    }
}
