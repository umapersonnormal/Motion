package com.kinetrace.core.video

/**
 * YUV 4:2:0 (any plane layout: I420, NV12, NV21, P010) to ARGB_8888 conversion with simultaneous
 * crop, nearest-neighbour down-scaling and rotation, so a decoded video frame becomes an upright
 * analysis bitmap in a single pass without intermediate full-resolution buffers.
 */
object YuvConverter {

    class Plane(val data: ByteArray, val rowStride: Int, val pixelStride: Int)

    /** Output size for a crop of [w]x[h] rotated by [rotation] and scaled so the longer side is <= [maxSide]. */
    fun outputSize(w: Int, h: Int, rotation: Int, maxSide: Int): Pair<Int, Int> {
        val (rw, rh) = if (rotation % 180 != 0) h to w else w to h
        val s = minOf(1.0, maxSide.toDouble() / maxOf(rw, rh))
        return maxOf(2, (rw * s).toInt() and 1.inv()) to maxOf(2, (rh * s).toInt() and 1.inv())
    }

    /**
     * @param bytesPerSample 1 for 8-bit, 2 for 16-bit little-endian (P010: the high byte is used)
     * @param bt709 use BT.709 coefficients (HD video) instead of BT.601
     */
    fun convert(
        y: Plane, u: Plane, v: Plane,
        cropLeft: Int, cropTop: Int, cropW: Int, cropH: Int,
        rotation: Int, outW: Int, outH: Int, out: IntArray,
        bytesPerSample: Int = 1, bt709: Boolean = true
    ) {
        require(out.size >= outW * outH)
        val rot = ((rotation % 360) + 360) % 360
        val srcW = if (rot % 180 != 0) cropH else cropW // size of the rotated source along output x
        val srcH = if (rot % 180 != 0) cropW else cropH
        val sx = srcW.toDouble() / outW
        val sy = srcH.toDouble() / outH
        val hi = bytesPerSample - 1
        // fixed-point coefficients (x1024)
        val cy = 1192
        val crv: Int; val cgu: Int; val cgv: Int; val cbu: Int
        if (bt709) { crv = 1836; cgu = 218; cgv = 546; cbu = 2163 } else { crv = 1634; cgu = 401; cgv = 832; cbu = 2066 }
        for (oy in 0 until outH) {
            val ry = ((oy + 0.5) * sy).toInt().coerceIn(0, srcH - 1)
            for (ox in 0 until outW) {
                val rx = ((ox + 0.5) * sx).toInt().coerceIn(0, srcW - 1)
                // (rx, ry) in rotated space -> (px, py) in the unrotated crop
                val px: Int; val py: Int
                when (rot) {
                    90 -> { px = ry; py = cropH - 1 - rx }
                    180 -> { px = cropW - 1 - rx; py = cropH - 1 - ry }
                    270 -> { px = cropW - 1 - ry; py = rx }
                    else -> { px = rx; py = ry }
                }
                val ix = px + cropLeft; val iy = py + cropTop
                val yv = (y.data[iy * y.rowStride + ix * y.pixelStride + hi].toInt() and 0xFF) - 16
                val cx = ix shr 1; val cyy = iy shr 1
                val uv = (u.data[cyy * u.rowStride + cx * u.pixelStride + hi].toInt() and 0xFF) - 128
                val vv = (v.data[cyy * v.rowStride + cx * v.pixelStride + hi].toInt() and 0xFF) - 128
                val c = cy * yv
                val r = ((c + crv * vv) shr 10).coerceIn(0, 255)
                val g = ((c - cgu * uv - cgv * vv) shr 10).coerceIn(0, 255)
                val b = ((c + cbu * uv) shr 10).coerceIn(0, 255)
                out[oy * outW + ox] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
    }
}

/**
 * Chooses which decoded frames to analyse so the analysis runs at [targetFps] within [startUs, endUs]
 * regardless of the source frame rate (variable frame rate included).
 */
class FrameSampler(private val targetFps: Double, private val startUs: Long, private val endUs: Long) {
    private var nextUs = startUs.toDouble()
    private val stepUs = 1e6 / targetFps
    private var lastAccepted = Long.MIN_VALUE

    /** True if the frame with presentation time [ptsUs] should be analysed. */
    fun accept(ptsUs: Long, sourceFrameDurationUs: Long = 0): Boolean {
        if (ptsUs < startUs || ptsUs > endUs) return false
        if (ptsUs <= lastAccepted) return false
        if (ptsUs + sourceFrameDurationUs / 2 < nextUs) return false
        lastAccepted = ptsUs
        // advance to the next slot after this frame (skip slots if the source fps is lower than target)
        while (nextUs <= ptsUs + sourceFrameDurationUs / 2) nextUs += stepUs
        return true
    }

    fun finished(ptsUs: Long) = ptsUs > endUs
}
