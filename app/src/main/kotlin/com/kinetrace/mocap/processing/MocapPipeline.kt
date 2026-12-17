package com.kinetrace.mocap.processing

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import com.kinetrace.core.capture.CaptureFrame
import com.kinetrace.core.capture.CaptureHeader
import com.kinetrace.core.capture.CaptureIO
import com.kinetrace.core.reconstruction.Pose3DReconstructor
import com.kinetrace.core.reconstruction.ReconstructionParams
import com.kinetrace.mocap.data.Project
import com.kinetrace.mocap.data.ProjectRepository
import com.kinetrace.mocap.data.ProjectStatus
import com.kinetrace.mocap.video.VideoDecoder
import com.kinetrace.mocap.video.VideoImporter
import com.kinetrace.mocap.vision.FaceTracker
import com.kinetrace.mocap.vision.HandTracker
import com.kinetrace.mocap.vision.PoseDetector
import java.io.FileOutputStream

/**
 * VideoDecoder -> PoseDetection -> Hand/FaceTracking -> capture file (streamed) -> Pose3DReconstruction ->
 * saved clip. Reports progress through [ProcessingState].
 */
class MocapPipeline(private val context: Context, private val repo: ProjectRepository) {

    private fun publish(transform: (ProcessingStatus) -> ProcessingStatus) {
        ProcessingState.status.value = transform(ProcessingState.status.value)
    }

    suspend fun run(project: Project, analyzeVideo: Boolean = true) {
        val cfg = project.config
        val v = project.video
        repo.save(project.copy(status = ProjectStatus.ANALYZING, error = null))
        publish { ProcessingStatus(projectId = project.id, stage = Stage.LOADING_MODELS, model = cfg.poseModel) }

        if (analyzeVideo || !repo.captureFile(project.id).exists()) {
            val endMs = minOf(cfg.trimEndMs, v.durationMs)
            val decoder = VideoDecoder(context, Uri.parse(v.uri), cfg.trimStartMs * 1000, endMs * 1000, cfg.fps, cfg.maxSide, v.rotation)
            val total = decoder.estimatedFrames(v.durationMs * 1000)
            PoseDetector(context, cfg.poseModel, cfg.useGpu).use { pose ->
                val hands = if (cfg.trackHands) HandTracker(context, cfg.useGpu) else null
                val faceTracker = if (cfg.trackFace) runCatching { FaceTracker(context, cfg.useGpu) }.getOrNull() else null
                try {
                    publish { it.copy(stage = Stage.DETECTING, framesTotal = total, accelerator = if (pose.usingGpu) "GPU" else "CPU") }
                    val tmp = repo.captureFile(project.id).let { java.io.File(it.parentFile, it.name + ".tmp") }
                    var writer: CaptureIO.Writer? = null
                    var poses = 0; var handCount = 0; var faceCount = 0
                    val t0 = SystemClock.elapsedRealtime()
                    var lastPublish = 0L
                    var thumbSaved = false
                    val count = decoder.decode { bmp, ptsUs, index ->
                        if (writer == null) {
                            writer = CaptureIO.Writer(FileOutputStream(tmp), CaptureHeader(bmp.width, bmp.height, v.frameRate, cfg.fps,
                                cfg.poseModel.removeSuffix(".task"), if (hands != null) "hand_landmarker" else "none", v.displayName))
                        }
                        val p = pose.detect(bmp, ptsUs / 1000)
                        var lh: com.kinetrace.core.capture.HandObservation? = null
                        var rh: com.kinetrace.core.capture.HandObservation? = null
                        var face: com.kinetrace.core.capture.FaceObservation? = null
                        if (p != null) {
                            poses++
                            if (hands != null) {
                                lh = hands.track(bmp, p, true)
                                rh = hands.track(bmp, p, false)
                                handCount += (if (lh != null) 1 else 0) + (if (rh != null) 1 else 0)
                            }
                            if (faceTracker != null) {
                                face = faceTracker.track(bmp, p)
                                if (face != null) faceCount++
                            }
                            if (!thumbSaved) { saveThumb(project.id, bmp); thumbSaved = true }
                        }
                        val frame = CaptureFrame(ptsUs, p, lh, rh, face)
                        writer!!.write(frame)
                        val now = SystemClock.elapsedRealtime()
                        if (now - lastPublish > 250) {
                            lastPublish = now
                            val preview = Bitmap.createScaledBitmap(bmp, (bmp.width * 360 / maxOf(bmp.width, bmp.height)).coerceAtLeast(2),
                                (bmp.height * 360 / maxOf(bmp.width, bmp.height)).coerceAtLeast(2), true)
                            val fps = (index + 1) * 1000f / (now - t0).coerceAtLeast(1)
                            publish {
                                it.copy(framesAnalyzed = index + 1, framesTotal = maxOf(total, index + 1), posesDetected = poses, handsDetected = handCount, facesDetected = faceCount,
                                    progress = 0.85f * (index + 1) / maxOf(total, index + 1), fpsProcessing = fps, previewFrame = preview, previewCapture = frame,
                                    accelerator = if (pose.usingGpu) "GPU" else "CPU")
                            }
                        }
                    }
                    writer?.close()
                    if (count == 0 || writer == null) throw IllegalStateException("Nenhum quadro pôde ser decodificado.")
                    tmp.renameTo(repo.captureFile(project.id))
                    publish { it.copy(framesAnalyzed = count, framesTotal = count, posesDetected = poses, handsDetected = handCount, facesDetected = faceCount, decoderFallback = decoder.usedFallback) }
                } finally {
                    hands?.close()
                    faceTracker?.close()
                }
            }
        }

        publish { it.copy(stage = Stage.RECONSTRUCTING, progress = 0.86f) }
        val capture = repo.loadCapture(project.id) ?: throw IllegalStateException("Captura não encontrada.")
        val params = ReconstructionParams(
            horizontalFovDeg = cfg.fovDeg, smoothing = cfg.smoothing, footLocking = cfg.footLocking, rootMotion = cfg.rootMotion
        )
        val clip = Pose3DReconstructor(params).reconstruct(capture) { step, f ->
            publish { it.copy(reconstructionStep = step, progress = 0.86f + 0.12f * f.toFloat()) }
        }
        publish { it.copy(stage = Stage.SAVING, progress = 0.99f) }
        repo.saveClip(project.id, clip)
        repo.save(project.copy(status = ProjectStatus.READY, frameCount = clip.frameCount, durationSec = clip.durationSeconds, error = null))
        publish { it.copy(stage = Stage.DONE, progress = 1f) }
    }

    private fun saveThumb(id: String, bmp: Bitmap) = runCatching {
        val s = 320f / maxOf(bmp.width, bmp.height)
        val t = Bitmap.createScaledBitmap(bmp, (bmp.width * s).toInt().coerceAtLeast(1), (bmp.height * s).toInt().coerceAtLeast(1), true)
        repo.thumbFile(id).outputStream().use { t.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        t.recycle()
    }

    companion object {
        fun fallbackThumb(context: Context, project: Project) = VideoImporter.thumbnail(context, project.video, project.config.trimStartMs)
    }
}
