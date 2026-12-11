package com.kinetrace.mocap.render

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Vec3
import com.kinetrace.core.skeleton.HumanSkeleton
import com.kinetrace.core.skeleton.Side
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/** OpenGL ES 3.0 renderer for the reconstructed skeleton / mannequin. */
class SkeletonRenderer(val camera: OrbitCamera) : GLSurfaceView.Renderer {
    @Volatile var scene: RenderScene? = null
    @Volatile var frame: RenderFrame? = null
    @Volatile var options = ViewOptions()

    private var width = 1; private var height = 1
    private val viewProj = FloatArray(16)
    /** Last view-projection used (for picking on the UI thread). */
    @Volatile var lastViewProj = FloatArray(16); private set

    private var litProg = 0; private var skinProg = 0; private var lineProg = 0
    private class InstancedMesh(val vao: Int, val instVbo: Int, val indexCount: Int)
    private lateinit var sphere: InstancedMesh
    private lateinit var bone: InstancedMesh
    private lateinit var disc: InstancedMesh
    private var skinVao = 0; private var skinIndexCount = 0; private var uploadedScene: RenderScene? = null
    private var skinVbo = 0; private var skinIbo = 0
    private var lineVao = 0; private var lineVbo = 0
    private var instanceData: FloatBuffer = ByteBuffer.allocateDirect(4 * 20 * 256).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private var lineData: FloatBuffer = ByteBuffer.allocateDirect(4 * 7 * 8192).order(ByteOrder.nativeOrder()).asFloatBuffer()

    // palette
    private val colLeft = floatArrayOf(0.18f, 0.83f, 0.76f, 1f)
    private val colRight = floatArrayOf(1f, 0.71f, 0.28f, 1f)
    private val colCenter = floatArrayOf(0.85f, 0.88f, 0.92f, 1f)
    private val colLow = floatArrayOf(1f, 0.33f, 0.33f, 1f)
    private val colSel = floatArrayOf(1f, 0.85f, 0.2f, 1f)

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0.055f, 0.067f, 0.086f, 1f)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        litProg = GlUtil.program(Shaders.LIT_INSTANCED_VS, Shaders.LIT_FS)
        skinProg = GlUtil.program(Shaders.SKINNED_VS, Shaders.LIT_FS)
        lineProg = GlUtil.program(Shaders.LINE_VS, Shaders.LINE_FS)
        sphere = instanced(Meshes.sphere())
        bone = instanced(Meshes.bone())
        disc = instanced(Meshes.disc())
        lineVao = GlUtil.genVao(); lineVbo = GlUtil.genBuffer()
        GLES30.glBindVertexArray(lineVao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, lineVbo)
        GLES30.glEnableVertexAttribArray(0); GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 28, 0)
        GLES30.glEnableVertexAttribArray(1); GLES30.glVertexAttribPointer(1, 4, GLES30.GL_FLOAT, false, 28, 12)
        GLES30.glBindVertexArray(0)
        uploadedScene = null
    }

    private fun instanced(m: SimpleMesh): InstancedMesh {
        val vao = GlUtil.genVao(); val vbo = GlUtil.genBuffer(); val ibo = GlUtil.genBuffer(); val inst = GlUtil.genBuffer()
        GLES30.glBindVertexArray(vao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, m.vertices.size * 4, GlUtil.floatBuffer(m.vertices), GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(0); GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 24, 0)
        GLES30.glEnableVertexAttribArray(1); GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, 24, 12)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ibo)
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, m.indices.size * 2, GlUtil.shortBuffer(m.indices), GLES30.GL_STATIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, inst)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, 4 * 20 * 256, null, GLES30.GL_DYNAMIC_DRAW)
        for (k in 0 until 4) {
            GLES30.glEnableVertexAttribArray(2 + k)
            GLES30.glVertexAttribPointer(2 + k, 4, GLES30.GL_FLOAT, false, 80, k * 16)
            GLES30.glVertexAttribDivisor(2 + k, 1)
        }
        GLES30.glEnableVertexAttribArray(6); GLES30.glVertexAttribPointer(6, 4, GLES30.GL_FLOAT, false, 80, 64)
        GLES30.glVertexAttribDivisor(6, 1)
        GLES30.glBindVertexArray(0)
        return InstancedMesh(vao, inst, m.indices.size)
    }

    private fun uploadSkin(s: RenderScene) {
        if (skinVao == 0) { skinVao = GlUtil.genVao(); skinVbo = GlUtil.genBuffer(); skinIbo = GlUtil.genBuffer() }
        val m = s.mesh
        val v = FloatArray(m.vertexCount * 7)
        for (i in 0 until m.vertexCount) {
            v[i * 7] = m.positions[i * 3]; v[i * 7 + 1] = m.positions[i * 3 + 1]; v[i * 7 + 2] = m.positions[i * 3 + 2]
            v[i * 7 + 3] = m.normals[i * 3]; v[i * 7 + 4] = m.normals[i * 3 + 1]; v[i * 7 + 5] = m.normals[i * 3 + 2]
            v[i * 7 + 6] = m.joints[i].toFloat()
        }
        GLES30.glBindVertexArray(skinVao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, skinVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, v.size * 4, GlUtil.floatBuffer(v), GLES30.GL_STATIC_DRAW)
        GLES30.glEnableVertexAttribArray(0); GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 28, 0)
        GLES30.glEnableVertexAttribArray(1); GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, 28, 12)
        GLES30.glEnableVertexAttribArray(2); GLES30.glVertexAttribPointer(2, 1, GLES30.GL_FLOAT, false, 28, 24)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, skinIbo)
        if (m.vertexCount < 65535) {
            val idx = ShortArray(m.indices.size) { m.indices[it].toShort() }
            GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, idx.size * 2, GlUtil.shortBuffer(idx), GLES30.GL_STATIC_DRAW)
            skinIndexType = GLES30.GL_UNSIGNED_SHORT
        } else {
            GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, m.indices.size * 4, GlUtil.intBuffer(m.indices), GLES30.GL_STATIC_DRAW)
            skinIndexType = GLES30.GL_UNSIGNED_INT
        }
        skinIndexCount = m.indices.size
        GLES30.glBindVertexArray(0)
        uploadedScene = s
    }
    private var skinIndexType = GLES30.GL_UNSIGNED_SHORT

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        width = maxOf(1, w); height = maxOf(1, h)
        GLES30.glViewport(0, 0, width, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        val s = scene; val f = frame; val o = options
        if (f != null && camera.follow) {
            // The root trajectory is already smoothed: track the hips exactly (rendering is on demand).
            camera.targetX = f.positions[0]
            camera.targetZ = f.positions[2]
            camera.targetY = (f.positions[1] * 0.95f).coerceIn(0.3f, 1.6f)
        }
        camera.viewProj(width.toFloat() / height, viewProj)
        lastViewProj = viewProj.copyOf()
        val eye = camera.eye()

        // ---- lines: grid, trajectory, camera marker
        lineData.clear()
        if (o.showGrid) grid(camera.targetX, camera.targetZ)
        if (s != null && o.showTrajectory && s.trajectory.size >= 6) {
            val n = s.trajectory.size / 3
            val step = maxOf(1, n / 3000)
            var k = 0
            while (k + step < n) {
                val t = k.toFloat() / n
                line(s.trajectory[k * 3], s.trajectory[k * 3 + 1], s.trajectory[k * 3 + 2],
                    s.trajectory[(k + step) * 3], s.trajectory[(k + step) * 3 + 1], s.trajectory[(k + step) * 3 + 2],
                    0.3f + 0.5f * t, 0.55f, 1f - 0.5f * t, 0.65f)
                k += step
            }
        }
        if (s != null && o.showCamera) cameraMarker(s)
        lineData.flip()
        val lineVerts = lineData.limit() / 7
        if (lineVerts > 0) {
            GLES30.glUseProgram(lineProg)
            GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(lineProg, "uViewProj"), 1, false, viewProj, 0)
            GLES30.glBindVertexArray(lineVao)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, lineVbo)
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, lineData.limit() * 4, lineData, GLES30.GL_STREAM_DRAW)
            GLES30.glDrawArrays(GLES30.GL_LINES, 0, lineVerts)
            GLES30.glBindVertexArray(0)
        }
        if (s == null || f == null) return

        // ---- mannequin (GPU skinning)
        if (o.showMannequin) {
            if (uploadedScene !== s) uploadSkin(s)
            drawSkinned(s, f, eye)
        }

        // ---- contacts
        if (o.showContacts) {
            beginInstances()
            for ((left, c) in listOf(true to f.contactLeft, false to f.contactRight)) {
                if (!c) continue
                val j = HumanSkeleton.foot(left)
                val m = FloatArray(16)
                Matrix.setIdentityM(m, 0)
                Matrix.translateM(m, 0, f.positions[j * 3], 0.004f, f.positions[j * 3 + 2] + 0.05f)
                Matrix.scaleM(m, 0, 0.11f, 1f, 0.16f)
                instance(m, floatArrayOf(0.3f, 0.95f, 0.45f, 0.55f))
            }
            drawInstances(disc, eye)
        }

        // ---- bones
        val bonesVisible = o.showBones && !o.showMannequin
        if (bonesVisible) {
            beginInstances()
            for (j in 0 until s.jointCount) {
                val p = s.parents[j]
                if (p >= 0) boneInstance(f, s, p, f.pos(j), boneColor(s, f, p, o))
                val es = s.endSites[j]
                if (es != null) {
                    val q = Quat(f.rotations[j * 4].toDouble(), f.rotations[j * 4 + 1].toDouble(), f.rotations[j * 4 + 2].toDouble(), f.rotations[j * 4 + 3].toDouble())
                    val end = f.pos(j) + q.rotate(Vec3(es[0].toDouble(), es[1].toDouble(), es[2].toDouble()))
                    boneInstance(f, s, j, end, boneColor(s, f, j, o))
                }
            }
            drawInstances(bone, eye)
        }
        // ---- joints
        if ((o.showJoints && !o.showMannequin) || f.selectedJoint >= 0) {
            beginInstances()
            for (j in 0 until s.jointCount) {
                val sel = j == f.selectedJoint
                if ((!o.showJoints || o.showMannequin) && !sel) continue
                val finger = HumanSkeleton.joints[j].part == com.kinetrace.core.skeleton.BodyPart.FINGER
                val r = when { sel -> 0.035f; finger -> 0.007f; else -> 0.022f }
                val m = FloatArray(16)
                Matrix.setIdentityM(m, 0)
                Matrix.translateM(m, 0, f.positions[j * 3], f.positions[j * 3 + 1], f.positions[j * 3 + 2])
                Matrix.scaleM(m, 0, r, r, r)
                val c = when {
                    sel -> colSel
                    o.highlightInferred && f.confidence[j] < 0.5f -> colLow
                    else -> floatArrayOf(0.95f, 0.97f, 1f, 1f)
                }
                instance(m, c)
            }
            if (o.showMannequin) GLES30.glDisable(GLES30.GL_DEPTH_TEST)
            drawInstances(sphere, eye)
            GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        }
    }

    private fun boneColor(s: RenderScene, f: RenderFrame, j: Int, o: ViewOptions): FloatArray {
        if (j == f.selectedJoint) return colSel
        val base = when (s.sides[j]) { Side.LEFT -> colLeft; Side.RIGHT -> colRight; Side.CENTER -> colCenter }
        if (!o.highlightInferred) return base
        val c = f.confidence[j]
        val t = (1f - ((c - 0.25f) / 0.3f).coerceIn(0f, 1f))
        return floatArrayOf(base[0] + (colLow[0] - base[0]) * t, base[1] + (colLow[1] - base[1]) * t, base[2] + (colLow[2] - base[2]) * t, 1f - 0.35f * t)
    }

    private fun boneInstance(f: RenderFrame, s: RenderScene, j: Int, end: Vec3, color: FloatArray) {
        val a = f.pos(j)
        val d = end - a
        val len = d.length()
        if (len < 1e-4) return
        val q = Quat.fromTo(Vec3.UNIT_Y, d)
        val finger = HumanSkeleton.joints[j].part == com.kinetrace.core.skeleton.BodyPart.FINGER
        val w = (if (finger) 0.22 else 0.16) * len.coerceAtMost(0.35) + 0.004
        val m = FloatArray(16)
        val r = q.toMat3()
        // column-major: model = T * R * S
        m[0] = (r.m00 * w).toFloat(); m[1] = (r.m10 * w).toFloat(); m[2] = (r.m20 * w).toFloat(); m[3] = 0f
        m[4] = (r.m01 * len).toFloat(); m[5] = (r.m11 * len).toFloat(); m[6] = (r.m21 * len).toFloat(); m[7] = 0f
        m[8] = (r.m02 * w).toFloat(); m[9] = (r.m12 * w).toFloat(); m[10] = (r.m22 * w).toFloat(); m[11] = 0f
        m[12] = a.x.toFloat(); m[13] = a.y.toFloat(); m[14] = a.z.toFloat(); m[15] = 1f
        instance(m, color)
    }

    private var instanceCount = 0
    private fun beginInstances() { instanceData.clear(); instanceCount = 0 }
    private fun instance(m: FloatArray, c: FloatArray) {
        if (instanceData.remaining() < 20) return
        instanceData.put(m, 0, 16); instanceData.put(c, 0, 4); instanceCount++
    }

    private fun drawInstances(mesh: InstancedMesh, eye: FloatArray) {
        if (instanceCount == 0) return
        instanceData.flip()
        GLES30.glUseProgram(litProg)
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(litProg, "uViewProj"), 1, false, viewProj, 0)
        GLES30.glUniform3f(GLES30.glGetUniformLocation(litProg, "uLightDir"), 0.4f, 0.9f, 0.6f)
        GLES30.glUniform3f(GLES30.glGetUniformLocation(litProg, "uCamPos"), eye[0], eye[1], eye[2])
        GLES30.glBindVertexArray(mesh.vao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, mesh.instVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, instanceData.limit() * 4, instanceData, GLES30.GL_STREAM_DRAW)
        GLES30.glDrawElementsInstanced(GLES30.GL_TRIANGLES, mesh.indexCount, GLES30.GL_UNSIGNED_SHORT, 0, instanceCount)
        GLES30.glBindVertexArray(0)
    }

    private fun drawSkinned(s: RenderScene, f: RenderFrame, eye: FloatArray) {
        val n = s.jointCount
        val mats = FloatArray(MAX_JOINTS * 16)
        for (j in 0 until n) {
            val q = Quat(f.rotations[j * 4].toDouble(), f.rotations[j * 4 + 1].toDouble(), f.rotations[j * 4 + 2].toDouble(), f.rotations[j * 4 + 3].toDouble())
            val r = q.toMat3()
            val rx = s.restPositions[j * 3].toDouble(); val ry = s.restPositions[j * 3 + 1].toDouble(); val rz = s.restPositions[j * 3 + 2].toDouble()
            // M = T(p) R T(-rest)
            val tx = f.positions[j * 3] - (r.m00 * rx + r.m01 * ry + r.m02 * rz)
            val ty = f.positions[j * 3 + 1] - (r.m10 * rx + r.m11 * ry + r.m12 * rz)
            val tz = f.positions[j * 3 + 2] - (r.m20 * rx + r.m21 * ry + r.m22 * rz)
            val o = j * 16
            mats[o] = r.m00.toFloat(); mats[o + 1] = r.m10.toFloat(); mats[o + 2] = r.m20.toFloat()
            mats[o + 4] = r.m01.toFloat(); mats[o + 5] = r.m11.toFloat(); mats[o + 6] = r.m21.toFloat()
            mats[o + 8] = r.m02.toFloat(); mats[o + 9] = r.m12.toFloat(); mats[o + 10] = r.m22.toFloat()
            mats[o + 12] = tx.toFloat(); mats[o + 13] = ty.toFloat(); mats[o + 14] = tz.toFloat(); mats[o + 15] = 1f
        }
        val conf = FloatArray(MAX_JOINTS) { if (it < n) f.confidence[it] else 1f }
        GLES30.glUseProgram(skinProg)
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(skinProg, "uViewProj"), 1, false, viewProj, 0)
        GLES30.glUniformMatrix4fv(GLES30.glGetUniformLocation(skinProg, "uJoints"), MAX_JOINTS, false, mats, 0)
        GLES30.glUniform4fv(GLES30.glGetUniformLocation(skinProg, "uConf"), MAX_JOINTS / 4, conf, 0)
        GLES30.glUniform4f(GLES30.glGetUniformLocation(skinProg, "uBaseColor"), 0.62f, 0.68f, 0.76f, 1f)
        GLES30.glUniform4f(GLES30.glGetUniformLocation(skinProg, "uLowColor"), 0.95f, 0.42f, 0.38f, 1f)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(skinProg, "uSelected"), f.selectedJoint)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(skinProg, "uHighlightLow"), if (options.highlightInferred) 1f else 0f)
        GLES30.glUniform3f(GLES30.glGetUniformLocation(skinProg, "uLightDir"), 0.4f, 0.9f, 0.6f)
        GLES30.glUniform3f(GLES30.glGetUniformLocation(skinProg, "uCamPos"), eye[0], eye[1], eye[2])
        GLES30.glBindVertexArray(skinVao)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, skinIndexCount, skinIndexType, 0)
        GLES30.glBindVertexArray(0)
    }

    private fun line(x0: Float, y0: Float, z0: Float, x1: Float, y1: Float, z1: Float, r: Float, g: Float, b: Float, a: Float) {
        if (lineData.remaining() < 14) return
        lineData.put(x0).put(y0).put(z0).put(r).put(g).put(b).put(a)
        lineData.put(x1).put(y1).put(z1).put(r).put(g).put(b).put(a)
    }

    private fun grid(cx: Float, cz: Float) {
        val half = 10; val step = 0.5f
        val ox = (Math.round(cx / step) * step); val oz = (Math.round(cz / step) * step)
        for (i in -half * 2..half * 2) {
            val major = i % 2 == 0
            val a = if (major) 0.22f else 0.1f
            val x = ox + i * step / 1f
            line(x, 0f, oz - half, x, 0f, oz + half, 0.6f, 0.7f, 0.8f, a)
            val z = oz + i * step
            line(ox - half, 0f, z, ox + half, 0f, z, 0.6f, 0.7f, 0.8f, a)
        }
        // world axes at origin
        line(0f, 0.001f, 0f, 0.5f, 0.001f, 0f, 0.95f, 0.35f, 0.35f, 0.9f)
        line(0f, 0.001f, 0f, 0f, 0.001f, 0.5f, 0.35f, 0.55f, 0.95f, 0.9f)
    }

    private fun cameraMarker(s: RenderScene) {
        val c = Vec3(s.cameraPos[0].toDouble(), s.cameraPos[1].toDouble(), s.cameraPos[2].toDouble())
        val q = s.cameraRot
        val d = 0.35
        val corners = listOf(Vec3(-0.25, -0.15, -0.4), Vec3(0.25, -0.15, -0.4), Vec3(0.25, 0.15, -0.4), Vec3(-0.25, 0.15, -0.4)).map { c + q.rotate(it * (d / 0.4)) }
        for (k in 0 until 4) {
            val a = corners[k]; val b = corners[(k + 1) % 4]
            line(c.x.toFloat(), c.y.toFloat(), c.z.toFloat(), a.x.toFloat(), a.y.toFloat(), a.z.toFloat(), 1f, 1f, 1f, 0.8f)
            line(a.x.toFloat(), a.y.toFloat(), a.z.toFloat(), b.x.toFloat(), b.y.toFloat(), b.z.toFloat(), 1f, 1f, 1f, 0.8f)
        }
        line(c.x.toFloat(), 0f, c.z.toFloat(), c.x.toFloat(), c.y.toFloat(), c.z.toFloat(), 1f, 1f, 1f, 0.3f)
    }

    companion object { const val MAX_JOINTS = 52 }

    /** Projects joint positions to screen pixels and returns the joint nearest to (x, y) within [radiusPx]. */
    fun pick(x: Float, y: Float, radiusPx: Float, viewW: Int, viewH: Int): Int {
        val f = frame ?: return -1
        val vp = lastViewProj
        var best = -1; var bestD = radiusPx
        val v = FloatArray(4); val out = FloatArray(4)
        for (j in 0 until f.positions.size / 3) {
            v[0] = f.positions[j * 3]; v[1] = f.positions[j * 3 + 1]; v[2] = f.positions[j * 3 + 2]; v[3] = 1f
            Matrix.multiplyMV(out, 0, vp, 0, v, 0)
            if (out[3] <= 0f) continue
            val sx = (out[0] / out[3] * 0.5f + 0.5f) * viewW
            val sy = (1f - (out[1] / out[3] * 0.5f + 0.5f)) * viewH
            // fingers are tiny and clustered: prefer body joints unless a finger is clearly closer
            val finger = HumanSkeleton.joints[j].part == com.kinetrace.core.skeleton.BodyPart.FINGER
            val d = kotlin.math.hypot(sx - x, sy - y) * (if (finger) 3f else 1f)
            if (d < bestD) { bestD = d; best = j }
        }
        return best
    }
}
