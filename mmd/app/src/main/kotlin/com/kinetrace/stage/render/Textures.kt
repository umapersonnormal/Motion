package com.kinetrace.stage.render

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.opengl.GLES30
import android.opengl.GLUtils
import com.kinetrace.mmd.assets.ImageDecoders
import java.io.File

/** A texture decoded on a worker thread, ready to be uploaded on the GL thread. */
class DecodedTexture(val bitmap: Bitmap, val hasAlpha: Boolean)

object Textures {
    /** Longest side kept on the GPU (larger images are halved while decoding). */
    var maxSize = 2048

    /** Decodes PNG/JPEG/BMP/GIF/WebP with Android, TGA and DDS with our decoders; null if unreadable. */
    fun decode(file: File): DecodedTexture? = runCatching {
        val bytes = file.readBytes()
        val bmp: Bitmap? = when {
            ImageDecoders.isDds(bytes) -> ImageDecoders.decodeDds(bytes).let { Bitmap.createBitmap(it.pixels, it.width, it.height, Bitmap.Config.ARGB_8888) }
            ImageDecoders.isTga(file.name) && !looksLikeOther(bytes) -> ImageDecoders.decodeTga(bytes).let { Bitmap.createBitmap(it.pixels, it.width, it.height, Bitmap.Config.ARGB_8888) }
            else -> {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                var sample = 1
                while (maxOf(o.outWidth, o.outHeight) / sample > maxSize) sample *= 2
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 })
                    ?: if (ImageDecoders.isTga(file.name)) ImageDecoders.decodeTga(bytes).let { Bitmap.createBitmap(it.pixels, it.width, it.height, Bitmap.Config.ARGB_8888) } else null
            }
        }
        bmp?.let { b ->
            val scaled = if (maxOf(b.width, b.height) > maxSize) {
                val s = maxSize.toFloat() / maxOf(b.width, b.height)
                Bitmap.createScaledBitmap(b, maxOf(1, (b.width * s).toInt()), maxOf(1, (b.height * s).toInt()), true).also { if (it !== b) b.recycle() }
            } else b
            DecodedTexture(scaled, scaled.hasAlpha() && hasTransparentPixel(scaled))
        }
    }.getOrNull()

    private fun looksLikeOther(b: ByteArray) = b.size > 4 && ((b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte()) || (b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte()) || (b[0] == 'B'.code.toByte() && b[1] == 'M'.code.toByte()))

    private fun hasTransparentPixel(b: Bitmap): Boolean {
        val w = b.width; val h = b.height
        val row = IntArray(w)
        val step = maxOf(1, h / 256)
        for (y in 0 until h step step) { b.getPixels(row, 0, w, 0, y, w, 1); if (row.any { (it ushr 24) < 250 }) return true }
        return false
    }

    /** Uploads with mipmaps; [clamp] for sphere/toon maps. Recycles the bitmap. */
    fun upload(t: DecodedTexture, clamp: Boolean = false): Int {
        val id = Gl.genTexture()
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, t.bitmap, 0)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        val wrap = if (clamp) GLES30.GL_CLAMP_TO_EDGE else GLES30.GL_REPEAT
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, wrap)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, wrap)
        t.bitmap.recycle()
        return id
    }

    fun solid(argb: Int): Int {
        val b = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888); b.setPixel(0, 0, argb)
        return upload(DecodedTexture(b, false), clamp = true)
    }

    /**
     * Built-in toon ramps used for materials that reference MMD's shared toon01..toon10. These are KineStage's
     * own gradients (light at the top, shadow colour at the bottom), not copies of MMD's bitmaps.
     */
    private val sharedToonShadow = intArrayOf(
        0xFFCCCCCC.toInt(), 0xFFE0CFCF.toInt(), 0xFFB3B3B3.toInt(), 0xFFF2D9CC.toInt(), 0xFFCCD6F0.toInt(),
        0xFFBFBFBF.toInt(), 0xFFE6E6E6.toInt(), 0xFFD9CCE6.toInt(), 0xFF999999.toInt(), 0xFFE6DCCC.toInt())

    fun sharedToon(index: Int): Int {
        val shadow = sharedToonShadow[index.coerceIn(0, 9)]
        val h = 32
        val b = Bitmap.createBitmap(1, h, Bitmap.Config.ARGB_8888)
        for (y in 0 until h) {
            val v = (y + 0.5f) / h
            val t = ((v - 0.42f) / 0.16f).coerceIn(0f, 1f)
            val s = t * t * (3 - 2 * t)
            fun ch(sh: Int) = (255 + ((sh and 0xFF) - 255) * s).toInt()
            b.setPixel(0, y, (0xFF shl 24) or (ch(shadow shr 16) shl 16) or (ch(shadow shr 8) shl 8) or ch(shadow))
        }
        return upload(DecodedTexture(b, false), clamp = true)
    }

    fun delete(ids: Collection<Int>) { if (ids.isNotEmpty()) GLES30.glDeleteTextures(ids.size, ids.toIntArray(), 0) }
}
