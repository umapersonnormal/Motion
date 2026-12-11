package com.kinetrace.core.capture

/**
 * Raw per-frame output of the vision models. Coordinates are stored exactly as produced by
 * MediaPipe so the reconstruction can be re-run with different settings without re-analysing video.
 *
 * - image landmarks: x,y normalised to the analysed (rotation-corrected) frame, z = relative depth.
 * - world landmarks: metres, MediaPipe camera-aligned axes (x right, y down, z away from camera),
 *   pose origin at the hip centre, hand origin at the hand centre.
 */
class PoseObservation(
    /** 33 * 5 floats: x, y, z, visibility, presence. */
    val image: FloatArray,
    /** 33 * 3 floats: x, y, z (metres). */
    val world: FloatArray
) {
    init {
        require(image.size == PoseLm.COUNT * 5) { "pose image landmarks must have ${PoseLm.COUNT * 5} floats" }
        require(world.size == PoseLm.COUNT * 3) { "pose world landmarks must have ${PoseLm.COUNT * 3} floats" }
    }

    fun x(i: Int) = image[i * 5]
    fun y(i: Int) = image[i * 5 + 1]
    fun visibility(i: Int) = image[i * 5 + 3]
    fun presence(i: Int) = image[i * 5 + 4]
}

class HandObservation(
    /** Hand-landmarker confidence (handedness score * presence). */
    val score: Float,
    /** 21 * 3 floats, x,y normalised to the full analysed frame, z relative depth. */
    val image: FloatArray,
    /** 21 * 3 floats, metres. */
    val world: FloatArray
) {
    init {
        require(image.size == HandLm.COUNT * 3)
        require(world.size == HandLm.COUNT * 3)
    }
}

class CaptureFrame(
    /** Presentation timestamp in the source video (microseconds). */
    val timestampUs: Long,
    val pose: PoseObservation?,
    val leftHand: HandObservation?,
    val rightHand: HandObservation?
)

data class CaptureHeader(
    /** Width/height of the analysed frames after applying the video rotation. */
    val frameWidth: Int,
    val frameHeight: Int,
    /** Frame rate of the source video. */
    val sourceFps: Double,
    /** Frame rate at which frames were sampled for analysis. */
    val analysisFps: Double,
    val poseModel: String,
    val handModel: String,
    val sourceName: String = ""
)

class CaptureData(val header: CaptureHeader, val frames: List<CaptureFrame>) {
    val size get() = frames.size
    fun poseDetectionRate(): Double = if (frames.isEmpty()) 0.0 else frames.count { it.pose != null }.toDouble() / frames.size
    fun handDetectionRate(): Double = if (frames.isEmpty()) 0.0 else
        frames.sumOf { (if (it.leftHand != null) 1 else 0) + (if (it.rightHand != null) 1 else 0) }.toDouble() / (2.0 * frames.size)
}
