package com.kinetrace.mmd.format

import com.kinetrace.mmd.io.MmdFormatException
import com.kinetrace.mmd.model.MmdModel

object MmdLoader {
    fun loadModel(bytes: ByteArray): MmdModel = when {
        bytes.size >= 4 && String(bytes, 0, 4, Charsets.US_ASCII) == "PMX " -> PmxParser.parse(bytes)
        bytes.size >= 3 && String(bytes, 0, 3, Charsets.US_ASCII) == "Pmd" -> PmdParser.parse(bytes)
        else -> throw MmdFormatException("Formato de modelo não reconhecido (esperado PMX ou PMD)")
    }

    fun loadMotion(bytes: ByteArray): MmdMotion =
        if (bytes.size > 23 && String(bytes, 0, 23, Charsets.US_ASCII) == "Vocaloid Pose Data file") MmdMotion.fromPose(VpdParser.parse(bytes))
        else VmdParser.parse(bytes)
}
