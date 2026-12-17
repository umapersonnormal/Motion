package com.kinetrace.core.face

import com.kinetrace.core.capture.CaptureFrame
import com.kinetrace.core.capture.FaceLm
import com.kinetrace.core.filtering.SignalOps
import com.kinetrace.core.motion.FaceTrack
import kotlin.math.roundToInt

/**
 * Builds the clip's facial expression from the per-frame face observations:
 *  - frames where the face was seen (score >= [MIN_SCORE]) keep their blendshape weights;
 *  - short dropouts (<= [BRIDGE_SECONDS]) are bridged by interpolation (confidence 0.3);
 *  - longer ones relax to a neutral face over [RELAX_SECONDS] (confidence 0);
 *  - light zero-phase smoothing removes jitter; eyelids and jaw are smoothed less than brows and gaze so blinks
 *    (about 0.1-0.2 s) survive.
 */
object FaceReconstruction {
    const val MIN_SCORE = 0.5f
    const val BRIDGE_SECONDS = 0.4
    const val RELAX_SECONDS = 0.25

    private val FAST = setOf(FaceLm.BLINK_L, FaceLm.BLINK_R, FaceLm.JAW_OPEN)

    /** Null when no frame has a face. */
    fun build(frames: List<CaptureFrame>, fps: Double): FaceTrack? {
        val n = frames.size
        val seen = BooleanArray(n) { frames[it].face?.let { f -> f.score >= MIN_SCORE } == true }
        if (seen.none { it }) return null
        val track = FaceTrack(n)
        val bridge = (BRIDGE_SECONDS * fps).roundToInt().coerceAtLeast(1)
        val relax = (RELAX_SECONDS * fps).roundToInt().coerceAtLeast(1)
        // confidence: seen 1, bridged 0.3, relaxed 0
        val bridged = BooleanArray(n)
        for (run in SignalOps.runs(BooleanArray(n) { !seen[it] })) {
            val inside = run.first > 0 && run.last < n - 1
            if (inside && run.count() <= bridge) for (f in run) bridged[f] = true
        }
        for (f in 0 until n) track.confidence[f] = if (seen[f]) 1f else if (bridged[f]) 0.3f else 0f
        for (c in 0 until FaceLm.COUNT) {
            val v = DoubleArray(n)
            for (f in 0 until n) v[f] = frames[f].face?.takeIf { seen[f] }?.blendshapes?.get(c)?.toDouble() ?: Double.NaN
            // bridge short gaps linearly
            for (run in SignalOps.runs(BooleanArray(n) { !seen[it] })) {
                val a = run.first - 1; val b = run.last + 1
                if (bridged[run.first]) {
                    for (f in run) v[f] = v[a] + (v[b] - v[a]) * (f - a).toDouble() / (b - a)
                } else {
                    // relax towards neutral: fade from the last / to the next seen value over `relax` frames
                    for (f in run) {
                        val fromA = if (a >= 0) (1.0 - (f - a).toDouble() / relax).coerceAtLeast(0.0) * v[a] else 0.0
                        val toB = if (b < n) (1.0 - (b - f).toDouble() / relax).coerceAtLeast(0.0) * v[b] else 0.0
                        v[f] = maxOf(fromA, toB)
                    }
                }
            }
            val sigma = (if (c in FAST) 0.02 else 0.045) * fps
            val s = if (sigma > 0.3) SignalOps.gaussian(v, sigma) else v
            for (f in 0 until n) track.set(f, c, s[f].toFloat())
        }
        return track
    }
}

/** What the face is doing at one frame, in terms useful for animation. */
data class FaceState(
    /** 0 = open, 1 = closed (subject's left / right eye). */
    val eyeClosedLeft: Double, val eyeClosedRight: Double,
    /** Gaze relative to the head (degrees): + yaw towards the subject's left, + pitch up. */
    val gazeYawDeg: Double, val gazePitchDeg: Double,
    val jawOpen: Double, val smile: Double, val pucker: Double, val funnel: Double, val stretch: Double,
    /** Brows: outer raise, inner raise (worried), lowered (angry/serious). */
    val browUp: Double, val browInnerUp: Double, val browDown: Double,
    val eyeSquint: Double
) {
    companion object {
        /** Typical eye rotation reached at a full "look" blendshape. */
        const val MAX_YAW_DEG = 30.0
        const val MAX_PITCH_DEG = 25.0

        fun of(t: FaceTrack, f: Int): FaceState = of { c -> t.get(f, c).toDouble() }

        /** Interpolated at a fractional frame position. */
        fun at(t: FaceTrack, pos: Double): FaceState {
            val f0 = pos.toInt().coerceIn(0, t.frameCount - 1); val f1 = (f0 + 1).coerceAtMost(t.frameCount - 1)
            val u = (pos - f0).coerceIn(0.0, 1.0)
            return of { c -> t.get(f0, c) * (1 - u) + t.get(f1, c) * u }
        }

        fun of(w: (Int) -> Double): FaceState {
            val L = FaceLm
            val yaw = ((w(L.LOOK_OUT_L) + w(L.LOOK_IN_R)) - (w(L.LOOK_IN_L) + w(L.LOOK_OUT_R))) / 2 * MAX_YAW_DEG
            val pitch = ((w(L.LOOK_UP_L) + w(L.LOOK_UP_R)) - (w(L.LOOK_DOWN_L) + w(L.LOOK_DOWN_R))) / 2 * MAX_PITCH_DEG
            return FaceState(
                eyeClosedLeft = w(L.BLINK_L), eyeClosedRight = w(L.BLINK_R),
                gazeYawDeg = yaw, gazePitchDeg = pitch,
                jawOpen = w(L.JAW_OPEN), smile = (w(L.SMILE_L) + w(L.SMILE_R)) / 2,
                pucker = w(L.MOUTH_PUCKER), funnel = w(L.MOUTH_FUNNEL), stretch = (w(L.STRETCH_L) + w(L.STRETCH_R)) / 2,
                browUp = (w(L.BROW_OUTER_UP_L) + w(L.BROW_OUTER_UP_R)) / 2, browInnerUp = w(L.BROW_INNER_UP),
                browDown = (w(L.BROW_DOWN_L) + w(L.BROW_DOWN_R)) / 2,
                eyeSquint = (w(L.CHEEK_SQUINT_L) + w(L.CHEEK_SQUINT_R)) / 2
            )
        }
    }
}

/**
 * Facial expression -> standard MMD morphs (names shared by most MMD models).
 *  - Eyes: both closed -> まばたき; the difference between the eyes -> ウィンク (left eye) / ウィンク右 (right eye).
 *    Some older models swap the two winks; a blink always uses まばたき.
 *  - Mouth: jaw opening, rounding (pucker / funnel) and widening (stretch / smile) are mixed into the vowel shapes
 *    あ い う え お (their sum never exceeds 1, so shapes do not pile up).
 *  - Brows: 困る (inner raise), 怒り (lowered), にこり (raised).
 */
object MmdFaceMapping {
    val MORPHS = listOf("まばたき", "ウィンク", "ウィンク右", "あ", "い", "う", "え", "お", "困る", "怒り", "にこり")

    fun morphs(s: FaceState): Map<String, Double> {
        fun c(x: Double) = x.coerceIn(0.0, 1.0)
        val both = minOf(s.eyeClosedLeft, s.eyeClosedRight)
        val open = c(s.jawOpen * 1.6)
        val round = c(maxOf(s.pucker, s.funnel) * 1.4)
        val wide = c(s.stretch + s.smile * 0.5)
        val vowels = linkedMapOf(
            "あ" to c(open * (1 - round) * (1 - wide * 0.6)),
            "い" to c(wide * (1 - open * 2)),
            "う" to c(round * (1 - open * 1.5)),
            "え" to c(open * wide * 1.5),
            "お" to c(open * round * 2)
        )
        val sum = vowels.values.sum()
        if (sum > 1) for (k in vowels.keys.toList()) vowels[k] = vowels.getValue(k) / sum
        return linkedMapOf(
            "まばたき" to c(both),
            "ウィンク" to c(s.eyeClosedLeft - both),
            "ウィンク右" to c(s.eyeClosedRight - both)
        ) + vowels + linkedMapOf(
            "困る" to c(s.browInnerUp * (1 - s.browUp * 0.5)),
            "怒り" to c(s.browDown),
            "にこり" to c(s.browUp)
        )
    }

    /** Eye rotation for the MMD eye bone (両目): a gentler copy of the gaze (MMD eye bones move the iris a lot). */
    const val EYE_BONE_SCALE = 0.5
}
