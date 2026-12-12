package com.kinetrace.mmd

import org.junit.Assume
import java.io.File

/**
 * Third-party MMD test assets are not redistributed with the project. Tests that need them look in the
 * directory given by MMD_TEST_ASSETS and are skipped when it is absent.
 */
object TestAssets {
    val root: File? = System.getProperty("mmd.assets")?.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.isDirectory }

    fun file(rel: String): File {
        Assume.assumeTrue("MMD_TEST_ASSETS não definido", root != null)
        val f = File(root, rel)
        Assume.assumeTrue("asset ausente: $rel", f.isFile)
        return f
    }
}
