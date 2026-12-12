package com.kinetrace.core.export

import com.kinetrace.core.motion.MotionClip
import java.io.OutputStream
import java.io.OutputStreamWriter

enum class ExportFormat(val extension: String, val mimeType: String, val label: String) {
    BVH("bvh", "application/octet-stream", "BVH (Blender, MotionBuilder, Unity, Unreal)"),
    GLB("glb", "model/gltf-binary", "GLB / glTF 2.0 com animação"),
    FBX("fbx", "application/octet-stream", "FBX 7.4 binário (esqueleto + manequim + animação)"),
    CSV("csv", "text/csv", "CSV (coordenadas das articulações)"),
    JSON("json", "application/json", "JSON (dados completos do esqueleto)"),
    VMD("vmd", "application/octet-stream", "VMD (MikuMikuDance / modelos MMD)")
}

/** Single entry point used by the app and tests to export a clip in any supported format. */
object ExportEngine {
    /**
     * @param bvhUnitScale metres -> BVH units (100 = centimetres, 1 = metres)
     */
    fun export(clip: MotionClip, format: ExportFormat, out: OutputStream, glbIncludeMesh: Boolean = true, bvhUnitScale: Double = 100.0) {
        when (format) {
            ExportFormat.BVH -> OutputStreamWriter(out, Charsets.UTF_8).let { BvhExporter.write(clip, it, BvhExporter.Options(unitScale = bvhUnitScale)); it.flush() }
            ExportFormat.GLB -> GltfExporter.writeGlb(clip, out, GltfExporter.Options(includeMesh = glbIncludeMesh))
            ExportFormat.FBX -> FbxExporter.write(clip, out, includeMesh = glbIncludeMesh)
            ExportFormat.CSV -> OutputStreamWriter(out, Charsets.UTF_8).let { CsvExporter.write(clip, it); it.flush() }
            ExportFormat.JSON -> OutputStreamWriter(out, Charsets.UTF_8).let { JsonExporter.write(clip, it); it.flush() }
            ExportFormat.VMD -> VmdExporter.write(clip, out)
        }
    }
}
