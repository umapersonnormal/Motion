package com.kinetrace.mocap.video

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Log
import com.kinetrace.core.video.FrameSampler
import com.kinetrace.core.video.YuvConverter
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext

/**
 * Hardware video decoding (MediaCodec, YUV 4:2:0 flexible output) of the selected time range, with
 * frame-rate decimation and conversion into an upright, down-scaled ARGB bitmap per analysed frame.
 * Only one decoded frame is held in memory at a time, so video length is limited only by storage.
 * If the codec path fails on a device, a slower MediaMetadataRetriever path is used.
 */
class VideoDecoder(
    private val context: Context,
    private val uri: Uri,
    private val startUs: Long,
    private val endUs: Long,
    private val targetFps: Double,
    private val maxSide: Int,
    private val rotation: Int
) {
    fun interface FrameConsumer { suspend fun onFrame(bitmap: Bitmap, ptsUs: Long, index: Int) }

    var usedFallback = false
        private set

    /** Estimated number of frames that will be analysed. */
    fun estimatedFrames(durationUs: Long): Int {
        val end = minOf(endUs, durationUs)
        return maxOf(1, ((end - startUs) / 1e6 * targetFps).toInt() + 1)
    }

    suspend fun decode(consumer: FrameConsumer): Int = try {
        decodeWithCodec(consumer)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "MediaCodec path failed (${e.message}); using MediaMetadataRetriever fallback")
        usedFallback = true
        decodeWithRetriever(consumer)
    }

    private suspend fun decodeWithCodec(consumer: FrameConsumer): Int {
        val ex = MediaExtractor()
        ex.setDataSource(context, uri, null)
        var track = -1
        for (i in 0 until ex.trackCount) if (ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true) { track = i; break }
        require(track >= 0) { "no video track" }
        ex.selectTrack(track)
        val format = ex.getTrackFormat(track)
        val mime = format.getString(MediaFormat.KEY_MIME)!!
        val srcFps = if (format.containsKey(MediaFormat.KEY_FRAME_RATE)) runCatching { format.getInteger(MediaFormat.KEY_FRAME_RATE).toDouble() }.getOrDefault(30.0) else 30.0
        val frameDurUs = (1e6 / srcFps).toLong()
        format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
        val codec = MediaCodec.createDecoderByType(mime)
        codec.configure(format, null, null, 0)
        codec.start()
        if (startUs > 0) ex.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

        val sampler = FrameSampler(targetFps, startUs, endUs)
        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        var count = 0
        var bitmap: Bitmap? = null
        var pixels = IntArray(0)
        var yBuf = ByteArray(0); var uBuf = ByteArray(0); var vBuf = ByteArray(0)
        try {
            while (!outputDone) {
                coroutineContext.ensureActive()
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx)!!
                        val size = ex.readSampleData(buf, 0)
                        if (size < 0 || ex.sampleTime > endUs + 500_000) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, size, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                if (outIdx >= 0) {
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    val pts = info.presentationTimeUs
                    if (info.size > 0 && sampler.accept(pts, frameDurUs)) {
                        val image = codec.getOutputImage(outIdx) ?: throw IllegalStateException("decoder gives no Image")
                        val crop = image.cropRect
                        val (ow, oh) = YuvConverter.outputSize(crop.width(), crop.height(), rotation, maxSide)
                        if (bitmap == null || bitmap.width != ow || bitmap.height != oh) {
                            bitmap?.recycle()
                            bitmap = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888)
                            pixels = IntArray(ow * oh)
                        }
                        val planes = image.planes
                        yBuf = copyPlane(planes[0].buffer, yBuf); uBuf = copyPlane(planes[1].buffer, uBuf); vBuf = copyPlane(planes[2].buffer, vBuf)
                        val bytesPerSample = if (isHighBitDepth(image)) 2 else 1
                        YuvConverter.convert(
                            YuvConverter.Plane(yBuf, planes[0].rowStride, planes[0].pixelStride),
                            YuvConverter.Plane(uBuf, planes[1].rowStride, planes[1].pixelStride),
                            YuvConverter.Plane(vBuf, planes[2].rowStride, planes[2].pixelStride),
                            crop.left, crop.top, crop.width(), crop.height(), rotation, ow, oh, pixels,
                            bytesPerSample, bt709 = crop.height() >= 720
                        )
                        image.close()
                        codec.releaseOutputBuffer(outIdx, false)
                        bitmap!!.setPixels(pixels, 0, ow, 0, 0, ow, oh)
                        consumer.onFrame(bitmap, pts, count++)
                    } else {
                        codec.releaseOutputBuffer(outIdx, false)
                    }
                    if (sampler.finished(pts)) outputDone = true
                }
            }
        } finally {
            runCatching { codec.stop() }; codec.release(); ex.release()
            bitmap?.recycle()
        }
        if (count == 0) throw IllegalStateException("no frames decoded")
        return count
    }

    private fun isHighBitDepth(image: Image): Boolean =
        (android.os.Build.VERSION.SDK_INT >= 33 && image.format == ImageFormat.YCBCR_P010) || image.planes[0].pixelStride == 2

    private fun copyPlane(b: java.nio.ByteBuffer, reuse: ByteArray): ByteArray {
        val n = b.remaining()
        val out = if (reuse.size >= n) reuse else ByteArray(n)
        b.get(out, 0, n)
        return out
    }

    /** Slow but universally supported: seek-and-decode each sampled timestamp. */
    private suspend fun decodeWithRetriever(consumer: FrameConsumer): Int {
        val mmr = MediaMetadataRetriever()
        mmr.setDataSource(context, uri)
        val durUs = (mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) * 1000
        val end = minOf(endUs, durUs)
        var t = startUs.toDouble()
        var count = 0
        try {
            while (t <= end) {
                coroutineContext.ensureActive()
                val frame = mmr.getFrameAtTime(t.toLong(), MediaMetadataRetriever.OPTION_CLOSEST)
                if (frame != null) {
                    val s = minOf(1f, maxSide.toFloat() / maxOf(frame.width, frame.height))
                    val scaled = if (s < 1f) Bitmap.createScaledBitmap(frame, (frame.width * s).toInt() and 1.inv(), (frame.height * s).toInt() and 1.inv(), true) else frame
                    val argb = if (scaled.config != Bitmap.Config.ARGB_8888) scaled.copy(Bitmap.Config.ARGB_8888, false) else scaled
                    consumer.onFrame(argb, t.toLong(), count++)
                    if (argb !== frame) argb.recycle()
                    if (scaled !== frame && scaled !== argb) scaled.recycle()
                    frame.recycle()
                }
                t += 1e6 / targetFps
            }
        } finally { mmr.release() }
        return count
    }

    companion object { private const val TAG = "VideoDecoder" }
}
