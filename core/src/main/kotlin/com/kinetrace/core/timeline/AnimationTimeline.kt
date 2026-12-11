package com.kinetrace.core.timeline

import com.kinetrace.core.filtering.SignalOps
import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Vec3
import com.kinetrace.core.motion.MotionClip
import kotlin.math.floor

/**
 * Playback state machine for a clip: play/pause, speed, looping (optionally inside a range),
 * frame stepping and seeking. Time is continuous so slow motion interpolates between frames.
 */
class AnimationTimeline(val frameCount: Int, val fps: Double) {
    var time: Double = 0.0
        private set
    var playing = false
    var speed = 1.0
        set(v) { field = v.coerceIn(0.05, 4.0) }
    var looping = true
    var rangeStart = 0
        private set
    var rangeEnd = (frameCount - 1).coerceAtLeast(0)
        private set

    val duration get() = (frameCount - 1).coerceAtLeast(0) / fps
    val frame: Int get() = (time * fps + 1e-6).toInt().coerceIn(0, (frameCount - 1).coerceAtLeast(0))
    /** Fractional frame position (for interpolated drawing). */
    val framePosition: Double get() = (time * fps).coerceIn(0.0, (frameCount - 1).coerceAtLeast(0).toDouble())

    fun setRange(start: Int, end: Int) {
        rangeStart = start.coerceIn(0, frameCount - 1)
        rangeEnd = end.coerceIn(rangeStart, frameCount - 1)
        if (frame < rangeStart || frame > rangeEnd) seek(rangeStart)
    }

    fun seek(f: Int) { time = f.coerceIn(0, (frameCount - 1).coerceAtLeast(0)) / fps }
    fun seekTime(t: Double) { time = t.coerceIn(0.0, duration) }
    fun step(delta: Int) { playing = false; seek(frame + delta) }
    fun togglePlay() {
        if (!playing && frame >= rangeEnd && !looping) seek(rangeStart)
        playing = !playing
    }

    /** Advances playback by wall-clock [dtSeconds]; returns true if the frame changed. */
    fun advance(dtSeconds: Double): Boolean {
        if (!playing || frameCount < 2) return false
        val before = frame
        val start = rangeStart / fps
        val end = rangeEnd / fps
        time += dtSeconds * speed
        if (time > end) {
            if (looping && end > start) time = start + (time - end) % (end - start)
            else { time = end; playing = false }
        }
        if (time < start) time = start
        return frame != before
    }

    companion object {
        /** Interpolated local pose at fractional frame position [pos]. */
        fun sample(clip: MotionClip, pos: Double, outRot: Array<Quat>): Vec3 {
            val f0 = floor(pos).toInt().coerceIn(0, clip.frameCount - 1)
            val f1 = (f0 + 1).coerceAtMost(clip.frameCount - 1)
            val t = (pos - f0).coerceIn(0.0, 1.0)
            for (j in 0 until clip.jointCount) {
                outRot[j] = if (t < 1e-4 || f0 == f1) clip.rotation(f0, j) else Quat.slerp(clip.rotation(f0, j), clip.rotation(f1, j), t)
            }
            return clip.root(f0).lerp(clip.root(f1), t)
        }
    }
}

/**
 * Finds key poses: frames where whole-body angular speed reaches a local minimum (extremes of a
 * movement), which is where an animator would place keyframes. Used for the timeline key markers.
 */
object KeyPoseExtractor {
    fun extract(clip: MotionClip, minSpacingSeconds: Double = 0.25): List<Int> {
        val n = clip.frameCount
        if (n < 3) return listOf(0)
        val speed = DoubleArray(n)
        for (f in 1 until n) {
            var s = 0.0
            for (j in 0 until clip.jointCount) s += Quat.angleBetween(clip.rotation(f - 1, j), clip.rotation(f, j))
            speed[f] = s * clip.fps
        }
        speed[0] = speed[1]
        val sm = SignalOps.gaussian(speed, 1.5)
        val spacing = (minSpacingSeconds * clip.fps).toInt().coerceAtLeast(1)
        val keys = arrayListOf(0)
        for (f in 1 until n - 1) {
            if (sm[f] <= sm[f - 1] && sm[f] < sm[f + 1] && f - keys.last() >= spacing) keys.add(f)
        }
        if (n - 1 - keys.last() >= spacing) keys.add(n - 1) else keys[keys.size - 1] = n - 1
        return keys
    }
}
