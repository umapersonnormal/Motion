package com.kinetrace.mmd.assets

import java.io.File
import java.text.Normalizer

/**
 * Finds files referenced by a model the way Windows would: backslashes, any letter case, either Unicode
 * normalisation form, and a fallback to the same file name anywhere under the model's folder.
 */
class PathResolver(private val root: File) {
    private val index: Map<String, File> by lazy {
        val m = HashMap<String, File>()
        root.walkTopDown().filter { it.isFile }.forEach { f ->
            val rel = f.relativeTo(root).path.replace(File.separatorChar, '/')
            m.putIfAbsent(key(rel), f)
        }
        m
    }
    private val byName: Map<String, File> by lazy {
        val m = HashMap<String, File>()
        root.walkTopDown().filter { it.isFile }.forEach { m.putIfAbsent(key(it.name), it) }
        m
    }

    private fun key(s: String) = Normalizer.normalize(s, Normalizer.Form.NFC).lowercase()

    /** [path] relative to [base] (a directory under root). */
    fun resolve(path: String, base: File = root): File? {
        if (path.isBlank()) return null
        val p = path.trim().replace('\\', '/').removePrefix("./")
        val direct = File(base, p)
        if (direct.isFile) return direct
        val rel = runCatching { File(base, p).canonicalFile.relativeTo(root.canonicalFile).path.replace(File.separatorChar, '/') }.getOrNull()
        if (rel != null && !rel.startsWith("..")) index[key(rel)]?.let { return it }
        return byName[key(p.substringAfterLast('/'))]
    }
}
