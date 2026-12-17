package com.kinetrace.mocap

import android.content.Context
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File

object TestAssets {
    val target: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val testCtx: Context get() = InstrumentationRegistry.getInstrumentation().context

    /** Copies an androidTest asset into the app's files dir and returns a file:// Uri. */
    fun video(name: String): Uri {
        val dir = File(target.filesDir, "videos").apply { mkdirs() }
        val f = File(dir, name.substringAfterLast('/'))
        testCtx.assets.open(name).use { input -> f.outputStream().use { input.copyTo(it) } }
        return Uri.fromFile(f)
    }

    /** True when an optional (locally provided, not committed) asset exists. */
    fun has(name: String): Boolean = runCatching { testCtx.assets.open(name).close() }.isSuccess
}
