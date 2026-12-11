package com.kinetrace.core

import com.kinetrace.core.video.FrameSampler
import com.kinetrace.core.video.YuvConverter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoHelpersTest {
    /** Builds an I420 frame whose luma encodes position so rotation can be verified. */
    private fun frame(w: Int, h: Int, lumaOf: (Int, Int) -> Int, u: Int = 128, v: Int = 128): Triple<YuvConverter.Plane, YuvConverter.Plane, YuvConverter.Plane> {
        val y = ByteArray(w * h) { lumaOf(it % w, it / w).toByte() }
        val uu = ByteArray((w / 2) * (h / 2)) { u.toByte() }
        val vv = ByteArray((w / 2) * (h / 2)) { v.toByte() }
        return Triple(YuvConverter.Plane(y, w, 1), YuvConverter.Plane(uu, w / 2, 1), YuvConverter.Plane(vv, w / 2, 1))
    }

    private fun gray(argb: Int) = (argb shr 8) and 0xFF

    @Test fun grayLevelsAndPrimaryColours() {
        val (y, u, v) = frame(4, 4, { _, _ -> 235 })
        val out = IntArray(16)
        YuvConverter.convert(y, u, v, 0, 0, 4, 4, 0, 4, 4, out)
        assertEquals(0xFFFFFFFF.toInt(), out[0] or 0x030303) // white (allow rounding)
        // pure red in BT.709: Y=63, U=102, V=240
        val (y2, u2, v2) = frame(4, 4, { _, _ -> 63 }, 102, 240)
        YuvConverter.convert(y2, u2, v2, 0, 0, 4, 4, 0, 4, 4, out)
        val r = (out[0] shr 16) and 0xFF; val g = (out[0] shr 8) and 0xFF; val b = out[0] and 0xFF
        assertTrue("r=$r g=$g b=$b", r > 230 && g < 25 && b < 25)
    }

    @Test fun rotationMapsCornersCorrectly() {
        // bright top-left corner in the source
        val w = 8; val h = 4
        val (y, u, v) = frame(w, h, { x, yy -> if (x < 2 && yy < 2) 235 else 16 })
        for ((rot, expectCorner) in listOf(0 to "TL", 90 to "TR", 180 to "BR", 270 to "BL")) {
            val (ow, oh) = YuvConverter.outputSize(w, h, rot, 100)
            val out = IntArray(ow * oh)
            YuvConverter.convert(y, u, v, 0, 0, w, h, rot, ow, oh, out)
            val tl = gray(out[0]); val tr = gray(out[ow - 1]); val bl = gray(out[(oh - 1) * ow]); val br = gray(out[oh * ow - 1])
            val bright = mapOf("TL" to tl, "TR" to tr, "BL" to bl, "BR" to br).maxBy { it.value }.key
            assertEquals("rotation $rot", expectCorner, bright)
            if (rot % 180 != 0) assertEquals(h to w, ow to oh)
        }
    }

    @Test fun nv12AndP010Layouts() {
        val w = 4; val h = 4
        // NV12: interleaved UV with pixelStride 2
        val yb = ByteArray(w * h) { 126.toByte() }
        val uv = ByteArray(w * h / 2) { if (it % 2 == 0) 128.toByte() else 128.toByte() }
        val out = IntArray(16)
        YuvConverter.convert(YuvConverter.Plane(yb, w, 1), YuvConverter.Plane(uv, w, 2), YuvConverter.Plane(uv.copyOfRange(1, uv.size) + byteArrayOf(0), w, 2), 0, 0, w, h, 0, w, h, out)
        assertEquals(128.0, gray(out[5]).toDouble(), 3.0)
        // P010 (16-bit little endian, value in the high byte)
        val y16 = ByteArray(w * h * 2) { if (it % 2 == 1) 126.toByte() else 0 }
        val uv16 = ByteArray(w * h) { if (it % 2 == 1) 128.toByte() else 0 }
        YuvConverter.convert(YuvConverter.Plane(y16, w * 2, 2), YuvConverter.Plane(uv16, w * 2, 4), YuvConverter.Plane(uv16, w * 2, 4), 0, 0, w, h, 0, w, h, out, bytesPerSample = 2)
        assertEquals(128.0, gray(out[5]).toDouble(), 3.0)
    }

    @Test fun outputSizeRespectsMaxSideAndEvenDims() {
        assertEquals(960 to 540, YuvConverter.outputSize(1920, 1080, 0, 960))
        assertEquals(540 to 960, YuvConverter.outputSize(1920, 1080, 90, 960))
        assertEquals(640 to 480, YuvConverter.outputSize(640, 480, 0, 960))
    }

    @Test fun samplerDecimatesTo30FromVariousSources() {
        for (srcFps in listOf(60.0, 59.94, 30.0, 24.0, 120.0)) {
            val s = FrameSampler(30.0, 0, 10_000_000)
            val dur = (1e6 / srcFps).toLong()
            var n = 0; var t = 0.0
            while (t <= 10_000_000) { if (s.accept(t.toLong(), dur)) n++; t += 1e6 / srcFps }
            val expected = minOf(30.0, srcFps) * 10
            assertTrue("src=$srcFps accepted=$n expected≈$expected", kotlin.math.abs(n - expected) <= 2)
        }
    }

    @Test fun samplerRespectsTrimRange() {
        val s = FrameSampler(10.0, 2_000_000, 3_000_000)
        val acc = (0 until 300).map { it * 20_000L }.filter { s.accept(it, 20_000) }
        assertTrue(acc.first() >= 2_000_000 && acc.last() <= 3_000_000)
        assertEquals(11, acc.size)
    }
}
