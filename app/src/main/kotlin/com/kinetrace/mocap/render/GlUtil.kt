package com.kinetrace.mocap.render

import android.opengl.GLES30
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.nio.ShortBuffer

object GlUtil {
    private const val TAG = "GlUtil"

    fun compile(type: Int, src: String): Int {
        val s = GLES30.glCreateShader(type)
        GLES30.glShaderSource(s, src)
        GLES30.glCompileShader(s)
        val ok = IntArray(1)
        GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = GLES30.glGetShaderInfoLog(s)
            GLES30.glDeleteShader(s)
            throw IllegalStateException("Shader compile error: $log")
        }
        return s
    }

    fun program(vs: String, fs: String): Int {
        val p = GLES30.glCreateProgram()
        GLES30.glAttachShader(p, compile(GLES30.GL_VERTEX_SHADER, vs))
        GLES30.glAttachShader(p, compile(GLES30.GL_FRAGMENT_SHADER, fs))
        GLES30.glLinkProgram(p)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) {
            val log = GLES30.glGetProgramInfoLog(p)
            Log.e(TAG, log)
            throw IllegalStateException("Program link error: $log")
        }
        return p
    }

    fun floatBuffer(a: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(a); position(0) }

    fun shortBuffer(a: ShortArray): ShortBuffer =
        ByteBuffer.allocateDirect(a.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer().apply { put(a); position(0) }

    fun intBuffer(a: IntArray): IntBuffer =
        ByteBuffer.allocateDirect(a.size * 4).order(ByteOrder.nativeOrder()).asIntBuffer().apply { put(a); position(0) }

    fun genBuffer(): Int = IntArray(1).also { GLES30.glGenBuffers(1, it, 0) }[0]
    fun genVao(): Int = IntArray(1).also { GLES30.glGenVertexArrays(1, it, 0) }[0]
}

object Shaders {
    const val LIT_INSTANCED_VS = """#version 300 es
layout(location=0) in vec3 aPos;
layout(location=1) in vec3 aNormal;
layout(location=2) in vec4 iM0;
layout(location=3) in vec4 iM1;
layout(location=4) in vec4 iM2;
layout(location=5) in vec4 iM3;
layout(location=6) in vec4 iColor;
uniform mat4 uViewProj;
out vec3 vNormal;
out vec4 vColor;
out vec3 vWorld;
void main() {
    mat4 m = mat4(iM0, iM1, iM2, iM3);
    vec4 w = m * vec4(aPos, 1.0);
    vWorld = w.xyz;
    vNormal = normalize(transpose(inverse(mat3(m))) * aNormal);
    vColor = iColor;
    gl_Position = uViewProj * w;
}"""

    const val LIT_FS = """#version 300 es
precision mediump float;
in vec3 vNormal;
in vec4 vColor;
in vec3 vWorld;
uniform vec3 uLightDir;
uniform vec3 uCamPos;
out vec4 frag;
void main() {
    vec3 n = normalize(vNormal);
    vec3 l = normalize(uLightDir);
    float diff = max(dot(n, l), 0.0);
    float hemi = 0.5 + 0.5 * n.y;
    vec3 v = normalize(uCamPos - vWorld);
    float rim = pow(1.0 - max(dot(n, v), 0.0), 3.0);
    vec3 c = vColor.rgb * (0.25 + 0.55 * diff + 0.3 * hemi) + rim * 0.22;
    frag = vec4(c, vColor.a);
}"""

    const val SKINNED_VS = """#version 300 es
layout(location=0) in vec3 aPos;
layout(location=1) in vec3 aNormal;
layout(location=2) in float aJoint;
uniform mat4 uViewProj;
uniform mat4 uJoints[52];
uniform vec4 uConf[13];
uniform vec4 uBaseColor;
uniform vec4 uLowColor;
uniform int uSelected;
uniform float uHighlightLow;
out vec3 vNormal;
out vec4 vColor;
out vec3 vWorld;
void main() {
    int j = int(aJoint + 0.5);
    mat4 m = uJoints[j];
    vec4 w = m * vec4(aPos, 1.0);
    vWorld = w.xyz;
    vNormal = mat3(m) * aNormal;
    float c = uConf[j / 4][j % 4];
    vColor = mix(uBaseColor, uLowColor, uHighlightLow * (1.0 - smoothstep(0.25, 0.55, c)));
    if (j == uSelected) vColor = vec4(1.0, 0.82, 0.25, 1.0);
    gl_Position = uViewProj * w;
}"""

    const val LINE_VS = """#version 300 es
layout(location=0) in vec3 aPos;
layout(location=1) in vec4 aColor;
uniform mat4 uViewProj;
out vec4 vColor;
void main() { vColor = aColor; gl_Position = uViewProj * vec4(aPos, 1.0); }"""

    const val LINE_FS = """#version 300 es
precision mediump float;
in vec4 vColor;
out vec4 frag;
void main() { frag = vColor; }"""
}
