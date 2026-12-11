package com.kinetrace.mocap.video

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.kinetrace.mocap.data.VideoInfo
import java.io.File
import java.io.FileOutputStream

class UnsupportedVideoException(msg: String) : Exception(msg)

/**
 * Imports a video chosen from the gallery, the file manager or recorded with the camera: keeps a
 * persistent read grant (or copies the file into app storage when the provider does not allow it),
 * reads its metadata and verifies that a decoder exists on this device (MP4/MOV/3GP with H.264/H.265,
 * MKV/WebM with VP8/VP9/AV1, depending on the phone's codecs).
 */
object VideoImporter {

    fun import(context: Context, uri: Uri): VideoInfo {
        val cr = context.contentResolver
        val usable = persistOrCopy(context, uri)
        val name = displayName(cr, uri) ?: usable.lastPathSegment ?: "video"
        val mime = cr.getType(uri) ?: guessMime(name)
        val size = sizeOf(cr, uri).takeIf { it > 0 }
            ?: (if (usable.scheme == ContentResolver.SCHEME_FILE) File(usable.path!!).length() else -1L)

        val ex = MediaExtractor()
        try {
            ex.setDataSource(context, usable, null)
        } catch (e: Exception) {
            throw UnsupportedVideoException("Não foi possível abrir o vídeo ($name): ${e.message}")
        }
        var videoTrack = -1
        var format: MediaFormat? = null
        for (i in 0 until ex.trackCount) {
            val f = ex.getTrackFormat(i)
            if (f.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true) { videoTrack = i; format = f; break }
        }
        ex.release()
        if (videoTrack < 0 || format == null) throw UnsupportedVideoException("O arquivo não contém uma faixa de vídeo.")
        val codecMime = format.getString(MediaFormat.KEY_MIME)!!
        val decoder = MediaCodecList(MediaCodecList.REGULAR_CODECS).findDecoderForFormat(stripForQuery(format))
        if (decoder == null) throw UnsupportedVideoException("Este aparelho não possui decodificador para $codecMime.")

        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(context, usable)
            val duration = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                ?: (if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) / 1000 else 0L)
            val w = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: format.getInteger(MediaFormat.KEY_WIDTH)
            val h = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: format.getInteger(MediaFormat.KEY_HEIGHT)
            val rot = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val fps = when {
                format.containsKey(MediaFormat.KEY_FRAME_RATE) -> runCatching { format.getInteger(MediaFormat.KEY_FRAME_RATE).toDouble() }
                    .getOrElse { format.getFloat(MediaFormat.KEY_FRAME_RATE).toDouble() }
                else -> {
                    val frames = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toDoubleOrNull()
                    if (frames != null && duration > 0) frames * 1000.0 / duration else 30.0
                }
            }
            val (dw, dh) = if (rot % 180 != 0) h to w else w to h
            return VideoInfo(usable.toString(), name, mime, duration, dw, dh, rot, fps, size)
        } finally {
            mmr.release()
        }
    }

    private fun stripForQuery(f: MediaFormat): MediaFormat {
        // findDecoderForFormat rejects formats that carry a frame rate on some API levels
        val copy = MediaFormat.createVideoFormat(f.getString(MediaFormat.KEY_MIME)!!, f.getInteger(MediaFormat.KEY_WIDTH), f.getInteger(MediaFormat.KEY_HEIGHT))
        if (f.containsKey(MediaFormat.KEY_PROFILE)) copy.setInteger(MediaFormat.KEY_PROFILE, f.getInteger(MediaFormat.KEY_PROFILE))
        return copy
    }

    /** Keeps long-term access to content URIs; copies the file when that is impossible. */
    private fun persistOrCopy(context: Context, uri: Uri): Uri {
        if (uri.scheme == ContentResolver.SCHEME_FILE) return uri
        if (uri.authority == context.packageName + ".files") return uri
        try {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            return uri
        } catch (_: SecurityException) {
            // Provider does not offer persistable grants (e.g. some galleries / shares): copy locally.
        }
        val dir = File(context.filesDir, "videos").apply { mkdirs() }
        val name = (displayName(context.contentResolver, uri) ?: "video.mp4").replace(Regex("[^A-Za-z0-9._-]"), "_")
        val out = File(dir, "${System.currentTimeMillis()}_$name")
        context.contentResolver.openInputStream(uri)?.use { input -> FileOutputStream(out).use { input.copyTo(it, 1 shl 16) } }
            ?: throw UnsupportedVideoException("Sem permissão para ler o vídeo.")
        return Uri.fromFile(out)
    }

    private fun displayName(cr: ContentResolver, uri: Uri): String? = runCatching {
        cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment

    private fun sizeOf(cr: ContentResolver, uri: Uri): Long = runCatching {
        cr.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c -> if (c.moveToFirst()) c.getLong(0) else -1L }
    }.getOrNull() ?: runCatching { File(uri.path!!).length() }.getOrDefault(-1L)

    fun guessMime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "mov", "qt" -> "video/quicktime"
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "3gp" -> "video/3gpp"
        else -> "video/mp4"
    }

    fun thumbnail(context: Context, info: VideoInfo, atMs: Long, maxSide: Int = 480): Bitmap? = runCatching {
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(context, Uri.parse(info.uri))
            val b = mmr.getFrameAtTime(atMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return null
            val s = minOf(1f, maxSide.toFloat() / maxOf(b.width, b.height))
            if (s < 1f) Bitmap.createScaledBitmap(b, (b.width * s).toInt(), (b.height * s).toInt(), true) else b
        } finally { mmr.release() }
    }.getOrNull()
}
