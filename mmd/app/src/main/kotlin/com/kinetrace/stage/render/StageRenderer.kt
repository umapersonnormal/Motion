package com.kinetrace.stage.render

import android.opengl.GLES30
import android.opengl.Matrix
import android.os.SystemClock
import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Vec3
import com.kinetrace.mmd.model.RigidMode
import com.kinetrace.mmd.model.RigidShape
import com.kinetrace.stage.engine.Stage
import com.kinetrace.stage.engine.StageModel
import kotlin.math.cos
import kotlin.math.sin

/** Per-frame snapshot published to the UI. */
data class FrameInfo(val frame: Float, val maxFrame: Int, val playing: Boolean, val fps: Int)

/**
 * Draws the stage: self-shadow depth pass, floor and planar ground shadows, MMD-shaded models with outlines,
 * and the rigid-body overlay. Runs the stage clock and physics once per frame on the GL thread.
 */
class StageRenderer(val stage: Stage, private val onFrame: (FrameInfo) -> Unit, private val onGpuReset: (StageModel) -> Unit) : GlRenderer {
    val camera = OrbitCamera()
    @Volatile var continuous = true
    /** Debug builds only: 1 = N·L, 2 = self-shadow factor, 3 = normals. */
    @Volatile var debugShading = 0

    private var width = 1; private var height = 1
    private lateinit var modelProg: Gl.Uniforms; private var modelP = 0
    private lateinit var edgeProg: Gl.Uniforms; private var edgeP = 0
    private lateinit var groundProg: Gl.Uniforms; private var groundP = 0
    private lateinit var depthProg: Gl.Uniforms; private var depthP = 0
    private lateinit var lineProg: Gl.Uniforms; private var lineP = 0
    private var white = 0
    private val sharedToons = IntArray(10)
    private var shadowFbo = 0; private var shadowTex = 0; private var shadowOk = false
    private val shadowSize = 2048
    private var floorVao = 0; private var floorCount = 0; private var gridFirst = 0; private var gridCount = 0
    private var overlayVao = 0; private var overlayVbo = 0
    private val overlayRanges = HashMap<Long, IntArray>() // model id -> [start, count] per body (pairs)

    private val view = FloatArray(16); private val proj = FloatArray(16); private val vp = FloatArray(16)
    private val lightVp = FloatArray(16); private val tmp = FloatArray(16); private val tmp2 = FloatArray(16)
    private var eye = floatArrayOf(0f, 10f, 40f)
    private var lastNanos = 0L
    private var fpsCount = 0; private var fpsStart = 0L; private var fps = 0
    private var lastPublish = 0L

    override fun onCreated() {
        modelP = Gl.program(Shaders.MODEL_VS, Shaders.MODEL_FS); modelProg = Gl.Uniforms(modelP)
        edgeP = Gl.program(Shaders.EDGE_VS, Shaders.EDGE_FS); edgeProg = Gl.Uniforms(edgeP)
        groundP = Gl.program(Shaders.GROUND_VS, Shaders.FLAT_FS); groundProg = Gl.Uniforms(groundP)
        depthP = Gl.program(Shaders.DEPTH_VS, Shaders.DEPTH_FS); depthProg = Gl.Uniforms(depthP)
        lineP = Gl.program(Shaders.LINE_VS, Shaders.FLAT_FS); lineProg = Gl.Uniforms(lineP)
        white = Textures.solid(-1)
        for (i in 0 until 10) sharedToons[i] = Textures.sharedToon(i)
        createShadowMap()
        createFloor()
        overlayVao = Gl.genVao(); overlayVbo = Gl.genBuffer()
        overlayRanges.clear()
        // a new GL context: every model needs its GPU resources again
        stage.locked { for (m in stage.models) { m.gpu = null; ensureGpu(m) } }
        lastNanos = 0L
    }

    fun ensureGpu(m: StageModel) {
        if (m.gpu != null) return
        m.gpu = ModelGpu(m.model, sharedToons, white)
        onGpuReset(m)
    }

    override fun onSize(width: Int, height: Int) { this.width = maxOf(1, width); this.height = maxOf(1, height) }

    override fun onRelease() { stage.locked { for (m in stage.models) m.gpu = null } }

    private fun createShadowMap() {
        shadowTex = Gl.genTexture()
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, shadowTex)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_DEPTH_COMPONENT24, shadowSize, shadowSize, 0, GLES30.GL_DEPTH_COMPONENT, GLES30.GL_UNSIGNED_INT, null)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_COMPARE_MODE, GLES30.GL_COMPARE_REF_TO_TEXTURE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_COMPARE_FUNC, GLES30.GL_LEQUAL)
        shadowFbo = IntArray(1).also { GLES30.glGenFramebuffers(1, it, 0) }[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, shadowFbo)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_DEPTH_ATTACHMENT, GLES30.GL_TEXTURE_2D, shadowTex, 0)
        GLES30.glDrawBuffers(1, intArrayOf(GLES30.GL_NONE), 0)
        GLES30.glReadBuffer(GLES30.GL_NONE)
        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        shadowOk = status == GLES30.GL_FRAMEBUFFER_COMPLETE
        android.util.Log.i("KineStage", "shadow map framebuffer status 0x" + Integer.toHexString(status) + " ok=" + shadowOk)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    private fun createFloor() {
        val v = ArrayList<Float>()
        val e = 80f
        // two triangles
        v.addAll(listOf(-e, 0f, -e, e, 0f, -e, e, 0f, e, -e, 0f, -e, e, 0f, e, -e, 0f, e))
        floorCount = 6; gridFirst = 6
        var g = -50f
        while (g <= 50.01f) { v.addAll(listOf(g, 0.005f, -50f, g, 0.005f, 50f, -50f, 0.005f, g, 50f, 0.005f, g)); g += 5f }
        gridCount = v.size / 3 - gridFirst
        floorVao = Gl.genVao()
        GLES30.glBindVertexArray(floorVao)
        val vbo = Gl.genBuffer()
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, v.size * 4, Gl.floats(v.toFloatArray()), GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 0, 0)
        GLES30.glBindVertexArray(0)
    }

    override fun onDraw(): Boolean = stage.locked { drawLocked() }

    private fun drawLocked(): Boolean {
        val now = SystemClock.elapsedRealtimeNanos()
        val dt = if (lastNanos == 0L) 1f / 60f else ((now - lastNanos) / 1e9f).coerceIn(0f, 0.1f)
        lastNanos = now
        stage.step(dt)
        val s = stage.settings
        for (m in stage.models) { ensureGpu(m); m.gpu?.update(m.runtime) }

        // ---- camera
        val aspect = width.toFloat() / height
        val cam = stage.camera()
        if (cam != null) {
            val e = floatArrayOf(cam.eye.x.toFloat(), cam.eye.y.toFloat(), -cam.eye.z.toFloat())
            val f = floatArrayOf(cam.forward.x.toFloat(), cam.forward.y.toFloat(), -cam.forward.z.toFloat())
            Matrix.setLookAtM(view, 0, e[0], e[1], e[2], e[0] + f[0], e[1] + f[1], e[2] + f[2], cam.up.x.toFloat(), cam.up.y.toFloat(), -cam.up.z.toFloat())
            Matrix.perspectiveM(proj, 0, cam.fovDeg.coerceIn(1f, 170f), aspect, 0.5f, 2000f)
            eye = e
        } else {
            camera.view(view)
            Matrix.perspectiveM(proj, 0, camera.fovDeg, aspect, 0.5f, 2000f)
            eye = camera.eye()
        }
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0)

        // ---- light (render space = MMD space mirrored on Z)
        val light = stage.light()
        val ld = Vec3(light.direction.x, light.direction.y, -light.direction.z).normalized(Vec3(0.0, -1.0, 0.0))
        val lc = light.color

        // ---- self-shadow depth pass
        val selfShadow = s.selfShadow && shadowOk && stage.models.isNotEmpty()
        if (selfShadow) renderShadowMap(ld)

        // ---- main pass
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, width, height)
        if (s.darkBackground) GLES30.glClearColor(0.11f, 0.11f, 0.14f, 1f) else GLES30.glClearColor(1f, 1f, 1f, 1f)
        GLES30.glClearStencil(0)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT or GLES30.GL_STENCIL_BUFFER_BIT)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)
        // MMD's front faces end up clockwise once the model is mirrored into GL's right-handed space
        GLES30.glFrontFace(GLES30.GL_CW)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFuncSeparate(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA, GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)

        if (s.showFloor) drawFloor(s.darkBackground)
        if (s.groundShadow) drawGroundShadows(ld, s.darkBackground)
        for (m in stage.models) if (m.visible) drawModel(m, ld, lc, selfShadow)
        if (s.showRigidBodies) drawRigidBodies()

        // ---- stats
        fpsCount++
        if (fpsStart == 0L) fpsStart = now
        if (now - fpsStart >= 1_000_000_000L) { fps = fpsCount; fpsCount = 0; fpsStart = now }
        if (now - lastPublish > 66_000_000L) { lastPublish = now; onFrame(FrameInfo(stage.frame, stage.maxFrame, stage.playing, fps)) }
        return continuous
    }

    private fun renderShadowMap(ld: Vec3) {
        val (c0, r) = stage.bounds()
        val c = Vec3(c0.x, c0.y, -c0.z)
        val eyeL = c - ld * (r * 2)
        val up = if (kotlin.math.abs(ld.y) > 0.95) Vec3(0.0, 0.0, 1.0) else Vec3(0.0, 1.0, 0.0)
        Matrix.setLookAtM(tmp, 0, eyeL.x.toFloat(), eyeL.y.toFloat(), eyeL.z.toFloat(), c.x.toFloat(), c.y.toFloat(), c.z.toFloat(), up.x.toFloat(), up.y.toFloat(), up.z.toFloat())
        val rf = r.toFloat()
        Matrix.orthoM(tmp2, 0, -rf, rf, -rf, rf, 0.1f, rf * 4f)
        Matrix.multiplyMM(lightVp, 0, tmp2, 0, tmp, 0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, shadowFbo)
        GLES30.glViewport(0, 0, shadowSize, shadowSize)
        GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glEnable(GLES30.GL_POLYGON_OFFSET_FILL)
        GLES30.glPolygonOffset(1.5f, 2f)
        GLES30.glUseProgram(depthP)
        GLES30.glUniformMatrix4fv(depthProg["uLightVP"], 1, false, lightVp, 0)
        GLES30.glUniform1i(depthProg["uBones"], 4)
        GLES30.glUniform1i(depthProg["uTex"], 0)
        for (m in stage.models) {
            if (!m.visible) continue
            val g = m.gpu ?: continue
            g.bind(4)
            var first = 0
            val mm = m.runtime.materialMorph
            for ((i, mat) in m.model.materials.withIndex()) {
                val count = mat.indexCount
                val alpha = mat.diffuse[3] * mm[i * 56 + 3] + mm[i * 56 + 28 + 3]
                if (mat.castsSelfShadow && alpha > 0.01f) {
                    val useTex = mat.texture in g.texIds.indices
                    GLES30.glUniform1i(depthProg["uUseTex"], if (useTex) 1 else 0)
                    GLES30.glUniform1f(depthProg["uAlpha"], alpha)
                    GLES30.glActiveTexture(GLES30.GL_TEXTURE0); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, g.texture(mat.texture))
                    g.drawRange(first, count)
                }
                first += count
            }
        }
        GLES30.glDisable(GLES30.GL_POLYGON_OFFSET_FILL)
        GLES30.glBindVertexArray(0)
    }

    private fun drawFloor(dark: Boolean) {
        GLES30.glUseProgram(lineP)
        GLES30.glUniformMatrix4fv(lineProg["uMvp"], 1, false, vp, 0)
        GLES30.glBindVertexArray(floorVao)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        if (dark) GLES30.glUniform4f(lineProg["uColor"], 0.16f, 0.17f, 0.21f, 1f) else GLES30.glUniform4f(lineProg["uColor"], 0.93f, 0.93f, 0.95f, 1f)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, floorCount)
        if (dark) GLES30.glUniform4f(lineProg["uColor"], 0.30f, 0.32f, 0.38f, 1f) else GLES30.glUniform4f(lineProg["uColor"], 0.78f, 0.78f, 0.82f, 1f)
        GLES30.glDrawArrays(GLES30.GL_LINES, gridFirst, gridCount)
        GLES30.glBindVertexArray(0)
    }

    private fun drawGroundShadows(ld: Vec3, dark: Boolean) {
        GLES30.glUseProgram(groundP)
        GLES30.glUniformMatrix4fv(groundProg["uViewProj"], 1, false, vp, 0)
        GLES30.glUniform3f(groundProg["uLightDir"], ld.x.toFloat(), ld.y.toFloat(), ld.z.toFloat())
        GLES30.glUniform1i(groundProg["uBones"], 4)
        if (dark) GLES30.glUniform4f(groundProg["uColor"], 0f, 0f, 0f, 0.45f) else GLES30.glUniform4f(groundProg["uColor"], 0.25f, 0.25f, 0.3f, 0.35f)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glDepthMask(false)
        GLES30.glEnable(GLES30.GL_STENCIL_TEST)
        GLES30.glStencilFunc(GLES30.GL_EQUAL, 0, 0xFF)
        GLES30.glStencilOp(GLES30.GL_KEEP, GLES30.GL_KEEP, GLES30.GL_INCR)
        for (m in stage.models) {
            if (!m.visible) continue
            val g = m.gpu ?: continue
            g.bind(4)
            var first = 0
            for (mat in m.model.materials) {
                if (mat.groundShadow) g.drawRange(first, mat.indexCount)
                first += mat.indexCount
            }
        }
        GLES30.glDisable(GLES30.GL_STENCIL_TEST)
        GLES30.glDepthMask(true)
        GLES30.glBindVertexArray(0)
    }

    private fun drawModel(m: StageModel, ld: Vec3, lc: Vec3, selfShadow: Boolean) {
        val g = m.gpu ?: return
        val mm = m.runtime.materialMorph
        GLES30.glUseProgram(modelP)
        val u = modelProg
        GLES30.glUniformMatrix4fv(u["uViewProj"], 1, false, vp, 0)
        GLES30.glUniformMatrix4fv(u["uView"], 1, false, view, 0)
        GLES30.glUniformMatrix4fv(u["uLightVP"], 1, false, lightVp, 0)
        GLES30.glUniform3f(u["uLightDir"], ld.x.toFloat(), ld.y.toFloat(), ld.z.toFloat())
        GLES30.glUniform3f(u["uLightColor"], lc.x.toFloat(), lc.y.toFloat(), lc.z.toFloat())
        GLES30.glUniform3f(u["uEye"], eye[0], eye[1], eye[2])
        GLES30.glUniform1i(u["uTex"], 0); GLES30.glUniform1i(u["uSphere"], 1); GLES30.glUniform1i(u["uToon"], 2)
        GLES30.glUniform1i(u["uShadowMap"], 3); GLES30.glUniform1i(u["uBones"], 4)
        GLES30.glUniform1f(u["uShadowTexel"], 1f / shadowSize)
        GLES30.glUniform1i(u["uDebug"], debugShading)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE3); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, shadowTex)
        g.bind(4)
        var first = 0
        for ((i, mat) in m.model.materials.withIndex()) {
            val count = mat.indexCount
            val o = i * 56
            fun v(k: Int, base: Float) = base * mm[o + k] + mm[o + 28 + k]
            val alpha = v(3, mat.diffuse[3])
            if (alpha > 0.001f && count > 0) {
                GLES30.glUniform4f(u["uDiffuse"], v(0, mat.diffuse[0]), v(1, mat.diffuse[1]), v(2, mat.diffuse[2]), alpha)
                GLES30.glUniform3f(u["uSpecular"], v(4, mat.specular[0]), v(5, mat.specular[1]), v(6, mat.specular[2]))
                GLES30.glUniform1f(u["uSpecPower"], v(7, mat.specularPower))
                GLES30.glUniform3f(u["uAmbient"], v(8, mat.ambient[0]), v(9, mat.ambient[1]), v(10, mat.ambient[2]))
                GLES30.glUniform4f(u["uTexMul"], mm[o + 16], mm[o + 17], mm[o + 18], mm[o + 19]); GLES30.glUniform4f(u["uTexAdd"], mm[o + 44], mm[o + 45], mm[o + 46], mm[o + 47])
                GLES30.glUniform4f(u["uSphMul"], mm[o + 20], mm[o + 21], mm[o + 22], mm[o + 23]); GLES30.glUniform4f(u["uSphAdd"], mm[o + 48], mm[o + 49], mm[o + 50], mm[o + 51])
                GLES30.glUniform4f(u["uToonMul"], mm[o + 24], mm[o + 25], mm[o + 26], mm[o + 27]); GLES30.glUniform4f(u["uToonAdd"], mm[o + 52], mm[o + 53], mm[o + 54], mm[o + 55])
                val useTex = mat.texture in g.texIds.indices
                GLES30.glUniform1i(u["uUseTex"], if (useTex) 1 else 0)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE0); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, g.texture(mat.texture))
                val sm = g.sphereMode(i)
                GLES30.glUniform1i(u["uSphereMode"], sm)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE1); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, if (sm > 0) g.texture(mat.sphereTexture) else white)
                val toon = g.toonTexture(i)
                GLES30.glUniform1i(u["uUseToon"], if (toon != null) 1 else 0)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE2); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, toon ?: white)
                GLES30.glUniform1i(u["uSelfShadow"], if (selfShadow && mat.receivesSelfShadow) 1 else 0)
                if (mat.doubleSided) GLES30.glDisable(GLES30.GL_CULL_FACE) else { GLES30.glEnable(GLES30.GL_CULL_FACE); GLES30.glCullFace(GLES30.GL_BACK) }
                g.drawRange(first, count)
            }
            first += count
        }
        // outlines
        if (stage.settings.edges) {
            GLES30.glUseProgram(edgeP)
            GLES30.glUniformMatrix4fv(edgeProg["uViewProj"], 1, false, vp, 0)
            GLES30.glUniform2f(edgeProg["uScreen"], width.toFloat(), height.toFloat())
            GLES30.glUniform1i(edgeProg["uBones"], 4)
            GLES30.glEnable(GLES30.GL_CULL_FACE); GLES30.glCullFace(GLES30.GL_FRONT)
            val px = stage.settings.edgeScale * (height / 720f).coerceAtLeast(1f)
            first = 0
            for ((i, mat) in m.model.materials.withIndex()) {
                val o = i * 56
                fun v(k: Int, base: Float) = base * mm[o + k] + mm[o + 28 + k]
                val size = v(15, mat.edgeSize)
                val alpha = v(3, mat.diffuse[3])
                if (mat.hasEdge && size > 0f && alpha > 0.001f) {
                    GLES30.glUniform1f(edgeProg["uEdgeSize"], size * px)
                    GLES30.glUniform4f(edgeProg["uEdgeColor"], v(11, mat.edgeColor[0]), v(12, mat.edgeColor[1]), v(13, mat.edgeColor[2]), v(14, mat.edgeColor[3]) * minOf(1f, alpha))
                    g.drawRange(first, mat.indexCount)
                }
                first += mat.indexCount
            }
            GLES30.glCullFace(GLES30.GL_BACK)
        }
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glBindVertexArray(0)
    }

    // ---- rigid-body overlay

    private val poseBuf = HashMap<Long, FloatArray>()

    private fun buildOverlay() {
        val v = ArrayList<Float>()
        overlayRanges.clear()
        for (m in stage.models) {
            val ranges = IntArray(m.model.rigidBodies.size * 2)
            for ((i, rb) in m.model.rigidBodies.withIndex()) {
                val start = v.size / 3
                shapeLines(rb.shape, rb.size, v)
                ranges[i * 2] = start; ranges[i * 2 + 1] = v.size / 3 - start
            }
            overlayRanges[m.id] = ranges
        }
        GLES30.glBindVertexArray(overlayVao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, overlayVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, maxOf(4, v.size * 4), Gl.floats(v.toFloatArray().let { if (it.isEmpty()) FloatArray(1) else it }), GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 0, 0)
        GLES30.glBindVertexArray(0)
    }

    private fun shapeLines(shape: RigidShape, size: Vec3, v: ArrayList<Float>) {
        fun seg(a: Vec3, b: Vec3) { v.add(a.x.toFloat()); v.add(a.y.toFloat()); v.add(a.z.toFloat()); v.add(b.x.toFloat()); v.add(b.y.toFloat()); v.add(b.z.toFloat()) }
        fun circle(r: Double, axis: Int, offY: Double = 0.0, from: Double = 0.0, to: Double = 2 * Math.PI) {
            val n = 24
            for (k in 0 until n) {
                val a0 = from + (to - from) * k / n; val a1 = from + (to - from) * (k + 1) / n
                fun p(a: Double) = when (axis) { 0 -> Vec3(0.0, r * cos(a) + offY, r * sin(a)); 1 -> Vec3(r * cos(a), offY, r * sin(a)); else -> Vec3(r * cos(a), r * sin(a) + offY, 0.0) }
                seg(p(a0), p(a1))
            }
        }
        when (shape) {
            RigidShape.SPHERE -> { val r = size.x; circle(r, 0); circle(r, 1); circle(r, 2) }
            RigidShape.BOX -> {
                val x = size.x; val y = size.y; val z = size.z
                val c = listOf(Vec3(-x, -y, -z), Vec3(x, -y, -z), Vec3(x, y, -z), Vec3(-x, y, -z), Vec3(-x, -y, z), Vec3(x, -y, z), Vec3(x, y, z), Vec3(-x, y, z))
                for ((a, b) in listOf(0 to 1, 1 to 2, 2 to 3, 3 to 0, 4 to 5, 5 to 6, 6 to 7, 7 to 4, 0 to 4, 1 to 5, 2 to 6, 3 to 7)) seg(c[a], c[b])
            }
            RigidShape.CAPSULE -> {
                val r = size.x; val h = size.y / 2
                circle(r, 1, h); circle(r, 1, -h)
                for (k in 0 until 4) { val a = k * Math.PI / 2; seg(Vec3(r * cos(a), -h, r * sin(a)), Vec3(r * cos(a), h, r * sin(a))) }
                circle(r, 2, h, 0.0, Math.PI); circle(r, 2, -h, Math.PI, 2 * Math.PI)
                circle(r, 0, h, -Math.PI / 2, Math.PI / 2); circle(r, 0, -h, Math.PI / 2, 3 * Math.PI / 2)
            }
        }
    }

    private fun drawRigidBodies() {
        if (stage.models.any { it.id !in overlayRanges }) buildOverlay()
        GLES30.glUseProgram(lineP)
        GLES30.glBindVertexArray(overlayVao)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        for (m in stage.models) {
            val ph = m.physics ?: continue
            val ranges = overlayRanges[m.id] ?: continue
            val poses = poseBuf.getOrPut(m.id) { FloatArray(m.model.rigidBodies.size * 7) }
            ph.bodyPoses(poses)
            for ((i, rb) in m.model.rigidBodies.withIndex()) {
                val o = i * 7
                val q = Quat(poses[o + 6].toDouble(), poses[o + 3].toDouble(), poses[o + 4].toDouble(), poses[o + 5].toDouble())
                val r = q.toMat3()
                // world = S * T(p) * R, with S = mirror Z (column-major)
                val mtx = floatArrayOf(
                    r.m00.toFloat(), r.m10.toFloat(), -r.m20.toFloat(), 0f,
                    r.m01.toFloat(), r.m11.toFloat(), -r.m21.toFloat(), 0f,
                    r.m02.toFloat(), r.m12.toFloat(), -r.m22.toFloat(), 0f,
                    poses[o], poses[o + 1], -poses[o + 2], 1f)
                Matrix.multiplyMM(tmp, 0, vp, 0, mtx, 0)
                GLES30.glUniformMatrix4fv(lineProg["uMvp"], 1, false, tmp, 0)
                when (rb.mode) {
                    RigidMode.FOLLOW_BONE -> GLES30.glUniform4f(lineProg["uColor"], 0.35f, 0.9f, 0.45f, 0.8f)
                    RigidMode.PHYSICS -> GLES30.glUniform4f(lineProg["uColor"], 1f, 0.35f, 0.35f, 0.85f)
                    RigidMode.PHYSICS_WITH_BONE -> GLES30.glUniform4f(lineProg["uColor"], 1f, 0.8f, 0.25f, 0.85f)
                }
                GLES30.glDrawArrays(GLES30.GL_LINES, ranges[i * 2], ranges[i * 2 + 1])
            }
        }
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glBindVertexArray(0)
    }

    /** Forget overlay geometry (models were added or removed). */
    fun invalidateOverlay() { overlayRanges.clear() }
}
