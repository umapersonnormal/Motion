package com.kinetrace.core

import com.kinetrace.core.capture.CaptureData
import com.kinetrace.core.capture.CaptureFrame
import com.kinetrace.core.capture.CaptureHeader
import com.kinetrace.core.capture.CaptureIO
import com.kinetrace.core.capture.FaceLm
import com.kinetrace.core.capture.FaceObservation
import com.kinetrace.core.export.ExportEngine
import com.kinetrace.core.export.ExportFormat
import com.kinetrace.core.export.VmdExporter
import com.kinetrace.core.face.FaceReconstruction
import com.kinetrace.core.face.FaceState
import com.kinetrace.core.face.MmdFaceMapping
import com.kinetrace.core.motion.ClipIO
import com.kinetrace.core.reconstruction.Pose3DReconstructor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class FaceTrackingTest {
    private fun face(vararg kv: Pair<Int, Float>, score: Float = 1f) = FaceObservation(score, FloatArray(FaceLm.COUNT).also { a -> kv.forEach { (k, v) -> a[k] = v } }, null)

    @Test fun captureFormatKeepsTheFace() {
        val m = FloatArray(16) { it.toFloat() }
        val frames = listOf(
            CaptureFrame(0, null, null, null, face(FaceLm.JAW_OPEN to 0.7f)),
            CaptureFrame(33_333, null, null, null, null),
            CaptureFrame(66_666, null, null, null, FaceObservation(0.9f, FloatArray(FaceLm.COUNT) { it / 100f }, m)))
        val out = ByteArrayOutputStream()
        CaptureIO.Writer(out, CaptureHeader(640, 480, 30.0, 30.0, "pose", "hand")).use { w -> frames.forEach { w.write(it) } }
        val back = CaptureIO.read(ByteArrayInputStream(out.toByteArray()))
        assertEquals(3, back.size)
        assertEquals(0.7f, back.frames[0].face!!.blendshapes[FaceLm.JAW_OPEN])
        assertNull(back.frames[0].face!!.transform)
        assertNull(back.frames[1].face)
        assertEquals(0.9f, back.frames[2].face!!.score)
        assertTrue(back.frames[2].face!!.transform!!.contentEquals(m))
        // version-1 captures (no face) are still read
        assertNull(Fixtures.capture("warrior.ktcap").frames.first().face)
    }

    @Test fun gapsAreBridgedOrRelaxed() {
        val fps = 30.0
        val frames = (0 until 90).map { f ->
            val seen = f < 20 || f in 25 until 40 || f >= 80        // 5-frame gap (bridged), 40-frame gap (relaxed)
            CaptureFrame(f * 33_333L, null, null, null, if (seen) face(FaceLm.JAW_OPEN to 0.6f) else null)
        }
        val t = FaceReconstruction.build(frames, fps)!!
        assertEquals(0.3f, t.confidence[22]); assertEquals(0.6, t.get(22, FaceLm.JAW_OPEN).toDouble(), 0.05)
        assertEquals(0f, t.confidence[60]); assertEquals(0.0, t.get(60, FaceLm.JAW_OPEN).toDouble(), 0.01)
        assertEquals(1f, t.confidence[10])
        assertNull(FaceReconstruction.build(frames.map { CaptureFrame(it.timestampUs, null, null, null, null) }, fps))
    }

    @Test fun expressionToMmdMorphs() {
        fun st(vararg kv: Pair<Int, Double>) = FaceState.of { c -> kv.firstOrNull { it.first == c }?.second ?: 0.0 }
        val neutral = MmdFaceMapping.morphs(st())
        assertTrue("neutral face: $neutral", neutral.values.all { it < 0.01 })
        val a = MmdFaceMapping.morphs(st(FaceLm.JAW_OPEN to 0.6))
        assertEquals("あ", a.filterKeys { it in "あいうえお" }.maxBy { it.value }.key)
        val u = MmdFaceMapping.morphs(st(FaceLm.MOUTH_PUCKER to 0.8))
        assertEquals("う", u.filterKeys { it in "あいうえお" }.maxBy { it.value }.key)
        val i = MmdFaceMapping.morphs(st(FaceLm.STRETCH_L to 0.7, FaceLm.STRETCH_R to 0.7))
        assertEquals("い", i.filterKeys { it in "あいうえお" }.maxBy { it.value }.key)
        val o = MmdFaceMapping.morphs(st(FaceLm.JAW_OPEN to 0.6, FaceLm.MOUTH_FUNNEL to 0.7))
        assertEquals("お", o.filterKeys { it in "あいうえお" }.maxBy { it.value }.key)
        for (m in listOf(a, u, i, o)) assertTrue(m.filterKeys { it in "あいうえお" }.values.sum() <= 1.0001)
        val blink = MmdFaceMapping.morphs(st(FaceLm.BLINK_L to 1.0, FaceLm.BLINK_R to 1.0))
        assertEquals(1.0, blink.getValue("まばたき"), 1e-9); assertEquals(0.0, blink.getValue("ウィンク"), 1e-9)
        val wink = MmdFaceMapping.morphs(st(FaceLm.BLINK_L to 0.9))
        assertEquals(0.9, wink.getValue("ウィンク"), 1e-9); assertEquals(0.0, wink.getValue("ウィンク右"), 1e-9)
        // gaze: looking to the subject's left (left eye out, right eye in)
        assertTrue(st(FaceLm.LOOK_OUT_L to 1.0, FaceLm.LOOK_IN_R to 1.0).gazeYawDeg > 25)
        assertTrue(st(FaceLm.LOOK_UP_L to 1.0, FaceLm.LOOK_UP_R to 1.0).gazePitchDeg > 20)
    }

    /** Real video (MediaPipe pose + face on the head crop, tools/face/make_face_fixture.py). */
    @Test fun realVideoFaceTrack() {
        val cap: CaptureData = Fixtures.capture("face-demographics-walking-face.ktcap")
        val c = Pose3DReconstructor().reconstruct(cap)
        val fc = assertNotNull(c.face).let { c.face!! }
        val withPose = cap.frames.count { it.pose != null }; val withFace = cap.frames.count { it.face != null }
        println("FACE real video: ${cap.size} frames, body in $withPose, face in $withFace; clip ${c.frameCount} frames, face coverage %.2f".format(fc.coverage()))
        assertTrue(fc.weights.all { it in 0f..1f })
        assertTrue(fc.coverage() > 0.2)
        // expressions actually vary over the clip (not a constant output)
        val jaw = (0 until c.frameCount).filter { fc.confidence[it] >= 0.5f }.map { fc.get(it, FaceLm.JAW_OPEN) }
        val yaw = (0 until c.frameCount).filter { fc.confidence[it] >= 0.5f }.map { FaceState.of(fc, it).gazeYawDeg }
        println("FACE jaw open %.2f-%.2f, gaze yaw %.1f°..%.1f°".format(jaw.min(), jaw.max(), yaw.min(), yaw.max()))
        assertTrue(jaw.max() - jaw.min() > 0.05 && yaw.max() - yaw.min() > 5)
        // survives the clip file, copies and sub-clips
        val back = ClipIO.read(ByteArrayInputStream(ByteArrayOutputStream().also { ClipIO.write(c, it) }.toByteArray()))
        assertTrue(back.face!!.weights.contentEquals(fc.weights))
        assertEquals(10, c.subClip(5, 14).face!!.frameCount)
        // every export still works; the face appears in JSON / CSV / VMD
        for (f in ExportFormat.entries) assertTrue(ByteArrayOutputStream().also { ExportEngine.export(c, f, it) }.size() > 1000)
        val json = ByteArrayOutputStream().also { ExportEngine.export(c, ExportFormat.JSON, it) }.toString("UTF-8")
        assertTrue(json.contains("\"face\":{") && json.contains("eyeBlinkLeft") && json.contains("\"faceConfidence\":"))
        val csv = ByteArrayOutputStream().also { ExportEngine.export(c, ExportFormat.CSV, it) }.toString("UTF-8").lineSequence().first()
        assertTrue(csv.contains("face_jawOpen"))
        val r = VmdExporter.write(c, ByteArrayOutputStream())
        println("FACE VMD: ${r.frames} frames, ${r.boneKeys} bone keys (incl. 両目), ${r.morphKeys} morph keys")
        assertTrue(r.morphKeys >= MmdFaceMapping.MORPHS.size * 2)
        assertEquals(r.frames * (48 + 1 + 4 + 1), r.boneKeys)
    }
}
