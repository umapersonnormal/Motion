package com.kinetrace.stage.data

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.kinetrace.mmd.assets.ArchiveImport
import com.kinetrace.mmd.format.MmdLoader
import com.kinetrace.mmd.format.VmdParser
import java.io.File
import java.io.IOException
import java.util.UUID

enum class ItemKind { MODEL, MOTION, POSE, CAMERA, AUDIO }

data class LibraryItem(val kind: ItemKind, val file: File, val title: String, val subtitle: String, val packageDir: File)

/**
 * The app's private library (no storage permission needed): every import is copied into its own package folder
 * under files/library, so models keep their textures next to them exactly as in the original folder or archive.
 */
class Library(context: Context) {
    private val resolver: ContentResolver = context.contentResolver
    val root = File(context.filesDir, "library").apply { mkdirs() }
    private val cache = context.cacheDir

    companion object {
        val MODEL_EXT = setOf("pmx", "pmd")
        val MOTION_EXT = setOf("vmd", "vpd")
        val AUDIO_EXT = setOf("mp3", "wav", "ogg", "m4a", "aac", "flac")
        val ARCHIVE_EXT = setOf("zip", "rar")
    }

    private fun newPackage(kind: String) = File(File(root, kind), UUID.randomUUID().toString()).apply { mkdirs() }

    fun displayName(uri: Uri): String =
        runCatching { resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } }.getOrNull()
            ?: uri.lastPathSegment?.substringAfterLast('/') ?: "arquivo"

    private fun safeName(n: String) = n.replace(Regex("[\\\\/:*?\"<>|\\u0000]"), "_").take(120).ifBlank { "arquivo" }

    /** Imports one picked file; returns a human-readable summary. */
    fun importFile(uri: Uri, progress: (String) -> Unit): String {
        val name = safeName(displayName(uri))
        val ext = name.substringAfterLast('.', "").lowercase()
        val head = ByteArray(8)
        val n = resolver.openInputStream(uri)?.use { it.read(head) } ?: throw IOException("Não foi possível abrir $name")
        val kind = ArchiveImport.detect(head.copyOf(maxOf(n, 0)))
        return when {
            kind != ArchiveImport.Kind.NONE || ext in ARCHIVE_EXT -> {
                val tmp = File(cache, "import-" + UUID.randomUUID())
                try {
                    progress("Copiando $name")
                    copy(uri, tmp)
                    val pkg = newPackage("packages")
                    try {
                        val files = ArchiveImport.extract(tmp, pkg) { progress("Extraindo $it") }
                        val models = files.count { it.extension.lowercase() in MODEL_EXT }
                        val motions = files.count { it.extension.lowercase() in MOTION_EXT }
                        val audio = files.count { it.extension.lowercase() in AUDIO_EXT }
                        if (models + motions + audio == 0) { pkg.deleteRecursively(); throw IOException("$name não contém modelos (.pmx/.pmd), movimentos (.vmd/.vpd) nem áudio") }
                        File(pkg, ".source").writeText(name)
                        "$name: $models modelo(s), $motions movimento(s)/pose(s), $audio áudio(s)"
                    } catch (e: Exception) { pkg.deleteRecursively(); throw e }
                } finally { tmp.delete() }
            }
            ext in MODEL_EXT -> {
                val pkg = newPackage("packages"); copy(uri, File(pkg, name)); File(pkg, ".source").writeText(name)
                "$name importado. Se as texturas faltarem, importe a pasta inteira do modelo ou o ZIP/RAR."
            }
            ext in MOTION_EXT -> { val pkg = newPackage("motions"); copy(uri, File(pkg, name)); "$name importado" }
            ext in AUDIO_EXT -> { val pkg = newPackage("audio"); copy(uri, File(pkg, name)); "$name importado" }
            else -> throw IOException("$name: tipo não suportado (use PMX, PMD, VMD, VPD, ZIP, RAR ou áudio)")
        }
    }

    /** Copies a whole folder picked with the system folder picker (model folder with its textures). */
    fun importTree(tree: Uri, progress: (String) -> Unit): String {
        val docId = DocumentsContract.getTreeDocumentId(tree)
        val name = safeName(runCatching { queryName(tree, docId) }.getOrNull() ?: "pasta")
        val pkg = newPackage("packages")
        val dest = File(pkg, name)
        var total = 0L; var count = 0
        fun walk(id: String, dir: File, depth: Int) {
            if (depth > 12) return
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
            resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_SIZE), null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val cid = c.getString(0); val cname = safeName(c.getString(1) ?: continue); val mime = c.getString(2)
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) { walk(cid, File(dir, cname), depth + 1); continue }
                    total += c.getLong(3)
                    if (total > ArchiveImport.DEFAULT_MAX_BYTES) throw IOException("Pasta grande demais")
                    if (++count > 20_000) throw IOException("Pasta com arquivos demais")
                    dir.mkdirs()
                    progress("Copiando $cname")
                    copy(DocumentsContract.buildDocumentUriUsingTree(tree, cid), File(dir, cname))
                }
            }
        }
        try {
            walk(docId, dest, 0)
            val all = dest.walkTopDown().filter { it.isFile }.toList()
            val models = all.count { it.extension.lowercase() in MODEL_EXT }
            val motions = all.count { it.extension.lowercase() in MOTION_EXT }
            if (models + motions == 0) throw IOException("A pasta $name não contém .pmx, .pmd, .vmd nem .vpd")
            File(pkg, ".source").writeText(name)
            return "$name: $models modelo(s), $motions movimento(s)/pose(s), ${all.size} arquivo(s) copiados"
        } catch (e: Exception) { pkg.deleteRecursively(); throw e }
    }

    private fun queryName(tree: Uri, docId: String): String? =
        resolver.query(DocumentsContract.buildDocumentUriUsingTree(tree, docId), arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }

    private fun copy(uri: Uri, to: File) {
        to.parentFile?.mkdirs()
        (resolver.openInputStream(uri) ?: throw IOException("Não foi possível ler o arquivo")).use { i -> to.outputStream().use { o -> i.copyTo(o, 64 * 1024) } }
    }

    /** Everything in the library, models first. */
    fun list(): List<LibraryItem> {
        val out = ArrayList<LibraryItem>()
        val pkgs = (File(root, "packages").listFiles() ?: emptyArray()) + (File(root, "motions").listFiles() ?: emptyArray()) + (File(root, "audio").listFiles() ?: emptyArray())
        for (pkg in pkgs.sortedByDescending { it.lastModified() }) {
            val source = File(pkg, ".source").takeIf { it.isFile }?.readText()
            for (f in pkg.walkTopDown().filter { it.isFile && !it.name.startsWith(".") }) {
                val ext = f.extension.lowercase()
                val rel = f.relativeTo(pkg).parent?.let { "$it/" } ?: ""
                when (ext) {
                    in MODEL_EXT -> {
                        val info = runCatching { f.inputStream().use { s -> val b = ByteArray(64 * 1024); val n = s.read(b); MmdLoader.peekModel(b.copyOf(maxOf(n, 0))) } }.getOrNull()
                        val title = info?.first?.takeIf { it.isNotBlank() } ?: f.nameWithoutExtension
                        out.add(LibraryItem(ItemKind.MODEL, f, title, listOfNotNull(source, "$rel${f.name}").joinToString(" · "), pkg))
                    }
                    "vmd" -> {
                        val m = runCatching { VmdParser.parse(f.readBytes()) }.getOrNull()
                        val kind = if (m != null && !m.hasModelMotion && (m.camera.isNotEmpty() || m.light.isNotEmpty())) ItemKind.CAMERA else ItemKind.MOTION
                        val sub = if (m == null) "arquivo inválido" else if (kind == ItemKind.CAMERA) "câmera/luz · ${m.camera.size} chaves · ${m.maxFrame} quadros"
                            else "${m.bones.size} ossos · ${m.morphs.size} expressões · ${m.maxFrame} quadros" + (if (m.camera.isNotEmpty()) " · inclui câmera" else "")
                        out.add(LibraryItem(kind, f, f.nameWithoutExtension, sub, pkg))
                    }
                    "vpd" -> out.add(LibraryItem(ItemKind.POSE, f, f.nameWithoutExtension, "pose estática", pkg))
                    in AUDIO_EXT -> out.add(LibraryItem(ItemKind.AUDIO, f, f.nameWithoutExtension, ext.uppercase(), pkg))
                }
            }
        }
        return out.sortedBy { it.kind.ordinal }
    }

    /** Removes the whole package the item came from (a folder/archive may hold several items). */
    fun delete(item: LibraryItem) { if (item.packageDir.canonicalPath.startsWith(root.canonicalPath)) item.packageDir.deleteRecursively() }

    fun packageItems(item: LibraryItem, all: List<LibraryItem>) = all.count { it.packageDir == item.packageDir }
}
