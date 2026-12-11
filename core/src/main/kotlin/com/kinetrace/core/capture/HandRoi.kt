package com.kinetrace.core.capture

import kotlin.math.hypot
import kotlin.math.max

/**
 * Square region of interest around one hand, computed from the body pose so the hand landmarker
 * can run on an up-scaled crop. Hands in full-body shots are often < 60 px wide; cropping improves
 * finger accuracy considerably compared with running the hand model on the whole frame.
 */
data class HandRoi(val centerX: Double, val centerY: Double, val size: Double) {
    val left get() = centerX - size / 2
    val top get() = centerY - size / 2

    /** Maps a point normalised to the crop (0..1) back to frame pixels. */
    fun toFrameX(u: Double) = left + u * size
    fun toFrameY(v: Double) = top + v * size

    companion object {
        const val MIN_SIZE_PX = 32.0

        /**
         * @param pose pose observation (normalised image coordinates)
         * @param left true for the subject's left hand
         * @param width frame width in pixels
         * @param height frame height in pixels
         * @return null when the wrist is not visible enough to place a crop
         */
        fun fromPose(pose: PoseObservation, left: Boolean, width: Int, height: Int, minVisibility: Float = 0.2f): HandRoi? {
            val wrist = if (left) PoseLm.LEFT_WRIST else PoseLm.RIGHT_WRIST
            val elbow = if (left) PoseLm.LEFT_ELBOW else PoseLm.RIGHT_ELBOW
            val index = if (left) PoseLm.LEFT_INDEX else PoseLm.RIGHT_INDEX
            val pinky = if (left) PoseLm.LEFT_PINKY else PoseLm.RIGHT_PINKY
            if (pose.visibility(wrist) < minVisibility) return null
            fun px(i: Int) = pose.x(i).toDouble() * width
            fun py(i: Int) = pose.y(i).toDouble() * height
            val wx = px(wrist); val wy = py(wrist)
            val kx = (px(index) + px(pinky)) / 2; val ky = (py(index) + py(pinky)) / 2
            val knuckle = hypot(kx - wx, ky - wy)
            val forearm = hypot(px(elbow) - wx, py(elbow) - wy)
            val shoulders = hypot(px(PoseLm.LEFT_SHOULDER) - px(PoseLm.RIGHT_SHOULDER), py(PoseLm.LEFT_SHOULDER) - py(PoseLm.RIGHT_SHOULDER))
            val size = max(max(3.2 * knuckle, 0.9 * forearm), max(0.7 * shoulders, MIN_SIZE_PX))
            val cx = wx + (kx - wx) * 1.1
            val cy = wy + (ky - wy) * 1.1
            return HandRoi(cx, cy, size)
        }
    }
}
