package com.kinetrace.core

import com.kinetrace.core.capture.CaptureFrame
import com.kinetrace.core.capture.CaptureHeader
import com.kinetrace.core.capture.CaptureIO
import com.kinetrace.core.capture.HandObservation
import com.kinetrace.core.capture.HandRoi
import com.kinetrace.core.capture.PoseObservation
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class CaptureIOTest {
    @Test fun roundTrip() {
        val bos = ByteArrayOutputStream()
        val header = CaptureHeader(1280, 720, 59.94, 30.0, "pose_landmarker_full", "hand_landmarker", "clip.mp4")
        val w = CaptureIO.Writer(bos, header)
        val pose = PoseObservation(FloatArray(165) { it * 0.01f }, FloatArray(99) { -it * 0.001f })
        val hand = HandObservation(0.93f, FloatArray(63) { it * 0.5f }, FloatArray(63) { it * 0.002f })
        w.write(CaptureFrame(0, pose, hand, null))
        w.write(CaptureFrame(33_333, null, null, null))
        w.write(CaptureFrame(66_666, pose, null, hand))
        w.close()
        val data = CaptureIO.read(ByteArrayInputStream(bos.toByteArray()))
        assertEquals(header, data.header)
        assertEquals(3, data.size)
        assertArrayEquals(pose.image, data.frames[0].pose!!.image, 0f)
        assertArrayEquals(pose.world, data.frames[2].pose!!.world, 0f)
        assertNotNull(data.frames[0].leftHand); assertNull(data.frames[0].rightHand)
        assertEquals(0.93f, data.frames[2].rightHand!!.score, 0f)
        assertNull(data.frames[1].pose)
        assertEquals(66_666L, data.frames[2].timestampUs)
    }

    @Test fun truncatedFileKeepsCompleteFrames() {
        val bos = ByteArrayOutputStream()
        val w = CaptureIO.Writer(bos, CaptureHeader(10, 10, 30.0, 30.0, "a", "b"))
        val pose = PoseObservation(FloatArray(165), FloatArray(99))
        repeat(5) { w.write(CaptureFrame(it.toLong(), pose, null, null)) }
        w.close()
        val bytes = bos.toByteArray()
        val cut = bytes.copyOf(bytes.size - 100)
        val data = CaptureIO.read(ByteArrayInputStream(cut))
        assertEquals(4, data.size)
    }

    @Test fun realFixturesParse() {
        for (name in listOf("openpose.ktcap", "people-detection.ktcap", "face-demographics-walking.ktcap", "warrior.ktcap")) {
            val c = Fixtures.capture(name)
            assertTrue("$name has frames", c.size > 50)
            assertTrue("$name has poses", c.poseDetectionRate() > 0.2)
        }
    }

    @Test fun handRoiCoversHandAndScalesWithBody() {
        val img = FloatArray(165)
        fun set(i: Int, x: Float, y: Float) { img[i * 5] = x; img[i * 5 + 1] = y; img[i * 5 + 3] = 0.9f }
        set(11, 0.55f, 0.30f); set(12, 0.45f, 0.30f) // shoulders
        set(13, 0.60f, 0.45f); set(15, 0.62f, 0.58f) // elbow, wrist
        set(17, 0.625f, 0.62f); set(19, 0.635f, 0.615f) // pinky, index
        val roi = HandRoi.fromPose(PoseObservation(img, FloatArray(99)), true, 1000, 1000)!!
        // the box must contain the wrist and knuckles
        val wx = 620.0; val wy = 580.0
        assertTrue(wx > roi.left && wx < roi.left + roi.size && wy > roi.top && wy < roi.top + roi.size)
        assertTrue(roi.size >= 0.9 * 130) // >= 0.9 * forearm length in px
        // invisible wrist -> no ROI
        img[15 * 5 + 3] = 0.05f
        assertNull(HandRoi.fromPose(PoseObservation(img, FloatArray(99)), true, 1000, 1000))
    }
}
