package com.kinetrace.core.capture

/**
 * MediaPipe Face Landmarker blendshapes (ARKit-style, 52 channels). "Left"/"Right" are the subject's own sides,
 * consistent with the body landmarks (checked on real video: gaze and blinks correlate with the iris and eyelid
 * geometry of the eye the body model labels as the subject's left).
 */
object FaceLm {
    val CHANNELS = listOf(
        "_neutral", "browDownLeft", "browDownRight", "browInnerUp", "browOuterUpLeft", "browOuterUpRight",
        "cheekPuff", "cheekSquintLeft", "cheekSquintRight", "eyeBlinkLeft", "eyeBlinkRight",
        "eyeLookDownLeft", "eyeLookDownRight", "eyeLookInLeft", "eyeLookInRight", "eyeLookOutLeft", "eyeLookOutRight",
        "eyeLookUpLeft", "eyeLookUpRight", "eyeSquintLeft", "eyeSquintRight", "eyeWideLeft", "eyeWideRight",
        "jawForward", "jawLeft", "jawOpen", "jawRight", "mouthClose", "mouthDimpleLeft", "mouthDimpleRight",
        "mouthFrownLeft", "mouthFrownRight", "mouthFunnel", "mouthLeft", "mouthLowerDownLeft", "mouthLowerDownRight",
        "mouthPressLeft", "mouthPressRight", "mouthPucker", "mouthRight", "mouthRollLower", "mouthRollUpper",
        "mouthShrugLower", "mouthShrugUpper", "mouthSmileLeft", "mouthSmileRight", "mouthStretchLeft", "mouthStretchRight",
        "mouthUpperUpLeft", "mouthUpperUpRight", "noseSneerLeft", "noseSneerRight"
    )
    val COUNT = CHANNELS.size
    private val index = CHANNELS.withIndex().associate { it.value to it.index }
    fun indexOf(name: String): Int? = index[name]

    val BROW_DOWN_L = index.getValue("browDownLeft"); val BROW_DOWN_R = index.getValue("browDownRight")
    val BROW_INNER_UP = index.getValue("browInnerUp")
    val BROW_OUTER_UP_L = index.getValue("browOuterUpLeft"); val BROW_OUTER_UP_R = index.getValue("browOuterUpRight")
    val CHEEK_SQUINT_L = index.getValue("cheekSquintLeft"); val CHEEK_SQUINT_R = index.getValue("cheekSquintRight")
    val BLINK_L = index.getValue("eyeBlinkLeft"); val BLINK_R = index.getValue("eyeBlinkRight")
    val LOOK_DOWN_L = index.getValue("eyeLookDownLeft"); val LOOK_DOWN_R = index.getValue("eyeLookDownRight")
    val LOOK_IN_L = index.getValue("eyeLookInLeft"); val LOOK_IN_R = index.getValue("eyeLookInRight")
    val LOOK_OUT_L = index.getValue("eyeLookOutLeft"); val LOOK_OUT_R = index.getValue("eyeLookOutRight")
    val LOOK_UP_L = index.getValue("eyeLookUpLeft"); val LOOK_UP_R = index.getValue("eyeLookUpRight")
    val EYE_WIDE_L = index.getValue("eyeWideLeft"); val EYE_WIDE_R = index.getValue("eyeWideRight")
    val JAW_OPEN = index.getValue("jawOpen")
    val MOUTH_FUNNEL = index.getValue("mouthFunnel"); val MOUTH_PUCKER = index.getValue("mouthPucker")
    val SMILE_L = index.getValue("mouthSmileLeft"); val SMILE_R = index.getValue("mouthSmileRight")
    val STRETCH_L = index.getValue("mouthStretchLeft"); val STRETCH_R = index.getValue("mouthStretchRight")
    val FROWN_L = index.getValue("mouthFrownLeft"); val FROWN_R = index.getValue("mouthFrownRight")
}

/**
 * Square crop around the head predicted from the body pose's face points (nose, eyes, ears, mouth), so the face
 * model also works in full-body shots where the face covers a few dozen pixels.
 */
class FaceRoi(val left: Double, val top: Double, val size: Double) {
    fun toFrameX(u: Double) = left + u * size
    fun toFrameY(v: Double) = top + v * size

    companion object {
        fun fromPose(p: PoseObservation, frameW: Int, frameH: Int): FaceRoi? {
            var cx = 0.0; var cy = 0.0; var k = 0
            for (i in 0..10) { if (p.visibility(i) < 0.3f) continue; cx += p.x(i) * frameW; cy += p.y(i) * frameH; k++ }
            if (k < 3) return null
            cx /= k; cy /= k
            fun d(a: Int, b: Int) = kotlin.math.hypot((p.x(a) - p.x(b)) * frameW.toDouble(), (p.y(a) - p.y(b)) * frameH.toDouble())
            val ears = d(PoseLm.LEFT_EAR, PoseLm.RIGHT_EAR)
            val eyeMouth = d(PoseLm.LEFT_EYE, PoseLm.MOUTH_LEFT)
            val size = maxOf(ears * 2.8, eyeMouth * 5.0, 32.0)
            return FaceRoi(cx - size / 2, cy - size / 2, size)
        }
    }
}
