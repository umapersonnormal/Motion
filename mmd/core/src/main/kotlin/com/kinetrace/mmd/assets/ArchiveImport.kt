package com.kinetrace.mmd.assets

import com.github.junrar.Archive
import com.github.junrar.exception.UnsupportedRarV5Exception
import com.kinetrace.mmd.io.LeReader
import com.kinetrace.mmd.io.MmdFormatException
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipFile

/**
 * Unpacks the archives MMD models are distributed in (ZIP with Shift-JIS names, RAR4) into a directory,
 * refusing paths that escape it and archives that expand beyond [maxBytes].
 */
object ArchiveImport {
    const val DEFAULT_MAX_BYTES = 2L * 1024 * 1024 * 1024
    private const val MAX_FILES = 20_000

    enum class Kind { ZIP, RAR, NONE }

    fun detect(head: ByteArray): Kind = when {
        head.size >= 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() && head[2].toInt() == 3 && head[3].toInt() == 4 -> Kind.ZIP
        head.size >= 7 && String(head, 0, 4, Charsets.ISO_8859_1) == "Rar!" -> Kind.RAR
        else -> Kind.NONE
    }

    fun detect(f: File): Kind = f.inputStream().use { val b = ByteArray(8); val n = it.read(b); detect(b.copyOf(maxOf(n, 0))) }

    /** Extracts [archive] into [dest]; returns the extracted files. */
    fun extract(archive: File, dest: File, maxBytes: Long = DEFAULT_MAX_BYTES, progress: (String) -> Unit = {}): List<File> =
        when (detect(archive)) {
            Kind.ZIP -> unzip(archive, dest, maxBytes, progress)
            Kind.RAR -> unrar(archive, dest, maxBytes, progress)
            Kind.NONE -> throw MmdFormatException("O arquivo não é ZIP nem RAR")
        }

    /** Resolves an archive entry name inside [dest], or null if it would escape it. */
    fun safeTarget(dest: File, name: String): File? {
        val clean = name.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
        if (clean.isEmpty() || clean.any { it == ".." }) return null
        val f = File(dest, clean.joinToString(File.separator))
        val root = dest.canonicalFile
        return if (f.canonicalFile.path.startsWith(root.path + File.separator)) f else null
    }

    private class Budget(val max: Long) {
        var used = 0L; var files = 0
        fun add(n: Long) { used += n; if (used > max) throw IOException("Arquivo compactado grande demais (mais de ${max / (1024 * 1024)} MB descompactados)") }
        fun file() { if (++files > MAX_FILES) throw IOException("Arquivo compactado com arquivos demais") }
    }

    private fun limited(out: OutputStream, b: Budget) = object : FilterOutputStream(out) {
        override fun write(b0: Int) { b.add(1); out.write(b0) }
        override fun write(buf: ByteArray, off: Int, len: Int) { b.add(len.toLong()); out.write(buf, off, len) }
    }

    private fun unzip(zip: File, dest: File, maxBytes: Long, progress: (String) -> Unit): List<File> {
        val out = ArrayList<File>(); val budget = Budget(maxBytes)
        // entries without the UTF-8 flag are decoded as Shift-JIS (MS932), as written by Japanese Windows
        ZipFile(zip, LeReader.SJIS).use { z ->
            for (e in z.entries()) {
                if (e.isDirectory) continue
                val t = safeTarget(dest, e.name) ?: continue
                budget.file(); progress(e.name)
                t.parentFile?.mkdirs()
                z.getInputStream(e).use { inp -> t.outputStream().use { o -> copy(inp, limited(o, budget)) } }
                out.add(t)
            }
        }
        return out
    }

    private fun unrar(rar: File, dest: File, maxBytes: Long, progress: (String) -> Unit): List<File> {
        val out = ArrayList<File>(); val budget = Budget(maxBytes)
        try {
            Archive(rar).use { a ->
                if (a.isEncrypted) throw IOException("RAR protegido por senha não é suportado")
                for (h in a.fileHeaders) {
                    if (h.isDirectory) continue
                    if (h.isEncrypted) throw IOException("RAR protegido por senha não é suportado")
                    val name = h.fileName
                    val t = safeTarget(dest, name) ?: continue
                    budget.file(); progress(name)
                    t.parentFile?.mkdirs()
                    t.outputStream().use { o -> a.extractFile(h, limited(o, budget)) }
                    out.add(t)
                }
            }
        } catch (e: UnsupportedRarV5Exception) {
            throw IOException("RAR versão 5 não é suportado: recompacte como ZIP ou extraia e importe a pasta")
        }
        return out
    }

    private fun copy(i: InputStream, o: OutputStream) { val buf = ByteArray(64 * 1024); while (true) { val n = i.read(buf); if (n < 0) break; o.write(buf, 0, n) } }
}
