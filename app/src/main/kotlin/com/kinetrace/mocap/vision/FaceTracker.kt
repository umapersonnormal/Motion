package com.kinetrace.mocap.vision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.util.Log
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.facelandmarker.FaceLandmarker
import com.kinetrace.core.capture.FaceLm
import com.kinetrace.core.capture.FaceObservation
import com.kinetrace.core.capture.FaceRoi
import com.kinetrace.core.capture.PoseObservation
import java.io.Closeable

/**
 * Facial expression tracking with MediaPipe Face Landmarker: 52 blendshapes (blinks, gaze, jaw, lips, brows)
 * and the head transform. The face is analysed on an up-scaled crop around the head predicted by the body pose
 * ([FaceRoi]), so expressions stay readable in full-body shots.
 */
class FaceTracker(private val context: Context, preferGpu: Boolean) : Closeable {
    private var landmarker: FaceLandmarker
    private val crop = Bitmap.createBitmap(CROP, CROP, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(crop)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val matrix = Matrix()
    var usingGpu: Boolean
        private set

    init {
        var gpu = preferGpu
        landmarker = try { create(gpu) } catch (e: Throwable) {
            Log.w(TAG, "GPU delegate unavailable for the face: ${e.message}"); gpu = false; create(false)
        }
        usingGpu = gpu
    }

    private fun create(gpu: Boolean): FaceLandmarker {
        val base = BaseOptions.builder().setModelAssetPath("models/face_landmarker.task")
            .setDelegate(if (gpu) Delegate.GPU else Delegate.CPU).build()
        val opts = FaceLandmarker.FaceLandmarkerOptions.builder()
            .setBaseOptions(base)
            .setRunningMode(RunningMode.IMAGE)
            .setNumFaces(1)
            .setMinFaceDetectionConfidence(0.4f)
            .setMinFacePresenceConfidence(0.5f)
            .setOutputFaceBlendshapes(true)
            .setOutputFacialTransformationMatrixes(true)
            .build()
        return FaceLandmarker.createFromOptions(context, opts)
    }

    /** Tracks the subject's face in [frame] guided by [pose]; null when no face is found. */
    fun track(frame: Bitmap, pose: PoseObservation): FaceObservation? {
        val roi = FaceRoi.fromPose(pose, frame.width, frame.height) ?: return null
        val s = CROP / roi.size
        matrix.reset()
        matrix.postTranslate((-roi.left).toFloat(), (-roi.top).toFloat())
        matrix.postScale(s.toFloat(), s.toFloat())
        canvas.drawColor(Color.BLACK)
        canvas.drawBitmap(frame, matrix, paint)
        val result = try {
            landmarker.detect(BitmapImageBuilder(crop).build())
        } catch (e: RuntimeException) {
            if (!usingGpu) throw e
            landmarker.close(); landmarker = create(false); usingGpu = false
            landmarker.detect(BitmapImageBuilder(crop).build())
        }
        val shapes = result.faceBlendshapes().orElse(null)?.firstOrNull() ?: return null
        val weights = FloatArray(FaceLm.COUNT)
        var found = 0
        for (c in shapes) {
            val i = FaceLm.indexOf(c.categoryName()) ?: continue
            weights[i] = c.score().coerceIn(0f, 1f); found++
        }
        if (found < FaceLm.COUNT / 2) return null
        val m = result.facialTransformationMatrixes().orElse(null)?.firstOrNull()?.takeIf { it.size == 16 }
        return FaceObservation(1f, weights, m?.copyOf())
    }

    override fun close() { landmarker.close(); crop.recycle() }

    companion object {
        private const val TAG = "FaceTracker"
        const val CROP = 256
    }
}
