package com.kinetrace.mmd.format

import com.kinetrace.mmd.io.MmdFormatException
import com.kinetrace.mmd.model.MmdModel

object MmdLoader {
    fun loadModel(bytes: ByteArray): MmdModel = when {
        bytes.size >= 4 && String(bytes, 0, 4, Charsets.US_ASCII) == "PMX " -> PmxParser.parse(bytes)
        bytes.size >= 3 && String(bytes, 0, 3, Charsets.US_ASCII) == "Pmd" -> PmdParser.parse(bytes)
        else -> throw MmdFormatException("Formato de modelo não reconhecido (esperado PMX ou PMD)")
    }

    /** Name and comment from the header only (fast listing). */
    fun peekModel(head: ByteArray): Pair<String, String>? = runCatching {
        val r = com.kinetrace.mmd.io.LeReader(head)
        when {
            head.size >= 4 && String(head, 0, 4, Charsets.US_ASCII) == "PMX " -> {
                r.skip(4); r.float()
                val g = r.bytes(r.ubyte())
                val cs = if (g[0].toInt() == 0) Charsets.UTF_16LE else Charsets.UTF_8
                fun text(): String { val n = r.int(); require(n in 0..65536); return String(r.bytes(n), cs) }
                val name = text(); text(); val comment = text()
                name to comment
            }
            head.size >= 283 && String(head, 0, 3, Charsets.US_ASCII) == "Pmd" -> { r.skip(7); r.fixedString(20) to r.fixedString(256) }
            else -> null
        }
    }.getOrNull()

    fun loadMotion(bytes: ByteArray): MmdMotion =
        if (bytes.size > 23 && String(bytes, 0, 23, Charsets.US_ASCII) == "Vocaloid Pose Data file") MmdMotion.fromPose(VpdParser.parse(bytes))
        else VmdParser.parse(bytes)
}
