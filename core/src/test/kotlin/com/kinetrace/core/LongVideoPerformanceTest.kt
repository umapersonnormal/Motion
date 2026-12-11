package com.kinetrace.core

import com.kinetrace.core.capture.CaptureData
import com.kinetrace.core.capture.CaptureFrame
import com.kinetrace.core.capture.CaptureIO
import com.kinetrace.core.export.ExportEngine
import com.kinetrace.core.export.ExportFormat
import com.kinetrace.core.reconstruction.Pose3DReconstructor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.OutputStream

/**
 * Long-video behaviour: a 10-minute capture at 30 fps (18 000 frames, built by looping real landmark
 * data with continuous timestamps) is streamed to disk, read back, reconstructed and exported while
 * measuring time and heap.
 */
class LongVideoPerformanceTest {
    @Test fun tenMinuteCapture() {
        val src = Fixtures.capture("face-demographics-walking.ktcap")
        val posed = src.frames.filter { it.pose != null }
        val target = 18_000
        val file = File.createTempFile("long", ".ktcap")
        file.deleteOnExit()
        val header = src.header.copy(analysisFps = 30.0)
        CaptureIO.writer(file, header).use { w ->
            for (i in 0 until target) {
                // ping-pong through the real frames so the motion stays continuous
                val cycle = posed.size * 2 - 2
                val k = i % cycle
                val fr = posed[if (k < posed.size) k else cycle - k]
                w.write(CaptureFrame((i * 1e6 / 30).toLong(), fr.pose, fr.leftHand, fr.rightHand))
            }
        }
        val rt = Runtime.getRuntime()
        System.gc()
        val heap0 = rt.totalMemory() - rt.freeMemory()
        val t0 = System.nanoTime()
        val capture: CaptureData = CaptureIO.read(file)
        val t1 = System.nanoTime()
        assertEquals(target, capture.size)
        val clip = Pose3DReconstructor().reconstruct(capture) { _, _ -> }
        val t2 = System.nanoTime()
        val heapPeak = rt.totalMemory() - rt.freeMemory()
        var bytes = 0L
        val counter = object : OutputStream() { override fun write(b: Int) { bytes++ }; override fun write(b: ByteArray, o: Int, l: Int) { bytes += l } }
        ExportEngine.export(clip, ExportFormat.BVH, counter)
        val t3 = System.nanoTime()
        println("long video: frames=$target file=${file.length() / 1024} KiB read=${(t1 - t0) / 1e6} ms reconstruct=${(t2 - t1) / 1e6} ms " +
            "bvh=${(t3 - t2) / 1e6} ms (${bytes / 1024} KiB) heap≈${(heapPeak - heap0) / (1024 * 1024)} MiB")
        assertEquals(target, clip.frameCount)
        assertTrue("reconstruction too slow", (t2 - t1) / 1e9 < 120)
        assertTrue(clip.rotations.all { it.isFinite() })
    }
}
