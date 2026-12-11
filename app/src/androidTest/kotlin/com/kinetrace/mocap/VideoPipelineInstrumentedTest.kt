package com.kinetrace.mocap

import android.graphics.Bitmap
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kinetrace.mocap.video.VideoDecoder
import com.kinetrace.mocap.video.VideoImporter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Video import + hardware/software decoding of every supported container on a real Android runtime. */
@RunWith(AndroidJUnit4::class)
class VideoPipelineInstrumentedTest {

    private fun meanLuma(b: Bitmap): Double {
        var s = 0.0; var n = 0
        for (y in 0 until b.height step 8) for (x in 0 until b.width step 8) {
            val c = b.getPixel(x, y); s += ((c shr 16 and 0xFF) + (c shr 8 and 0xFF) + (c and 0xFF)) / 3.0; n++
        }
        return s / n
    }

    @Test fun importsAndDecodesAllContainers() = runBlocking {
        for (name in listOf("warrior.mp4", "warrior.mov", "warrior.mkv", "warrior.webm")) {
            val uri = TestAssets.video(name)
            val info = VideoImporter.import(TestAssets.target, uri)
            Log.i("KTTest", "$name -> $info")
            assertEquals(640, info.width)
            assertTrue(info.durationMs in 900..1100)
            assertTrue(info.frameRate in 29.0..31.0)
            val dec = VideoDecoder(TestAssets.target, uri, 0, info.durationMs * 1000, 10.0, 480, info.rotation)
            var frames = 0
            var luma = 0.0
            var w = 0; var h = 0
            val count = dec.decode { bmp, pts, _ -> frames++; luma += meanLuma(bmp); w = bmp.width; h = bmp.height; assertTrue(pts >= 0) }
            Log.i("KTTest", "$name decoded $count frames ${w}x$h fallback=${dec.usedFallback} luma=${luma / frames}")
            assertEquals(count, frames)
            assertTrue("$name frames=$frames", frames in 9..11)
            assertEquals(480, w)
            assertTrue("image must not be black/blank", luma / frames in 40.0..230.0)
        }
    }

    @Test fun rotatedVideoIsDecodedUpright() = runBlocking {
        val uri = TestAssets.video("warrior_rot90.mp4")
        val info = VideoImporter.import(TestAssets.target, uri)
        assertTrue("rotation ${info.rotation}", info.rotation == 90 || info.rotation == 270)
        assertTrue("displayed as portrait", info.height > info.width)
        val dec = VideoDecoder(TestAssets.target, uri, 0, info.durationMs * 1000, 5.0, 480, info.rotation)
        var portrait = false
        dec.decode { bmp, _, _ -> portrait = bmp.height > bmp.width }
        assertTrue(portrait)
    }

    @Test fun trimRangeIsRespected() = runBlocking {
        val uri = TestAssets.video("warrior.mp4")
        val dec = VideoDecoder(TestAssets.target, uri, 400_000, 700_000, 30.0, 320, 0)
        val pts = ArrayList<Long>()
        dec.decode { _, p, _ -> pts.add(p) }
        assertTrue(pts.isNotEmpty())
        assertTrue("pts=$pts", pts.first() >= 400_000 && pts.last() <= 700_000)
    }
}
