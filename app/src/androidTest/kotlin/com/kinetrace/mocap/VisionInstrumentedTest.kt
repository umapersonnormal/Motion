package com.kinetrace.mocap

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kinetrace.core.capture.PoseLm
import com.kinetrace.mocap.video.VideoDecoder
import com.kinetrace.core.capture.FaceLm
import com.kinetrace.mocap.vision.FaceTracker
import com.kinetrace.mocap.vision.HandTracker
import com.kinetrace.mocap.vision.PoseDetector
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Runs the bundled MediaPipe models on real video frames on the device (body + both hands). */
@RunWith(AndroidJUnit4::class)
class VisionInstrumentedTest {
    @Test fun detectsBodyAndBothHands() = runBlocking {
        val uri = TestAssets.video("warrior.mp4")
        val dec = VideoDecoder(TestAssets.target, uri, 0, 1_000_000, 3.0, 640, 0)
        var poses = 0; var hands = 0; var frames = 0
        PoseDetector(TestAssets.target, "pose_landmarker_lite.task", preferGpu = true).use { pose ->
            HandTracker(TestAssets.target, preferGpu = true).use { ht ->
                dec.decode { bmp, pts, _ ->
                    frames++
                    val p = pose.detect(bmp, pts / 1000)
                    if (p != null) {
                        poses++
                        // world landmarks are metric: shoulder width between 0.2 and 0.6 m
                        val dx = p.world[PoseLm.LEFT_SHOULDER * 3] - p.world[PoseLm.RIGHT_SHOULDER * 3]
                        val dy = p.world[PoseLm.LEFT_SHOULDER * 3 + 1] - p.world[PoseLm.RIGHT_SHOULDER * 3 + 1]
                        val dz = p.world[PoseLm.LEFT_SHOULDER * 3 + 2] - p.world[PoseLm.RIGHT_SHOULDER * 3 + 2]
                        val sw = kotlin.math.sqrt(dx * dx + dy * dy + dz * dz)
                        assertTrue("shoulder width $sw", sw in 0.2f..0.6f)
                        if (ht.track(bmp, p, true) != null) hands++
                        if (ht.track(bmp, p, false) != null) hands++
                    }
                }
                Log.i("KTTest", "frames=$frames poses=$poses hands=$hands poseGpu=${pose.usingGpu} handGpu=${ht.usingGpu}")
            }
        }
        assertTrue(frames >= 3)
        assertTrue("body detected in every frame", poses == frames)
        assertTrue("hands detected: $hands of ${2 * frames}", hands >= frames)
    }

    /** Face blendshapes on a real video (local-only asset: a 2 s cut of a person walking towards the camera). */
    @Test fun tracksTheFace() = runBlocking {
        assumeTrue("local face video not provided", TestAssets.has("local/face.mp4"))
        val dec = VideoDecoder(TestAssets.target, TestAssets.video("local/face.mp4"), 0, 2_000_000, 2.0, 768, 0)
        var frames = 0; var faces = 0; var gpu = false
        PoseDetector(TestAssets.target, "pose_landmarker_lite.task", preferGpu = true).use { pose ->
            FaceTracker(TestAssets.target, preferGpu = true).use { ft ->
                dec.decode { bmp, pts, _ ->
                    frames++
                    val p = pose.detect(bmp, pts / 1000) ?: return@decode
                    val f = ft.track(bmp, p) ?: return@decode
                    faces++
                    assertTrue(f.blendshapes.size == FaceLm.COUNT && f.blendshapes.all { it in 0f..1f })
                    // eyes open (looking slightly down while walking reads ~0.4-0.6, a closed eye ~0.9+)
                    assertTrue("eyes open while walking", f.blendshapes[FaceLm.BLINK_L] < 0.8f && f.blendshapes[FaceLm.BLINK_R] < 0.8f)
                    Log.i("KTTest", "face t=${pts / 1000}: jaw=%.2f blink=%.2f/%.2f smile=%.2f matrix=%s".format(f.blendshapes[FaceLm.JAW_OPEN],
                        f.blendshapes[FaceLm.BLINK_L], f.blendshapes[FaceLm.BLINK_R], f.blendshapes[FaceLm.SMILE_L], f.transform != null))
                }
                gpu = ft.usingGpu
            }
        }
        Log.i("KTTest", "face frames=$frames faces=$faces gpu=$gpu")
        assertTrue("face found in $faces of $frames frames", frames >= 3 && faces >= frames - 1)
    }

    @Test fun modelsArePackaged() {
        val list = TestAssets.target.assets.list("models")!!.toSet()
        assertTrue(list.containsAll(setOf("pose_landmarker_lite.task", "pose_landmarker_full.task", "pose_landmarker_heavy.task", "hand_landmarker.task", "face_landmarker.task")))
        assertNotNull(TestAssets.target.assets.open("licenses.txt"))
    }
}
