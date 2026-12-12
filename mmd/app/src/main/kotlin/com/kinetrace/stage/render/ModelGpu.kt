package com.kinetrace.stage.render

import android.opengl.GLES30
import com.kinetrace.mmd.anim.MmdRuntime
import com.kinetrace.mmd.model.MmdModel
import com.kinetrace.mmd.model.SphereMode
import java.nio.FloatBuffer

/** GPU resources of one model (GL thread only). */
class ModelGpu(val model: MmdModel, private val sharedToons: IntArray, private val white: Int) {
    private val vao = Gl.genVao()
    private val posVbo = Gl.genBuffer()
    private val uvVbo = Gl.genBuffer()
    private val staticVbos = IntArray(7) { Gl.genBuffer() }
    private val ibo = Gl.genBuffer()
    private val boneTex = Gl.genTexture()
    private val boneData = FloatArray(model.bones.size.coerceAtLeast(1) * 16)
    private val boneBuf: FloatBuffer = Gl.floats(boneData)
    private var uploadedGeometry = -1
    private val posBuf: FloatBuffer = Gl.floats(model.positions)
    private val uvBuf: FloatBuffer = Gl.floats(model.uvs)

    /** GL texture per model texture index (missing files become white, as in MMD). */
    val texIds: IntArray
    val texHasAlpha: BooleanArray
    private val ownTextures = ArrayList<Int>()
    val vertexCount = model.vertexCount

    init {
        val n = model.vertexCount
        GLES30.glBindVertexArray(vao)
        fun attr(vbo: Int, loc: Int, size: Int, data: FloatArray, usage: Int = GLES30.GL_STATIC_DRAW) {
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, data.size * 4, Gl.floats(data), usage)
            GLES30.glEnableVertexAttribArray(loc)
            GLES30.glVertexAttribPointer(loc, size, GLES30.GL_FLOAT, false, 0, 0)
        }
        attr(posVbo, 0, 3, model.positions, GLES30.GL_DYNAMIC_DRAW)
        attr(staticVbos[0], 1, 3, model.normals)
        attr(uvVbo, 2, 2, model.uvs, GLES30.GL_DYNAMIC_DRAW)
        // bone indices as integers (unused slots point at bone 0 with weight 0)
        val bi = IntArray(n * 4) { model.boneIndices[it].coerceIn(0, maxOf(0, model.bones.size - 1)) }
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, staticVbos[1])
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, bi.size * 4, Gl.ints(bi), GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(3)
        GLES30.glVertexAttribIPointer(3, 4, GLES30.GL_INT, 0, 0)
        val bw = FloatArray(n * 4) { i -> if (model.boneIndices[i] >= 0) model.boneWeights[i] else 0f }
        attr(staticVbos[2], 4, 4, bw)
        val info = FloatArray(n * 4)
        for (v in 0 until n) { info[v * 4] = model.deformTypes[v].toFloat(); info[v * 4 + 1] = model.edgeScale[v] }
        attr(staticVbos[3], 5, 4, info)
        val sdef = model.sdef ?: FloatArray(n * 9)
        val c = FloatArray(n * 3); val r0 = FloatArray(n * 3); val r1 = FloatArray(n * 3)
        for (v in 0 until n) for (k in 0..2) { c[v * 3 + k] = sdef[v * 9 + k]; r0[v * 3 + k] = sdef[v * 9 + 3 + k]; r1[v * 3 + k] = sdef[v * 9 + 6 + k] }
        attr(staticVbos[4], 6, 3, c); attr(staticVbos[5], 7, 3, r0); attr(staticVbos[6], 8, 3, r1)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ibo)
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, model.indices.size * 4, Gl.ints(model.indices), GLES30.GL_STATIC_DRAW)
        GLES30.glBindVertexArray(0)

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, boneTex)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA32F, 4, model.bones.size.coerceAtLeast(1), 0, GLES30.GL_RGBA, GLES30.GL_FLOAT, null)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)

        texIds = IntArray(model.textures.size) { white }
        texHasAlpha = BooleanArray(model.textures.size)
    }

    /** Textures arrive one by one from the loader (keeps memory low); until then the slot is white. */
    fun setTexture(i: Int, t: DecodedTexture) {
        if (i !in texIds.indices) { t.bitmap.recycle(); return }
        texHasAlpha[i] = t.hasAlpha
        val clampMode = model.materials.any { (it.sphereTexture == i) || (!it.sharedToon && it.toon == i) }
        val id = Textures.upload(t, clamp = clampMode)
        if (texIds[i] != white) { Textures.delete(listOf(texIds[i])); ownTextures.remove(texIds[i]) }
        texIds[i] = id; ownTextures.add(id)
    }

    /** Uploads the posed skeleton, and vertices/UVs changed by morphs. */
    fun update(rt: MmdRuntime) {
        if (model.bones.isNotEmpty()) {
            rt.writeSkinning(boneData)
            boneBuf.position(0); boneBuf.put(boneData); boneBuf.position(0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, boneTex)
            GLES30.glTexSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, 4, model.bones.size, GLES30.GL_RGBA, GLES30.GL_FLOAT, boneBuf)
        }
        if (rt.geometryVersion != uploadedGeometry) {
            uploadedGeometry = rt.geometryVersion
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, posVbo)
            posBuf.position(0); posBuf.put(rt.positions); posBuf.position(0)
            GLES30.glBufferSubData(GLES30.GL_ARRAY_BUFFER, 0, rt.positions.size * 4, posBuf)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, uvVbo)
            uvBuf.position(0); uvBuf.put(rt.uvs); uvBuf.position(0)
            GLES30.glBufferSubData(GLES30.GL_ARRAY_BUFFER, 0, rt.uvs.size * 4, uvBuf)
        }
    }

    fun bind(boneUnit: Int) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + boneUnit)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, boneTex)
        GLES30.glBindVertexArray(vao)
    }

    fun drawRange(first: Int, count: Int) = GLES30.glDrawElements(GLES30.GL_TRIANGLES, count, GLES30.GL_UNSIGNED_INT, first * 4)

    fun texture(i: Int) = if (i in texIds.indices) texIds[i] else white
    fun toonTexture(materialIndex: Int): Int? {
        val m = model.materials[materialIndex]
        return when {
            m.sharedToon -> sharedToons[m.toon.coerceIn(0, 9)]
            m.toon in texIds.indices -> texIds[m.toon]
            else -> null
        }
    }
    fun sphereMode(materialIndex: Int): Int {
        val m = model.materials[materialIndex]
        if (m.sphereTexture !in texIds.indices) return 0
        return when (m.sphereMode) { SphereMode.MULTIPLY -> 1; SphereMode.ADD -> 2; else -> 0 }
    }

    fun release() {
        GLES30.glDeleteVertexArrays(1, intArrayOf(vao), 0)
        GLES30.glDeleteBuffers(3, intArrayOf(posVbo, uvVbo, ibo), 0)
        GLES30.glDeleteBuffers(staticVbos.size, staticVbos, 0)
        GLES30.glDeleteTextures(1, intArrayOf(boneTex), 0)
        Textures.delete(ownTextures)
    }
}
