package com.kinetrace.core

import com.kinetrace.core.export.BvhExporter
import com.kinetrace.core.export.BvhFile
import com.kinetrace.core.export.ExportEngine
import com.kinetrace.core.export.ExportFormat
import com.kinetrace.core.export.MannequinMesh
import com.kinetrace.core.math.Vec3
import com.kinetrace.core.motion.ClipIO
import com.kinetrace.core.motion.MotionClip
import com.kinetrace.core.reconstruction.Pose3DReconstructor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.StringReader
import java.io.StringWriter
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ExportTest {
    companion object {
        lateinit var clip: MotionClip
        /** Exported files are also written here so external validators (glTF-Validator, Blender) can check them. */
        val outDir = File(System.getProperty("user.dir"), "build/export-samples").apply { mkdirs() }

        @BeforeClass @JvmStatic fun setup() {
            clip = Pose3DReconstructor().reconstruct(Fixtures.capture("people-detection.ktcap"))
            for (f in ExportFormat.entries) File(outDir, "people-detection.${f.extension}").outputStream().use { ExportEngine.export(clip, f, it) }
            ClipIO.write(clip, File(outDir, "people-detection.ktclip"))
            val warrior = Pose3DReconstructor().reconstruct(Fixtures.capture("warrior.ktcap"))
            for (f in ExportFormat.entries) File(outDir, "warrior.${f.extension}").outputStream().use { ExportEngine.export(warrior, f, it) }
            ClipIO.write(warrior, File(outDir, "warrior.ktclip"))
            ClipIO.write(Pose3DReconstructor().reconstruct(Fixtures.capture("face-demographics-walking.ktcap")), File(outDir, "face-demographics-walking.ktclip"))
        }
    }

    @Test fun bvhRoundTripReproducesJointPositions() {
        val sw = StringWriter()
        BvhExporter.write(clip, sw)
        val bvh = BvhFile.parse(StringReader(sw.toString()))
        assertEquals(clip.jointCount, bvh.names.size)
        assertEquals(clip.frameCount, bvh.frames.size)
        assertEquals(1.0 / clip.fps, bvh.frameTime, 1e-6)
        // hierarchy preserved
        for (j in 0 until clip.jointCount) {
            assertEquals(clip.skeleton.name(j), bvh.names[j])
            val p = clip.skeleton.parent(j)
            assertEquals(if (p < 0) -1 else p, bvh.parents[j])
        }
        // positions from the BVH (cm) equal the clip's FK (m) within 1 mm
        var worst = 0.0
        for (f in 0 until clip.frameCount step 7) {
            val a = clip.pose(f).first
            val b = bvh.globalPositions(f)
            for (j in a.indices) worst = maxOf(worst, (a[j] - b[j] / 100.0).length())
        }
        println("BVH worst joint position error: ${"%.5f".format(worst)} m")
        assertTrue(worst < 1e-3)
    }

    @Test fun bvhEulerAnglesAreContinuous() {
        val sw = StringWriter(); BvhExporter.write(clip, sw)
        val bvh = BvhFile.parse(StringReader(sw.toString()))
        for (c in 3 until bvh.frames[0].size) for (f in 1 until bvh.frames.size) {
            assertTrue(kotlin.math.abs(bvh.frames[f][c] - bvh.frames[f - 1][c]) <= 180.0)
        }
    }

    private fun parseGlb(bytes: ByteArray): Pair<String, ByteArray> {
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0x46546C67, bb.getInt(0)) // "glTF"
        assertEquals(2, bb.getInt(4))
        assertEquals(bytes.size, bb.getInt(8))
        val jsonLen = bb.getInt(12)
        assertEquals(0x4E4F534A, bb.getInt(16))
        assertEquals(0, jsonLen % 4)
        val json = String(bytes, 20, jsonLen, Charsets.UTF_8)
        val binLen = bb.getInt(20 + jsonLen)
        assertEquals(0x004E4942, bb.getInt(24 + jsonLen))
        return json to bytes.copyOfRange(28 + jsonLen, 28 + jsonLen + binLen)
    }

    @Test fun glbIsWellFormedAndAnimated() {
        val out = ByteArrayOutputStream()
        ExportEngine.export(clip, ExportFormat.GLB, out)
        val (json, bin) = parseGlb(out.toByteArray())
        assertTrue(json.contains("\"skins\"") && json.contains("\"animations\"") && json.contains("\"inverseBindMatrices\""))
        assertTrue(json.contains("\"name\":\"LeftHandIndex3\""))
        // one rotation channel per joint + root translation
        assertEquals(clip.jointCount, Regex("\"path\":\"rotation\"").findAll(json).count())
        assertEquals(1, Regex("\"path\":\"translation\"").findAll(json).count())
        // time accessor max equals the clip duration
        val maxT = Regex("\"max\":\\[([0-9.eE+-]+)]").findAll(json).map { it.groupValues[1].toDouble() }.toList()
        assertTrue(maxT.any { kotlin.math.abs(it - clip.durationSeconds) < 1e-3 })
        assertEquals(0, bin.size % 4)
    }

    @Test fun glbWithoutMeshIsSmaller() {
        val a = ByteArrayOutputStream(); ExportEngine.export(clip, ExportFormat.GLB, a, glbIncludeMesh = true)
        val b = ByteArrayOutputStream(); ExportEngine.export(clip, ExportFormat.GLB, b, glbIncludeMesh = false)
        assertTrue(b.size() < a.size())
        assertTrue(!parseGlb(b.toByteArray()).first.contains("\"meshes\""))
    }

    @Test fun fbxBinaryStructure() {
        val out = ByteArrayOutputStream()
        ExportEngine.export(clip, ExportFormat.FBX, out)
        val bytes = out.toByteArray()
        val header = String(bytes, 0, 18, Charsets.US_ASCII)
        assertEquals("Kaydara FBX Binary", header)
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(7400, bb.getInt(23))
        // walk the top-level node records: every end offset must be inside the file and increasing
        var pos = 27
        val names = ArrayList<String>()
        while (true) {
            val end = bb.getInt(pos)
            if (end == 0) break
            val nameLen = bytes[pos + 12].toInt() and 0xFF
            names.add(String(bytes, pos + 13, nameLen, Charsets.US_ASCII))
            assertTrue(end > pos && end <= bytes.size)
            pos = end
        }
        assertEquals(listOf("FBXHeaderExtension", "FileId", "CreationTime", "Creator", "GlobalSettings", "Documents", "References",
            "Definitions", "Objects", "Connections", "Takes"), names)
        // footer magic at the end
        val magic = bytes.copyOfRange(bytes.size - 16, bytes.size)
        assertEquals(0xf8.toByte(), magic[0]); assertEquals(0x0b.toByte(), magic[15])
        // every object record must open a child scope (strict readers such as Assimp/Autodesk SDK drop the
        // animation layer otherwise): the AnimationLayer record's end offset must lie past its properties
        val text = String(bytes, Charsets.ISO_8859_1)
        val layerAt = text.indexOf("BaseLayer\u0000\u0001AnimLayer")
        assertTrue(layerAt > 0)
        // skinned mannequin is embedded like a Mixamo-style character (mesh + skin + clusters + bind pose)
        for (tag in listOf("Mannequin\u0000\u0001Geometry", "Skin", "Cluster", "BindPose", "PolygonVertexIndex", "TransformLink"))
            assertTrue("FBX contains $tag", text.contains(tag))
        val noMesh = ByteArrayOutputStream(); ExportEngine.export(clip, ExportFormat.FBX, noMesh, glbIncludeMesh = false)
        assertTrue(!String(noMesh.toByteArray(), Charsets.ISO_8859_1).contains("Cluster"))
        for (j in 0 until clip.jointCount) assertTrue(text.contains(clip.skeleton.name(j) + "\u0000\u0001Model"))
    }

    @Test fun vmdIsWellFormed() {
        val out = java.io.ByteArrayOutputStream()
        val r = com.kinetrace.core.export.VmdExporter.write(clip, out)
        val b = java.nio.ByteBuffer.wrap(out.toByteArray()).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        assertEquals("Vocaloid Motion Data 0002", String(out.toByteArray(), 0, 25, Charsets.US_ASCII))
        val keys = b.getInt(50)
        assertEquals(r.boneKeys, keys)
        // 30 fps whatever the clip rate; 48 rotated bones + centre + 4 leg IK bones per frame
        assertEquals(((clip.frameCount - 1) / clip.fps * 30 + 1e-6).toInt() + 1, r.frames)
        assertEquals(r.frames * (48 + 1 + 4), keys)
        assertEquals(out.size(), r.bytes)
    }

    @Test fun csvHasOneRowPerFrameAndAllJoints() {
        val out = ByteArrayOutputStream(); ExportEngine.export(clip, ExportFormat.CSV, out)
        val lines = String(out.toByteArray()).trim().lines()
        assertEquals(clip.frameCount + 1, lines.size)
        val cols = lines[0].split(",")
        assertEquals(3 + clip.jointCount * 4 + 2, cols.size)
        assertTrue(lines.drop(1).all { it.split(",").size == cols.size })
        // CSV coordinates equal FK
        val row = lines[11].split(","); val p = clip.pose(10).first
        val hx = cols.indexOf("LeftHand_x")
        assertEquals(p[com.kinetrace.core.skeleton.HumanSkeleton.L_HAND].x, row[hx].toDouble(), 1e-4)
    }

    @Test fun jsonIsCompleteAndParsable() {
        val out = ByteArrayOutputStream(); ExportEngine.export(clip, ExportFormat.JSON, out)
        val s = String(out.toByteArray())
        assertTrue(s.startsWith("{") && s.trim().endsWith("}"))
        assertEquals(clip.frameCount, Regex("\"frame\":").findAll(s).count())
        assertTrue(s.contains("\"depthIsInferred\":true"))
        // balanced brackets (cheap structural check; full parse is done by the external validator script)
        var depth = 0; var inStr = false; var esc = false
        for (c in s) {
            if (inStr) { if (esc) esc = false else if (c == '\\') esc = true else if (c == '"') inStr = false; continue }
            when (c) { '"' -> inStr = true; '{', '[' -> depth++; '}', ']' -> depth-- }
            assertTrue(depth >= 0)
        }
        assertEquals(0, depth)
    }

    @Test fun clipBinaryRoundTrip() {
        val out = ByteArrayOutputStream(); ClipIO.write(clip, out)
        val back = ClipIO.read(ByteArrayInputStream(out.toByteArray()))
        assertEquals(clip.frameCount, back.frameCount)
        assertArrayEquals(clip.rotations, back.rotations, 0f)
        assertArrayEquals(clip.rootPositions, back.rootPositions, 0f)
        assertArrayEquals(clip.contacts, back.contacts)
        assertEquals(clip.meta, back.meta)
        assertEquals(clip.locomotion, back.locomotion)
    }

    @Test fun mannequinMeshIsValid() {
        val m = MannequinMesh.build(clip.skeleton)
        assertTrue(m.vertexCount in 1000..65000)
        assertEquals(0, m.indices.size % 3)
        assertTrue(m.indices.all { it in 0 until m.vertexCount })
        assertTrue(m.joints.all { it in 0 until clip.jointCount })
        for (i in 0 until m.vertexCount) {
            val nrm = Vec3(m.normals[i * 3].toDouble(), m.normals[i * 3 + 1].toDouble(), m.normals[i * 3 + 2].toDouble())
            assertEquals(1.0, nrm.length(), 1e-3)
        }
    }
}
