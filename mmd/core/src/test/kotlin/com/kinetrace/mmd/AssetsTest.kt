package com.kinetrace.mmd

import com.kinetrace.mmd.assets.ArchiveImport
import com.kinetrace.mmd.assets.ImageDecoders
import com.kinetrace.mmd.assets.PathResolver
import com.kinetrace.mmd.format.MmdLoader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class AssetsTest {
    @Test fun zipShiftJisNamesAndSlip() {
        val dir = Files.createTempDirectory("zip").toFile()
        val zip = File(dir, "m.zip")
        ZipOutputStream(zip.outputStream(), com.kinetrace.mmd.io.LeReader.SJIS).use { z ->
            z.putNextEntry(ZipEntry("モデル/テクスチャ/髪.png")); z.write(byteArrayOf(1, 2, 3)); z.closeEntry()
            z.putNextEntry(ZipEntry("../evil.txt")); z.write(byteArrayOf(9)); z.closeEntry()
        }
        val out = File(dir, "out")
        val files = ArchiveImport.extract(zip, out)
        assertEquals(1, files.size)
        assertTrue(File(out, "モデル/テクスチャ/髪.png").isFile)
        assertTrue(!File(dir, "evil.txt").exists())
        assertNull(ArchiveImport.safeTarget(out, "a/../../x"))
    }

    @Test fun rarTetoExtractsAndLoads() {
        val rar = TestAssets.file("archives/Kasane_Teto_SynthV.rar")
        val out = Files.createTempDirectory("rar").toFile()
        val files = ArchiveImport.extract(rar, out)
        val pmx = files.filter { it.name.endsWith(".pmx") }
        assertEquals(2, pmx.size)
        val tex = files.count { it.name.lowercase().endsWith(".png") }
        assertEquals(35, tex)
        val model = MmdLoader.loadModel(pmx.first { it.name.contains("TEX") }.readBytes())
        val resolver = PathResolver(pmx.first().parentFile)
        val missing = model.textures.filter { resolver.resolve(it) == null }
        println("textures ${model.textures.size}, unresolved: $missing")
        assertTrue(missing.isEmpty())
    }

    @Test fun resolverIgnoresCaseAndSeparators() {
        val dir = Files.createTempDirectory("res").toFile()
        File(dir, "Tex").mkdirs(); File(dir, "Tex/Body.PNG").writeBytes(byteArrayOf(1))
        val r = PathResolver(dir)
        assertNotNull(r.resolve("tex\\body.png"))
        assertNotNull(r.resolve("other\\Body.png")) // same file name elsewhere
        assertNull(r.resolve("none.png"))
    }

    @Test fun tgaAndDds() {
        // 2x2 uncompressed 24-bit TGA, bottom-up: blue, green / red, white
        val h = ByteArray(18); h[2] = 2; h[12] = 2; h[14] = 2; h[16] = 24
        val px = byteArrayOf(-1, 0, 0, 0, -1, 0, /* row 1 */ 0, 0, -1, -1, -1, -1)
        val img = ImageDecoders.decodeTga(h + px)
        assertEquals(0xFFFF0000.toInt(), img.pixels[0]); assertEquals(0xFFFFFFFF.toInt(), img.pixels[1])
        assertEquals(0xFF0000FF.toInt(), img.pixels[2]); assertEquals(0xFF00FF00.toInt(), img.pixels[3])
        // RLE: 4 red pixels in one packet
        val hr = h.copyOf(); hr[2] = 10
        val rle = ImageDecoders.decodeTga(hr + byteArrayOf(0x83.toByte(), 0, 0, -1))
        assertTrue(rle.pixels.all { it == 0xFFFF0000.toInt() })
        // DXT1 4x4 block, all colour 0 = pure red (565: 0xF800)
        val dds = ByteArray(128 + 8)
        "DDS ".forEachIndexed { i, c -> dds[i] = c.code.toByte() }
        dds[12] = 4; dds[16] = 4; dds[80] = 4; "DXT1".forEachIndexed { i, c -> dds[84 + i] = c.code.toByte() }
        dds[128] = 0x00; dds[129] = 0xF8.toByte(); dds[130] = 0; dds[131] = 0
        val d = ImageDecoders.decodeDds(dds)
        assertTrue(d.pixels.all { it == 0xFFFF0000.toInt() })
    }
}
