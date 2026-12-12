package com.kinetrace.stage.render

import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.IntBuffer

object Gl {
    fun compile(type: Int, src: String): Int {
        val s = GLES30.glCreateShader(type)
        GLES30.glShaderSource(s, src); GLES30.glCompileShader(s)
        val ok = IntArray(1); GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) { val log = GLES30.glGetShaderInfoLog(s); GLES30.glDeleteShader(s); throw IllegalStateException("Shader: $log") }
        return s
    }

    fun program(vs: String, fs: String): Int {
        val p = GLES30.glCreateProgram()
        GLES30.glAttachShader(p, compile(GLES30.GL_VERTEX_SHADER, vs))
        GLES30.glAttachShader(p, compile(GLES30.GL_FRAGMENT_SHADER, fs))
        GLES30.glLinkProgram(p)
        val ok = IntArray(1); GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) throw IllegalStateException("Link: " + GLES30.glGetProgramInfoLog(p))
        return p
    }

    fun floats(a: FloatArray, n: Int = a.size): FloatBuffer =
        ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(a, 0, n); position(0) }

    fun ints(a: IntArray): IntBuffer =
        ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asIntBuffer().apply { put(a); position(0) }

    fun genBuffer(): Int = IntArray(1).also { GLES30.glGenBuffers(1, it, 0) }[0]
    fun genVao(): Int = IntArray(1).also { GLES30.glGenVertexArrays(1, it, 0) }[0]
    fun genTexture(): Int = IntArray(1).also { GLES30.glGenTextures(1, it, 0) }[0]

    /** Uniform locations, looked up once per program. */
    class Uniforms(private val program: Int) {
        private val cache = HashMap<String, Int>()
        operator fun get(name: String): Int = cache.getOrPut(name) { GLES30.glGetUniformLocation(program, name) }
    }
}
