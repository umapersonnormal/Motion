package com.kinetrace.mmd

import com.kinetrace.mmd.anim.CameraSampler
import com.kinetrace.mmd.format.VmdParser
import org.junit.Assert.assertEquals
import org.junit.Test

/** Camera eye/forward/up/fov compared with an MMD Tools camera driven by the same VMD (Blender frame = VMD frame + 1). */
class CameraTest {
    @Test fun wavefileCamera() {
        val m = VmdParser.parse(TestAssets.file("three/vmds/wavefile_camera.vmd").readBytes())
        var worstPos = 0.0; var worstDir = 0.0; var worstFov = 0.0
        TestAssets.file("oracle/camera.tsv").forEachLine { l ->
            val v = l.split('\t'); val f = v[0].toInt(); val n = v.drop(1).map { it.toDouble() }
            val c = CameraSampler.sample(m.camera, f - 1f)!!
            worstPos = maxOf(worstPos, Math.sqrt((c.eye.x - n[0]) * (c.eye.x - n[0]) + (c.eye.y - n[1]) * (c.eye.y - n[1]) + (c.eye.z - n[2]) * (c.eye.z - n[2])))
            worstDir = maxOf(worstDir, Math.abs(c.forward.x - n[3]), Math.abs(c.forward.y - n[4]), Math.abs(c.forward.z - n[5]))
            worstDir = maxOf(worstDir, Math.abs(c.up.x - n[6]), Math.abs(c.up.y - n[7]), Math.abs(c.up.z - n[8]))
            worstFov = maxOf(worstFov, Math.abs(c.fovDeg - n[9]))
        }
        println("camera: worst eye %.4f, dir %.5f, fov %.4f".format(worstPos, worstDir, worstFov))
        assertEquals(0.0, worstPos, 0.05); assertEquals(0.0, worstDir, 1e-3); assertEquals(0.0, worstFov, 0.01)
    }
}
