package com.kinetrace.mmd.io

import com.kinetrace.core.math.Vec3
import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset

class MmdFormatException(msg: String) : Exception(msg)

/** Little-endian binary reader for MMD files (PMX/PMD/VMD). */
class LeReader(bytes: ByteArray) {
    private val b: ByteBuffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    val remaining get() = b.remaining()
    val position get() = b.position()

    fun byte(): Int = b.get().toInt()
    fun ubyte(): Int = b.get().toInt() and 0xFF
    fun short(): Int = b.short.toInt()
    fun ushort(): Int = b.short.toInt() and 0xFFFF
    fun int(): Int = b.int
    fun uint(): Long = b.int.toLong() and 0xFFFFFFFFL
    fun float(): Float = b.float
    fun bytes(n: Int): ByteArray { if (n < 0 || n > b.remaining()) throw MmdFormatException("corrupt length $n"); return ByteArray(n).also { b.get(it) } }
    fun skip(n: Int) { b.position(b.position() + n) }
    fun vec3(): Vec3 = Vec3(float().toDouble(), float().toDouble(), float().toDouble())
    fun floats(n: Int): FloatArray = FloatArray(n) { float() }

    /** Fixed-size, NUL-terminated string (PMD/VMD), Shift-JIS by default. */
    fun fixedString(n: Int, cs: Charset = SJIS): String {
        val raw = bytes(n)
        var end = raw.indexOf(0)
        if (end < 0) end = n
        return String(raw, 0, end, cs).trim()
    }

    /** Signed index of 1/2/4 bytes (-1 = none). */
    fun index(size: Int): Int = when (size) { 1 -> byte(); 2 -> short(); 4 -> int(); else -> throw MmdFormatException("bad index size $size") }
    /** Unsigned vertex index of 1/2/4 bytes. */
    fun uindex(size: Int): Int = when (size) { 1 -> ubyte(); 2 -> ushort(); 4 -> int(); else -> throw MmdFormatException("bad index size $size") }

    fun count(): Int { val c = int(); if (c < 0 || c > 50_000_000) throw MmdFormatException("corrupt count $c"); return c }

    companion object {
        /**
         * The name as it reads back from a VMD field of [n] bytes: VMD stores bone/morph names
         * truncated to 15 bytes, so long model names are matched in their truncated form.
         */
        fun vmdKey(name: String, n: Int): String {
            val b = name.toByteArray(SJIS)
            if (b.size <= n) return name
            return LeReader(b.copyOf(n)).fixedString(n)
        }

        val SJIS: Charset = try { Charset.forName("windows-31j") } catch (e: Exception) { Charset.forName("Shift_JIS") }
    }
}

/** Runs [block] and converts buffer overruns into a readable format error. */
inline fun <T> parsing(what: String, block: () -> T): T = try { block() } catch (e: BufferUnderflowException) {
    throw MmdFormatException("Arquivo $what incompleto ou corrompido")
} catch (e: IndexOutOfBoundsException) {
    throw MmdFormatException("Arquivo $what corrompido: ${e.message}")
}
