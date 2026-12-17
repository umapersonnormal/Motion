package com.kinetrace.core.motion

import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Vec3
import com.kinetrace.core.skeleton.Skeleton

enum class LocomotionState(val label: String) {
    UNKNOWN("Desconhecido"),
    IDLE("Parado"),
    WALK("Caminhando"),
    RUN("Correndo"),
    JUMP("Saltando"),
    CROUCH("Agachado/Sentado"),
    NO_BODY("Sem corpo")
}

data class LocomotionSegment(val start: Int, val end: Int, val state: LocomotionState)

data class LocomotionSummary(
    val segments: List<LocomotionSegment>,
    val steps: Int,
    val distanceMeters: Double,
    val averageSpeed: Double,
    val maxSpeed: Double,
    val cadenceStepsPerMin: Double
)

/** Information about how the reconstruction was derived; shown to the user so inferred data is explicit. */
data class ClipMeta(
    val sourceName: String = "",
    val horizontalFovDeg: Double = 69.0,
    /** Estimated camera position/orientation in the world (floor at y = 0). */
    val cameraPosition: Vec3 = Vec3.ZERO,
    val cameraRotation: Quat = Quat.IDENTITY,
    val cameraTiltDeg: Double = 0.0,
    val floorFitQuality: Double = 0.0,
    val floorFromFit: Boolean = false,
    val poseDetectionRate: Double = 0.0,
    val handDetectionRate: Double = 0.0,
    val interpolatedFrames: Int = 0,
    val anomaliesCorrected: Int = 0,
    val inferredJointRatio: Double = 0.0,
    val footSlideBefore: Double = 0.0,
    val footSlideAfter: Double = 0.0,
    val notes: List<String> = emptyList()
)

/**
 * Dense skeletal animation: one sample per frame. Stored in flat float arrays to keep long clips compact.
 * Rotations are local (relative to the rest pose), quaternions (w, x, y, z).
 */
class MotionClip(
    val skeleton: Skeleton,
    val fps: Double,
    val frameCount: Int,
    val rootPositions: FloatArray = FloatArray(frameCount * 3),
    val rotations: FloatArray = FloatArray(frameCount * skeleton.size * 4).also { a ->
        for (i in 0 until frameCount * skeleton.size) a[i * 4] = 1f
    },
    /** Per-joint confidence in [0,1]; < 0.5 is treated as inferred / low confidence. */
    val confidence: FloatArray = FloatArray(frameCount * skeleton.size) { 1f },
    /** Foot contact flags: [frame*2 + 0] left, [frame*2 + 1] right. */
    val contacts: ByteArray = ByteArray(frameCount * 2),
    val sourceTimesUs: LongArray = LongArray(frameCount) { (it * 1_000_000.0 / fps).toLong() },
    var meta: ClipMeta = ClipMeta(),
    var locomotion: LocomotionSummary? = null,
    /** Facial expression per frame (blendshapes), or null when the face was not tracked. */
    var face: FaceTrack? = null
) {
    val jointCount get() = skeleton.size
    val durationSeconds get() = if (frameCount <= 1) 0.0 else (frameCount - 1) / fps

    init {
        require(rootPositions.size == frameCount * 3)
        require(rotations.size == frameCount * skeleton.size * 4)
        require(confidence.size == frameCount * skeleton.size)
        require(contacts.size == frameCount * 2)
        require(sourceTimesUs.size == frameCount)
    }

    fun root(f: Int) = Vec3(rootPositions[f * 3].toDouble(), rootPositions[f * 3 + 1].toDouble(), rootPositions[f * 3 + 2].toDouble())

    fun setRoot(f: Int, v: Vec3) {
        rootPositions[f * 3] = v.x.toFloat(); rootPositions[f * 3 + 1] = v.y.toFloat(); rootPositions[f * 3 + 2] = v.z.toFloat()
    }

    fun rotation(f: Int, j: Int): Quat {
        val o = (f * jointCount + j) * 4
        return Quat(rotations[o].toDouble(), rotations[o + 1].toDouble(), rotations[o + 2].toDouble(), rotations[o + 3].toDouble())
    }

    fun setRotation(f: Int, j: Int, q0: Quat) {
        val q = q0.normalized()
        val o = (f * jointCount + j) * 4
        rotations[o] = q.w.toFloat(); rotations[o + 1] = q.x.toFloat(); rotations[o + 2] = q.y.toFloat(); rotations[o + 3] = q.z.toFloat()
    }

    fun localRotations(f: Int): Array<Quat> = Array(jointCount) { rotation(f, it) }

    fun confidence(f: Int, j: Int) = confidence[f * jointCount + j]
    fun setConfidence(f: Int, j: Int, c: Float) { confidence[f * jointCount + j] = c.coerceIn(0f, 1f) }

    fun contact(f: Int, left: Boolean) = contacts[f * 2 + (if (left) 0 else 1)].toInt() != 0
    fun setContact(f: Int, left: Boolean, c: Boolean) { contacts[f * 2 + (if (left) 0 else 1)] = if (c) 1 else 0 }

    fun timeOf(f: Int) = f / fps

    /** Global joint positions and rotations at frame [f]. */
    fun pose(f: Int): Pair<Array<Vec3>, Array<Quat>> = skeleton.forwardKinematics(root(f), localRotations(f))

    fun copy(): MotionClip = MotionClip(
        skeleton, fps, frameCount, rootPositions.copyOf(), rotations.copyOf(), confidence.copyOf(),
        contacts.copyOf(), sourceTimesUs.copyOf(), meta, locomotion, face?.copy()
    )

    /** New clip containing frames [start..endInclusive] (time restarts at 0). */
    fun subClip(start: Int, endInclusive: Int): MotionClip {
        val s = start.coerceIn(0, frameCount - 1); val e = endInclusive.coerceIn(s, frameCount - 1)
        val n = e - s + 1
        val snap = snapshot(s, e)
        return MotionClip(skeleton, fps, n, snap.root, snap.rotations, snap.confidence, snap.contacts,
            sourceTimesUs.copyOfRange(s, e + 1), meta, locomotion?.let { l ->
                l.copy(segments = l.segments.filter { it.end >= s && it.start <= e }.map { it.copy(start = maxOf(0, it.start - s), end = minOf(n - 1, it.end - s)) })
            }, face?.range(s, e))
    }

    /** Frame-range snapshot used by undo. */
    fun snapshot(start: Int, endInclusive: Int): ClipSnapshot {
        val s = start.coerceIn(0, frameCount - 1); val e = endInclusive.coerceIn(s, frameCount - 1)
        return ClipSnapshot(
            s, e,
            rootPositions.copyOfRange(s * 3, (e + 1) * 3),
            rotations.copyOfRange(s * jointCount * 4, (e + 1) * jointCount * 4),
            confidence.copyOfRange(s * jointCount, (e + 1) * jointCount),
            contacts.copyOfRange(s * 2, (e + 1) * 2)
        )
    }

    fun restore(s: ClipSnapshot) {
        s.root.copyInto(rootPositions, s.start * 3)
        s.rotations.copyInto(rotations, s.start * jointCount * 4)
        s.confidence.copyInto(confidence, s.start * jointCount)
        s.contacts.copyInto(contacts, s.start * 2)
    }

    /** Mean confidence of a frame (all joints). */
    fun frameConfidence(f: Int): Float {
        var s = 0f
        for (j in 0 until jointCount) s += confidence(f, j)
        return s / jointCount
    }
}

/**
 * Facial expression track: [com.kinetrace.core.capture.FaceLm.COUNT] blendshape weights per frame (0..1) and a
 * per-frame confidence (0 where the face was not seen and the expression was bridged or relaxed to neutral).
 */
class FaceTrack(val frameCount: Int, val weights: FloatArray = FloatArray(frameCount * CH), val confidence: FloatArray = FloatArray(frameCount)) {
    init { require(weights.size == frameCount * CH && confidence.size == frameCount) }
    fun get(f: Int, c: Int) = weights[f * CH + c]
    fun set(f: Int, c: Int, v: Float) { weights[f * CH + c] = v.coerceIn(0f, 1f) }
    fun copy() = FaceTrack(frameCount, weights.copyOf(), confidence.copyOf())
    fun range(s: Int, e: Int) = FaceTrack(e - s + 1, weights.copyOfRange(s * CH, (e + 1) * CH), confidence.copyOfRange(s, e + 1))
    /** Share of frames where the face was actually seen. */
    fun coverage(): Double = if (frameCount == 0) 0.0 else confidence.count { it >= 0.5f }.toDouble() / frameCount

    companion object { val CH = com.kinetrace.core.capture.FaceLm.COUNT }
}

class ClipSnapshot(
    val start: Int, val end: Int,
    val root: FloatArray, val rotations: FloatArray, val confidence: FloatArray, val contacts: ByteArray
)
