package com.kinetrace.stage.render

/**
 * GLSL ES 3.00 shaders. Skinning (BDEF1/2/4, SDEF; QDEF is blended linearly) reads per-bone 3x4 matrices and
 * rotation quaternions from a float texture, so models with any number of bones fit. The model is posed in
 * MMD's left-handed space and mirrored on Z here; the renderer then treats clockwise triangles as front faces.
 *
 * Material shading follows MMD's model: colour = clamp(diffuse·light + ambient) × texture, sphere map
 * (multiply/add), toon ramp looked up with N·L (and the self-shadow term), plus Blinn specular.
 */
object Shaders {
    private const val SKIN = """
layout(location=0) in vec3 aPos;
layout(location=1) in vec3 aNormal;
layout(location=2) in vec2 aUv;
layout(location=3) in ivec4 aBones;
layout(location=4) in vec4 aWeights;
layout(location=5) in vec4 aInfo;
layout(location=6) in vec3 aSdefC;
layout(location=7) in vec3 aSdefR0;
layout(location=8) in vec3 aSdefR1;
uniform highp sampler2D uBones;
vec3 bx(int b, vec3 p) {
    vec4 r0 = texelFetch(uBones, ivec2(0, b), 0); vec4 r1 = texelFetch(uBones, ivec2(1, b), 0); vec4 r2 = texelFetch(uBones, ivec2(2, b), 0);
    return vec3(dot(r0.xyz, p) + r0.w, dot(r1.xyz, p) + r1.w, dot(r2.xyz, p) + r2.w);
}
vec3 br(int b, vec3 n) {
    vec4 r0 = texelFetch(uBones, ivec2(0, b), 0); vec4 r1 = texelFetch(uBones, ivec2(1, b), 0); vec4 r2 = texelFetch(uBones, ivec2(2, b), 0);
    return vec3(dot(r0.xyz, n), dot(r1.xyz, n), dot(r2.xyz, n));
}
mat3 qmat(vec4 q) {
    float x = q.x, y = q.y, z = q.z, w = q.w;
    return mat3(1.0 - 2.0*(y*y + z*z), 2.0*(x*y + w*z), 2.0*(x*z - w*y),
                2.0*(x*y - w*z), 1.0 - 2.0*(x*x + z*z), 2.0*(y*z + w*x),
                2.0*(x*z + w*y), 2.0*(y*z - w*x), 1.0 - 2.0*(x*x + y*y));
}
void skin(out vec3 pos, out vec3 nrm) {
    int t = int(aInfo.x + 0.5);
    if (t == 3) {
        int b0 = aBones.x; int b1 = aBones.y; float w0 = aWeights.x; float w1 = aWeights.y;
        vec4 q0 = texelFetch(uBones, ivec2(3, b0), 0); vec4 q1 = texelFetch(uBones, ivec2(3, b1), 0);
        if (dot(q0, q1) < 0.0) q1 = -q1;
        mat3 m = qmat(normalize(q0 * w0 + q1 * w1));
        vec3 rw = aSdefR0 * w0 + aSdefR1 * w1;
        vec3 cr0 = (aSdefC + (aSdefC + aSdefR0 - rw)) * 0.5;
        vec3 cr1 = (aSdefC + (aSdefC + aSdefR1 - rw)) * 0.5;
        pos = m * (aPos - aSdefC) + bx(b0, cr0) * w0 + bx(b1, cr1) * w1;
        nrm = m * aNormal;
    } else {
        pos = vec3(0.0); nrm = vec3(0.0);
        for (int i = 0; i < 4; i++) {
            float w = aWeights[i];
            if (w > 0.0) { int b = aBones[i]; pos += bx(b, aPos) * w; nrm += br(b, aNormal) * w; }
        }
    }
    pos.z = -pos.z; nrm.z = -nrm.z;
}
"""

    const val MODEL_VS = "#version 300 es\n" + SKIN + """
uniform mat4 uViewProj;
uniform mat4 uLightVP;
out vec3 vWorld; out vec3 vNormal; out vec2 vUv; out vec4 vShadow;
void main() {
    vec3 p; vec3 n; skin(p, n);
    vWorld = p; vNormal = n; vUv = aUv;
    vShadow = uLightVP * vec4(p, 1.0);
    gl_Position = uViewProj * vec4(p, 1.0);
}"""

    const val MODEL_FS = """#version 300 es
precision highp float;
in vec3 vWorld; in vec3 vNormal; in vec2 vUv; in vec4 vShadow;
uniform vec4 uDiffuse; uniform vec3 uAmbient; uniform vec3 uSpecular; uniform float uSpecPower;
uniform vec3 uLightColor; uniform vec3 uLightDir; uniform vec3 uEye; uniform mat4 uView;
uniform sampler2D uTex; uniform sampler2D uSphere; uniform sampler2D uToon;
uniform int uUseTex; uniform int uSphereMode; uniform int uUseToon;
uniform vec4 uTexMul; uniform vec4 uTexAdd; uniform vec4 uSphMul; uniform vec4 uSphAdd; uniform vec4 uToonMul; uniform vec4 uToonAdd;
uniform highp sampler2DShadow uShadowMap; uniform int uSelfShadow; uniform float uShadowTexel;
uniform int uDebug;
out vec4 fragColor;
vec3 factors(vec3 c, vec4 m, vec4 a) {
    c = mix(vec3(1.0), c * m.rgb, m.a);
    return clamp(c + (c - vec3(1.0)) * a.a, 0.0, 1.0) + a.rgb;
}
float shadowFactor() {
    vec3 p = vShadow.xyz / vShadow.w * 0.5 + 0.5;
    if (p.x <= 0.0 || p.x >= 1.0 || p.y <= 0.0 || p.y >= 1.0 || p.z >= 1.0) return 1.0;
    float s = 0.0; float d = p.z - 0.0015;
    for (int y = -1; y <= 1; y++) for (int x = -1; x <= 1; x++)
        s += texture(uShadowMap, vec3(p.xy + vec2(float(x), float(y)) * uShadowTexel, d));
    return s / 9.0;
}
void main() {
    vec3 n = normalize(vNormal);
    if (!gl_FrontFacing) n = -n;
    vec3 L = normalize(-uLightDir);
    vec3 E = normalize(uEye - vWorld);
    vec3 color = clamp(uDiffuse.rgb * uLightColor + uAmbient, 0.0, 1.0);
    float alpha = uDiffuse.a;
    if (uUseTex == 1) { vec4 t = texture(uTex, vUv); color *= factors(t.rgb, uTexMul, uTexAdd); alpha *= t.a; }
    if (alpha < 0.002) discard;
    if (uSphereMode == 1 || uSphereMode == 2) {
        vec3 vn = normalize(mat3(uView) * n);
        vec3 s = factors(texture(uSphere, vec2(vn.x * 0.5 + 0.5, 0.5 - vn.y * 0.5)).rgb, uSphMul, uSphAdd);
        if (uSphereMode == 1) color *= s; else color += s;
    }
    float lit = dot(n, L);
    if (uSelfShadow == 1) lit = mix(-1.0, lit, shadowFactor());
    if (uUseToon == 1) color *= factors(texture(uToon, vec2(0.5, clamp(0.5 - lit * 0.5, 0.02, 0.98))).rgb, uToonMul, uToonAdd);
    if (uSpecPower > 0.0) {
        vec3 h = normalize(E + L);
        color += pow(max(dot(h, n), 0.0), uSpecPower) * uSpecular * uLightColor;
    }
    fragColor = vec4(color, alpha);
    if (uDebug == 1) fragColor = vec4(vec3(dot(n, L) * 0.5 + 0.5), 1.0);
    else if (uDebug == 2) fragColor = vec4(vec3(uSelfShadow == 1 ? shadowFactor() : 1.0), 1.0);
    else if (uDebug == 3) fragColor = vec4(n * 0.5 + 0.5, 1.0);
}"""

    /** Outline: back faces pushed out along the screen-space normal by a constant number of pixels. */
    const val EDGE_VS = "#version 300 es\n" + SKIN + """
uniform mat4 uViewProj; uniform vec2 uScreen; uniform float uEdgeSize;
void main() {
    vec3 p; vec3 n; skin(p, n);
    vec4 c = uViewProj * vec4(p, 1.0);
    vec2 sn = (uViewProj * vec4(n, 0.0)).xy;
    float l = length(sn);
    if (l > 1e-6) c.xy += sn / l * (uEdgeSize * aInfo.y) * 2.0 / uScreen * c.w;
    gl_Position = c;
}"""
    const val EDGE_FS = """#version 300 es
precision mediump float;
uniform vec4 uEdgeColor; out vec4 fragColor;
void main() { fragColor = uEdgeColor; }"""

    /** Planar ground shadow: geometry squashed onto y = 0 along the light. */
    const val GROUND_VS = "#version 300 es\n" + SKIN + """
uniform mat4 uViewProj; uniform vec3 uLightDir;
void main() {
    vec3 p; vec3 n; skin(p, n);
    vec3 d = uLightDir; if (d.y > -0.05) d.y = -0.05;
    p = p - d * (p.y / d.y); p.y = 0.01;
    gl_Position = uViewProj * vec4(p, 1.0);
}"""
    const val FLAT_FS = """#version 300 es
precision mediump float;
uniform vec4 uColor; out vec4 fragColor;
void main() { fragColor = uColor; }"""

    /** Self-shadow depth map from the light. */
    const val DEPTH_VS = "#version 300 es\n" + SKIN + """
uniform mat4 uLightVP; out vec2 vUv;
void main() { vec3 p; vec3 n; skin(p, n); vUv = aUv; gl_Position = uLightVP * vec4(p, 1.0); }"""
    const val DEPTH_FS = """#version 300 es
precision mediump float;
in vec2 vUv; uniform sampler2D uTex; uniform int uUseTex; uniform float uAlpha; out vec4 fragColor;
void main() { float a = uAlpha; if (uUseTex == 1) a *= texture(uTex, vUv).a; if (a < 0.5) discard; fragColor = vec4(1.0); }"""

    /** Lines and flat geometry (floor, grid, physics overlay). */
    const val LINE_VS = """#version 300 es
layout(location=0) in vec3 aPos;
uniform mat4 uMvp;
void main() { gl_Position = uMvp * vec4(aPos, 1.0); }"""
}
