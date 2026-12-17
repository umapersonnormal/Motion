package com.kinetrace.mocap

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kinetrace.core.export.ExportEngine
import com.kinetrace.core.export.ExportFormat
import com.kinetrace.core.skeleton.HumanSkeleton
import com.kinetrace.mocap.data.AnalysisConfig
import com.kinetrace.mocap.data.ProjectRepository
import com.kinetrace.mocap.data.ProjectStatus
import com.kinetrace.mocap.processing.MocapPipeline
import com.kinetrace.mocap.processing.ProcessingState
import com.kinetrace.mocap.processing.Stage
import com.kinetrace.mocap.video.VideoImporter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream

/**
 * Full functional flow on Android: import video -> decode -> MediaPipe pose + hands -> capture file ->
 * 3D reconstruction -> project saved -> every export format written.
 */
@RunWith(AndroidJUnit4::class)
class EndToEndInstrumentedTest {
    @Test fun videoToAnimationToExports() = runBlocking {
        val ctx = TestAssets.target
        val repo = ProjectRepository(ctx)
        val uri = TestAssets.video("warrior.mp4")
        val info = VideoImporter.import(ctx, uri)
        val project = repo.create("e2e", info, AnalysisConfig(trimStartMs = 0, trimEndMs = info.durationMs, fps = 6.0,
            poseModel = "pose_landmarker_lite.task", trackHands = true, maxSide = 640, useGpu = true))
        val t0 = System.currentTimeMillis()
        MocapPipeline(ctx, repo).run(project)
        val status = ProcessingState.flow.value
        Log.i("KTTest", "pipeline ${System.currentTimeMillis() - t0} ms status=$status")
        assertEquals(Stage.DONE, status.stage)
        assertTrue(status.posesDetected == status.framesAnalyzed)
        val saved = repo.get(project.id)!!
        assertEquals(ProjectStatus.READY, saved.status)
        val clip = repo.loadClip(project.id)!!
        assertTrue(clip.frameCount >= 5)
        assertEquals(HumanSkeleton.count, clip.jointCount)
        // the warrior pose: arms horizontal (elbows far from the hips laterally)
        val (p, _) = clip.pose(clip.frameCount / 2)
        val armSpan = p[HumanSkeleton.L_HAND].distanceTo(p[HumanSkeleton.R_HAND])
        Log.i("KTTest", "arm span ${armSpan} m, height ${clip.skeleton.restHeight()} m")
        assertTrue("arm span $armSpan", armSpan > 1.2)
        for (f in ExportFormat.entries) {
            val out = ByteArrayOutputStream()
            ExportEngine.export(clip, f, out)
            Log.i("KTTest", "export ${f.name}: ${out.size()} bytes")
            assertTrue(out.size() > 1000)
            if (f == ExportFormat.VMD) {
                // Japanese bone names must be written in Shift-JIS by Android's charset as well
                val b = out.toByteArray()
                assertEquals("Vocaloid Motion Data 0002", String(b, 0, 25, Charsets.US_ASCII))
                val centre = "センター".toByteArray(java.nio.charset.Charset.forName("Shift_JIS"))
                val found = (0..b.size - centre.size).any { i -> centre.indices.all { b[i + it] == centre[it] } }
                Log.i("KTTest", "VMD names in Shift-JIS: $found")
                assertTrue(found)
            }
        }
        repo.delete(project.id)
    }

    /** Face tracking through the whole app pipeline (local-only asset, see VisionInstrumentedTest). */
    @Test fun faceVideoToVmdMorphs() = runBlocking {
        org.junit.Assume.assumeTrue("local face video not provided", TestAssets.has("local/face.mp4"))
        val ctx = TestAssets.target
        val repo = ProjectRepository(ctx)
        val info = VideoImporter.import(ctx, TestAssets.video("local/face.mp4"))
        val project = repo.create("e2e-face", info, AnalysisConfig(trimStartMs = 0, trimEndMs = info.durationMs, fps = 3.0,
            poseModel = "pose_landmarker_lite.task", trackHands = false, trackFace = true, maxSide = 768, useGpu = true))
        MocapPipeline(ctx, repo).run(project)
        val status = ProcessingState.flow.value
        Log.i("KTTest", "face pipeline status=$status")
        assertEquals(Stage.DONE, status.stage)
        assertTrue("faces ${status.facesDetected} of ${status.framesAnalyzed}", status.facesDetected >= status.framesAnalyzed - 1)
        val clip = repo.loadClip(project.id)!!
        val face = clip.face
        org.junit.Assert.assertNotNull("face track saved with the clip", face)
        Log.i("KTTest", "face coverage ${face!!.coverage()}")
        assertTrue(face.coverage() > 0.8)
        val out = ByteArrayOutputStream()
        ExportEngine.export(clip, ExportFormat.VMD, out)
        val b = out.toByteArray()
        for (name in listOf("まばたき", "あ", "両目")) {
            val enc = name.toByteArray(java.nio.charset.Charset.forName("Shift_JIS"))
            assertTrue("VMD has $name", (0..b.size - enc.size).any { i -> enc.indices.all { b[i + it] == enc[it] } })
        }
        repo.delete(project.id)
    }
}
