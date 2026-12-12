package com.kinetrace.mmd.model

import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Vec3

/** Deform type of a vertex. SDEF is evaluated as BDEF2 plus its C/R0/R1 data (kept for the renderer). */
enum class DeformType { BDEF1, BDEF2, BDEF4, SDEF, QDEF }

enum class SphereMode { NONE, MULTIPLY, ADD, SUBTEXTURE }

class MmdMaterial(
    val name: String,
    val nameEn: String,
    val diffuse: FloatArray,     // rgba
    val specular: FloatArray,    // rgb
    val specularPower: Float,
    val ambient: FloatArray,     // rgb
    val flags: Int,
    val edgeColor: FloatArray,   // rgba
    val edgeSize: Float,
    val texture: Int,            // index into MmdModel.textures, -1 none
    val sphereTexture: Int,
    val sphereMode: SphereMode,
    val sharedToon: Boolean,
    val toon: Int,               // shared toon 0..9 or texture index (-1 none)
    val memo: String,
    val indexCount: Int
) {
    val doubleSided get() = flags and 0x01 != 0
    val groundShadow get() = flags and 0x02 != 0
    val castsSelfShadow get() = flags and 0x04 != 0
    val receivesSelfShadow get() = flags and 0x08 != 0
    val hasEdge get() = flags and 0x10 != 0
}

class MmdIkLink(val bone: Int, val hasLimit: Boolean, val min: Vec3, val max: Vec3)

class MmdIk(val target: Int, val loopCount: Int, val limitAngle: Float, val links: List<MmdIkLink>)

class MmdBone(
    val name: String,
    val nameEn: String,
    val position: Vec3,
    val parent: Int,
    val layer: Int,
    val flags: Int,
    val tailBone: Int,           // -1 if offset is used
    val tailOffset: Vec3,
    val appendParent: Int,       // -1 none
    val appendRatio: Float,
    val fixedAxis: Vec3?,
    val localX: Vec3?,
    val localZ: Vec3?,
    val ik: MmdIk?
) {
    val rotatable get() = flags and 0x0002 != 0
    val translatable get() = flags and 0x0004 != 0
    val visible get() = flags and 0x0008 != 0
    val controllable get() = flags and 0x0010 != 0
    val isIk get() = flags and 0x0020 != 0
    val appendLocal get() = flags and 0x0080 != 0
    val appendRotate get() = flags and 0x0100 != 0
    val appendTranslate get() = flags and 0x0200 != 0
    val afterPhysics get() = flags and 0x1000 != 0
}

enum class MorphPanel { SYSTEM, EYEBROW, EYE, MOUTH, OTHER }

sealed class MmdMorph(val name: String, val nameEn: String, val panel: MorphPanel) {
    class Group(name: String, nameEn: String, panel: MorphPanel, val morphs: IntArray, val weights: FloatArray, val flip: Boolean = false) : MmdMorph(name, nameEn, panel)
    class Vertex(name: String, nameEn: String, panel: MorphPanel, val vertices: IntArray, val offsets: FloatArray) : MmdMorph(name, nameEn, panel)
    class Bone(name: String, nameEn: String, panel: MorphPanel, val bones: IntArray, val translations: Array<Vec3>, val rotations: Array<Quat>) : MmdMorph(name, nameEn, panel)
    /** channel 0 = main UV, 1..4 = additional UVs; offsets are 4 floats per entry. */
    class Uv(name: String, nameEn: String, panel: MorphPanel, val channel: Int, val vertices: IntArray, val offsets: FloatArray) : MmdMorph(name, nameEn, panel)
    class Material(name: String, nameEn: String, panel: MorphPanel, val entries: List<MaterialOffset>) : MmdMorph(name, nameEn, panel)
    class Impulse(name: String, nameEn: String, panel: MorphPanel) : MmdMorph(name, nameEn, panel)
}

/** 28 floats: diffuse4 specular3 power1 ambient3 edgeColor4 edgeSize1 texture4 sphere4 toon4 */
class MaterialOffset(val material: Int, val additive: Boolean, val values: FloatArray)

enum class RigidShape { SPHERE, BOX, CAPSULE }
enum class RigidMode { FOLLOW_BONE, PHYSICS, PHYSICS_WITH_BONE }

class MmdRigidBody(
    val name: String,
    val bone: Int,
    val group: Int,
    val collisionMask: Int,
    val shape: RigidShape,
    val size: Vec3,
    val position: Vec3,
    val rotation: Vec3,          // euler radians, MMD convention (Y * X * Z)
    val mass: Float,
    val linearDamping: Float,
    val angularDamping: Float,
    val restitution: Float,
    val friction: Float,
    val mode: RigidMode
)

class MmdJoint(
    val name: String,
    val type: Int,
    val rigidA: Int,
    val rigidB: Int,
    val position: Vec3,
    val rotation: Vec3,
    val linearMin: Vec3,
    val linearMax: Vec3,
    val angularMin: Vec3,
    val angularMax: Vec3,
    val linearSpring: Vec3,
    val angularSpring: Vec3
)

class DisplayFrame(val name: String, val special: Boolean, val bones: List<Int>, val morphs: List<Int>)

/**
 * A character model in MMD semantics (PMD files are converted to the same structure on load).
 * Coordinates are MMD's native left-handed space (X right, Y up, Z forward); 1 unit ≈ 8 cm.
 */
class MmdModel(
    val format: String,
    val name: String,
    val nameEn: String,
    val comment: String,
    val commentEn: String,
    val positions: FloatArray,
    val normals: FloatArray,
    val uvs: FloatArray,
    val boneIndices: IntArray,   // 4 per vertex
    val boneWeights: FloatArray, // 4 per vertex
    val deformTypes: ByteArray,
    val sdef: FloatArray?,       // 9 per vertex (C, R0, R1) for SDEF vertices, else zeros
    val edgeScale: FloatArray,
    val indices: IntArray,       // triangles, MMD winding (clockwise front faces)
    val textures: List<String>,
    val materials: List<MmdMaterial>,
    val bones: List<MmdBone>,
    val morphs: List<MmdMorph>,
    val displayFrames: List<DisplayFrame>,
    val rigidBodies: List<MmdRigidBody>,
    val joints: List<MmdJoint>,
    /** PMD only: the 10 per-model toon texture names (toon01.bmp... by default). */
    val pmdToonNames: List<String> = emptyList()
) {
    val vertexCount get() = positions.size / 3
    val boneByName: Map<String, Int> by lazy { bones.withIndex().associate { it.value.name to it.index } }
    val morphByName: Map<String, Int> by lazy { morphs.withIndex().associate { it.value.name to it.index } }
}
