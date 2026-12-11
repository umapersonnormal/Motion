package com.kinetrace.mocap.vision

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import com.kinetrace.core.capture.PoseLm
import com.kinetrace.core.capture.PoseObservation
import java.io.Closeable

/**
 * MediaPipe Pose Landmarker (BlazePose GHUM 3D) in VIDEO mode: temporal tracking between frames,
 * 33 image landmarks + 33 metric 3D "world" landmarks per frame. Runs fully on-device; tries the GPU
 * delegate first and falls back to CPU (XNNPACK) when the GPU path is unavailable on the chip.
 */
class PoseDetector(private val context: Context, private val modelAsset: String, preferGpu: Boolean) : Closeable {
    private var landmarker: PoseLandmarker
    var usingGpu: Boolean
        private set

    init {
        var gpu = preferGpu
        landmarker = try {
            create(gpu)
        } catch (e: Throwable) {
            Log.w(TAG, "GPU delegate unavailable, using CPU: ${e.message}")
            gpu = false
            create(false)
        }
        usingGpu = gpu
    }

    private fun create(gpu: Boolean): PoseLandmarker {
        val base = BaseOptions.builder()
            .setModelAssetPath("models/$modelAsset")
            .setDelegate(if (gpu) Delegate.GPU else Delegate.CPU)
            .build()
        val opts = PoseLandmarker.PoseLandmarkerOptions.builder()
            .setBaseOptions(base)
            .setRunningMode(RunningMode.VIDEO)
            .setNumPoses(1)
            .setMinPoseDetectionConfidence(0.5f)
            .setMinPosePresenceConfidence(0.5f)
            .setMinTrackingConfidence(0.5f)
            .setOutputSegmentationMasks(false)
            .build()
        return PoseLandmarker.createFromOptions(context, opts)
    }

    /** Detects the pose in [bitmap] (ARGB_8888) at video time [timestampMs] (must increase). */
    fun detect(bitmap: Bitmap, timestampMs: Long): PoseObservation? {
        val image = BitmapImageBuilder(bitmap).build()
        val result = try {
            landmarker.detectForVideo(image, timestampMs)
        } catch (e: RuntimeException) {
            if (!usingGpu) throw e
            // Some GPUs fail only on first inference: rebuild on CPU and retry once.
            Log.w(TAG, "GPU inference failed, switching to CPU: ${e.message}")
            landmarker.close()
            landmarker = create(false)
            usingGpu = false
            landmarker.detectForVideo(image, timestampMs)
        }
        val lms = result.landmarks()
        val world = result.worldLandmarks()
        if (lms.isEmpty() || world.isEmpty()) return null
        val l = lms[0]; val w = world[0]
        val img = FloatArray(PoseLm.COUNT * 5)
        val wld = FloatArray(PoseLm.COUNT * 3)
        for (i in 0 until PoseLm.COUNT) {
            val p = l[i]
            img[i * 5] = p.x(); img[i * 5 + 1] = p.y(); img[i * 5 + 2] = p.z()
            img[i * 5 + 3] = p.visibility().orElse(0f); img[i * 5 + 4] = p.presence().orElse(0f)
            val q = w[i]
            wld[i * 3] = q.x(); wld[i * 3 + 1] = q.y(); wld[i * 3 + 2] = q.z()
        }
        return PoseObservation(img, wld)
    }

    override fun close() = landmarker.close()

    companion object { private const val TAG = "PoseDetector" }
}
