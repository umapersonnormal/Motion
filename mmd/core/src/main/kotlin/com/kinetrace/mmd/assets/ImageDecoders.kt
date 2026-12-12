package com.kinetrace.mmd.assets

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Decoded image: ARGB pixels, row 0 at the top. */
class ArgbImage(val width: Int, val height: Int, val pixels: IntArray)

/**
 * Decoders for the texture formats MMD models use that Android's BitmapFactory cannot read:
 * Targa (uncompressed / RLE, 8/16/24/32-bit) and DirectDraw Surface (DXT1/DXT3/DXT5, uncompressed 24/32-bit).
 */
object ImageDecoders {
    fun isTga(name: String) = name.lowercase().endsWith(".tga")
    fun isDds(b: ByteArray) = b.size > 128 && b[0] == 'D'.code.toByte() && b[1] == 'D'.code.toByte() && b[2] == 'S'.code.toByte() && b[3] == ' '.code.toByte()

    fun decodeTga(b: ByteArray): ArgbImage {
        val buf = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        val idLen = b[0].toInt() and 0xFF
        val cmapType = b[1].toInt() and 0xFF
        val type = b[2].toInt() and 0xFF
        val cmapStart = buf.getShort(3).toInt() and 0xFFFF
        val cmapLen = buf.getShort(5).toInt() and 0xFFFF
        val cmapBits = b[7].toInt() and 0xFF
        val w = buf.getShort(12).toInt() and 0xFFFF
        val h = buf.getShort(14).toInt() and 0xFFFF
        val bpp = b[16].toInt() and 0xFF
        val desc = b[17].toInt() and 0xFF
        require(w in 1..16384 && h in 1..16384) { "TGA inválido" }
        var p = 18 + idLen
        val cmap = if (cmapType == 1) IntArray(cmapLen) { i ->
            val c = readPixel(b, p + i * ((cmapBits + 7) / 8), cmapBits); c
        }.also { p += cmapLen * ((cmapBits + 7) / 8) } else null
        val rle = type in 9..11
        val base = if (rle) type - 8 else type
        val bytesPer = (bpp + 7) / 8
        val out = IntArray(w * h)
        var i = 0
        fun px(at: Int): Int {
            val v = if (base == 1 && cmap != null) cmap.getOrElse(readIndex(b, at, bytesPer) - cmapStart) { 0 }
            else if (base == 3) { val g = b[at].toInt() and 0xFF; (0xFF shl 24) or (g shl 16) or (g shl 8) or g }
            else readPixel(b, at, bpp)
            return v
        }
        while (i < out.size && p < b.size) {
            if (rle) {
                val hdr = b[p++].toInt() and 0xFF
                val n = (hdr and 0x7F) + 1
                if (hdr and 0x80 != 0) { val c = px(p); p += bytesPer; repeat(n) { if (i < out.size) out[i++] = c } }
                else repeat(n) { if (i < out.size && p + bytesPer <= b.size) { out[i++] = px(p); p += bytesPer } }
            } else {
                if (p + bytesPer > b.size) break
                out[i++] = px(p); p += bytesPer
            }
        }
        // TGA rows are bottom-up unless the origin bit is set
        val topDown = desc and 0x20 != 0
        val rightToLeft = desc and 0x10 != 0
        val res = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val sy = if (topDown) y else h - 1 - y
            val sx = if (rightToLeft) w - 1 - x else x
            res[y * w + x] = out[sy * w + sx]
        }
        val alphaBits = desc and 0x0F
        if (bpp == 32 && alphaBits == 0 && res.all { it ushr 24 == 0 }) for (k in res.indices) res[k] = res[k] or (0xFF shl 24)
        return ArgbImage(w, h, res)
    }

    private fun readIndex(b: ByteArray, at: Int, n: Int) = if (n == 1) b[at].toInt() and 0xFF else (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)

    private fun readPixel(b: ByteArray, at: Int, bits: Int): Int = when (bits) {
        32 -> ((b[at + 3].toInt() and 0xFF) shl 24) or ((b[at + 2].toInt() and 0xFF) shl 16) or ((b[at + 1].toInt() and 0xFF) shl 8) or (b[at].toInt() and 0xFF)
        24 -> (0xFF shl 24) or ((b[at + 2].toInt() and 0xFF) shl 16) or ((b[at + 1].toInt() and 0xFF) shl 8) or (b[at].toInt() and 0xFF)
        15, 16 -> {
            val v = (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)
            val r = (v shr 10) and 31; val g = (v shr 5) and 31; val bl = v and 31
            ((if (bits == 16 && v and 0x8000 == 0) 0 else 0xFF) shl 24) or ((r * 255 / 31) shl 16) or ((g * 255 / 31) shl 8) or (bl * 255 / 31)
        }
        8 -> { val g = b[at].toInt() and 0xFF; (0xFF shl 24) or (g shl 16) or (g shl 8) or g }
        else -> throw IllegalArgumentException("TGA de $bits bits não suportado")
    }

    fun decodeDds(b: ByteArray): ArgbImage {
        val buf = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        val h = buf.getInt(12); val w = buf.getInt(16)
        require(w in 1..16384 && h in 1..16384) { "DDS inválido" }
        val pfFlags = buf.getInt(80); val fourCC = buf.getInt(84)
        val rgbBits = buf.getInt(88)
        val rMask = buf.getInt(92); val gMask = buf.getInt(96); val bMask = buf.getInt(100); val aMask = buf.getInt(104)
        val out = IntArray(w * h)
        var p = 128
        fun cc(s: String) = s[0].code or (s[1].code shl 8) or (s[2].code shl 16) or (s[3].code shl 24)
        if (pfFlags and 0x4 != 0) {
            val kind = when (fourCC) { cc("DXT1") -> 1; cc("DXT2"), cc("DXT3") -> 3; cc("DXT4"), cc("DXT5") -> 5; else -> throw IllegalArgumentException("DDS não suportado") }
            for (by in 0 until (h + 3) / 4) for (bx in 0 until (w + 3) / 4) {
                val alpha = IntArray(16) { 255 }
                if (kind == 3) { for (k in 0 until 16) { val v = (b[p + k / 2].toInt() shr ((k and 1) * 4)) and 0xF; alpha[k] = v * 17 }; p += 8 }
                else if (kind == 5) {
                    val a0 = b[p].toInt() and 0xFF; val a1 = b[p + 1].toInt() and 0xFF
                    var bits = 0L; for (k in 0 until 6) bits = bits or ((b[p + 2 + k].toLong() and 0xFF) shl (8 * k))
                    for (k in 0 until 16) {
                        val c = ((bits shr (3 * k)) and 7).toInt()
                        alpha[k] = when {
                            c == 0 -> a0; c == 1 -> a1
                            a0 > a1 -> ((8 - c) * a0 + (c - 1) * a1) / 7
                            c == 6 -> 0; c == 7 -> 255
                            else -> ((6 - c) * a0 + (c - 1) * a1) / 5
                        }
                    }
                    p += 8
                }
                val c0 = (b[p].toInt() and 0xFF) or ((b[p + 1].toInt() and 0xFF) shl 8)
                val c1 = (b[p + 2].toInt() and 0xFF) or ((b[p + 3].toInt() and 0xFF) shl 8)
                val idx = buf.getInt(p + 4); p += 8
                fun rgb(c: Int) = intArrayOf(((c shr 11) and 31) * 255 / 31, ((c shr 5) and 63) * 255 / 63, (c and 31) * 255 / 31)
                val a = rgb(c0); val bb = rgb(c1)
                val pal = Array(4) { IntArray(4) }
                pal[0] = intArrayOf(a[0], a[1], a[2], 255); pal[1] = intArrayOf(bb[0], bb[1], bb[2], 255)
                if (kind != 1 || c0 > c1) {
                    pal[2] = IntArray(3) { (2 * a[it] + bb[it]) / 3 } + 255; pal[3] = IntArray(3) { (a[it] + 2 * bb[it]) / 3 } + 255
                } else { pal[2] = IntArray(3) { (a[it] + bb[it]) / 2 } + 255; pal[3] = intArrayOf(0, 0, 0, 0) }
                for (k in 0 until 16) {
                    val x = bx * 4 + (k and 3); val y = by * 4 + (k shr 2)
                    if (x >= w || y >= h) continue
                    val c = pal[(idx ushr (2 * k)) and 3]
                    val al = if (kind == 1) c[3] else alpha[k]
                    out[y * w + x] = (al shl 24) or (c[0] shl 16) or (c[1] shl 8) or c[2]
                }
            }
        } else if (pfFlags and 0x40 != 0 && (rgbBits == 32 || rgbBits == 24)) {
            val bytes = rgbBits / 8
            fun ch(v: Int, m: Int): Int { if (m == 0) return -1; val s = Integer.numberOfTrailingZeros(m); val bits = Integer.bitCount(m); return ((v and m) ushr s) * 255 / ((1 shl bits) - 1) }
            for (i in 0 until w * h) {
                var v = 0; for (k in 0 until bytes) v = v or ((b[p + k].toInt() and 0xFF) shl (8 * k)); p += bytes
                val al = if (pfFlags and 0x1 != 0) ch(v, aMask) else 255
                out[i] = (al shl 24) or (ch(v, rMask) shl 16) or (ch(v, gMask) shl 8) or ch(v, bMask)
            }
        } else throw IllegalArgumentException("DDS não suportado")
        return ArgbImage(w, h, out)
    }
}
