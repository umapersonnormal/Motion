package com.kinetrace.stage.engine

import android.media.MediaPlayer
import java.io.File

/** Music for the stage. While it plays, its position drives the animation clock (as in MMD). */
class StageAudio {
    private var player: MediaPlayer? = null
    @Volatile var name: String? = null; private set
    @Volatile var durationFrames = 0; private set
    /** Audio offset in frames (positive = motion starts later than the music). */
    @Volatile var offsetFrames = 0f
    var onComplete: (() -> Unit)? = null

    fun load(file: File) {
        release()
        val p = MediaPlayer()
        p.setDataSource(file.absolutePath)
        p.prepare()
        p.setOnCompletionListener { onComplete?.invoke() }
        player = p
        name = file.nameWithoutExtension
        durationFrames = (p.duration / 1000f * 30f).toInt()
    }

    val loaded get() = player != null

    /** Frame the music is at, or null when it is not playing. */
    fun clockFrame(): Float? {
        val p = player ?: return null
        return runCatching { if (p.isPlaying) p.currentPosition / 1000f * 30f - offsetFrames else null }.getOrNull()
    }

    fun play(fromFrame: Float, speed: Float) {
        val p = player ?: return
        runCatching {
            p.playbackParams = p.playbackParams.setSpeed(speed.coerceIn(0.25f, 2f))
            p.seekTo(((fromFrame + offsetFrames) / 30f * 1000f).toInt().coerceAtLeast(0))
            p.start()
        }
    }

    fun pause() { runCatching { player?.takeIf { it.isPlaying }?.pause() } }

    fun seek(frame: Float) { runCatching { player?.seekTo(((frame + offsetFrames) / 30f * 1000f).toInt().coerceAtLeast(0)) } }

    fun release() { runCatching { player?.release() }; player = null; name = null; durationFrames = 0 }
}
