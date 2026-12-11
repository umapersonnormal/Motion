package com.kinetrace.mocap

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kinetrace.core.capture.PoseLm
import com.kinetrace.mocap.video.VideoDecoder
import com.kinetrace.mocap.vision.HandTracker
import com.kinetrace.mocap.vision.PoseDetector
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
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

    @Test fun modelsArePackaged() {
        val list = TestAssets.target.assets.list("models")!!.toSet()
        assertTrue(list.containsAll(setOf("pose_landmarker_lite.task", "pose_landmarker_full.task", "pose_landmarker_heavy.task", "hand_landmarker.task")))
        assertNotNull(TestAssets.target.assets.open("licenses.txt"))
    }
}
