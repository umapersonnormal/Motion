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
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.kinetrace.core.capture.HandLm
import com.kinetrace.core.capture.HandObservation
import com.kinetrace.core.capture.HandRoi
import com.kinetrace.core.capture.PoseObservation
import java.io.Closeable
import kotlin.math.hypot

/**
 * Hand tracking with MediaPipe Hand Landmarker (21 landmarks incl. every finger joint, metric 3D).
 * Each hand is analysed on an up-scaled crop centred on the wrist predicted by the body pose
 * ([HandRoi]); this keeps the fingers trackable in full-body shots where a hand covers only a few
 * dozen pixels. The detection closest to the expected wrist is assigned to that side.
 */
class HandTracker(private val context: Context, preferGpu: Boolean) : Closeable {
    private var landmarker: HandLandmarker
    private val crop = Bitmap.createBitmap(CROP, CROP, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(crop)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val matrix = Matrix()
    var usingGpu: Boolean
        private set

    init {
        var gpu = preferGpu
        landmarker = try { create(gpu) } catch (e: Throwable) {
            Log.w(TAG, "GPU delegate unavailable for hands: ${e.message}"); gpu = false; create(false)
        }
        usingGpu = gpu
    }

    private fun create(gpu: Boolean): HandLandmarker {
        val base = BaseOptions.builder().setModelAssetPath("models/hand_landmarker.task")
            .setDelegate(if (gpu) Delegate.GPU else Delegate.CPU).build()
        val opts = HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(base)
            .setRunningMode(RunningMode.IMAGE)
            .setNumHands(2)
            .setMinHandDetectionConfidence(0.4f)
            .setMinHandPresenceConfidence(0.4f)
            .build()
        return HandLandmarker.createFromOptions(context, opts)
    }

    /** Tracks the subject's [left] or right hand in [frame] guided by [pose]. */
    fun track(frame: Bitmap, pose: PoseObservation, left: Boolean): HandObservation? {
        val roi = HandRoi.fromPose(pose, left, frame.width, frame.height) ?: return null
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
        val wristJ = if (left) 15 else 16
        val wx = pose.x(wristJ) * frame.width; val wy = pose.y(wristJ) * frame.height
        var best = -1; var bestD = Double.MAX_VALUE
        for ((k, hl) in result.landmarks().withIndex()) {
            val fx = roi.toFrameX(hl[0].x().toDouble()); val fy = roi.toFrameY(hl[0].y().toDouble())
            val d = hypot(fx - wx, fy - wy)
            if (d < bestD) { bestD = d; best = k }
        }
        if (best < 0 || bestD > 0.35 * roi.size) return null
        val hl = result.landmarks()[best]
        val hw = result.worldLandmarks()[best]
        val score = result.handedness().getOrNull(best)?.firstOrNull()?.score() ?: 0.5f
        val img = FloatArray(HandLm.COUNT * 3)
        val wld = FloatArray(HandLm.COUNT * 3)
        for (i in 0 until HandLm.COUNT) {
            img[i * 3] = (roi.toFrameX(hl[i].x().toDouble()) / frame.width).toFloat()
            img[i * 3 + 1] = (roi.toFrameY(hl[i].y().toDouble()) / frame.height).toFloat()
            img[i * 3 + 2] = hl[i].z()
            wld[i * 3] = hw[i].x(); wld[i * 3 + 1] = hw[i].y(); wld[i * 3 + 2] = hw[i].z()
        }
        return HandObservation(score, img, wld)
    }

    override fun close() { landmarker.close(); crop.recycle() }

    companion object {
        private const val TAG = "HandTracker"
        const val CROP = 256
    }
}
