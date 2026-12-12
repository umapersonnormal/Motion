package com.kinetrace.stage.engine

import com.kinetrace.core.math.Vec3
import com.kinetrace.mmd.anim.CameraPose
import com.kinetrace.mmd.anim.CameraSampler
import com.kinetrace.mmd.anim.LightState
import com.kinetrace.mmd.anim.MmdRuntime
import com.kinetrace.mmd.anim.MotionBinding
import com.kinetrace.mmd.format.MmdMotion
import com.kinetrace.mmd.model.MmdModel
import com.kinetrace.mmd.physics.MmdPhysics
import com.kinetrace.stage.render.ModelGpu
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/** A model placed on the stage. Everything here is touched only on the GL thread (except the immutable fields). */
class StageModel(
    val id: Long,
    val file: File,
    val model: MmdModel,
    /** Model texture index -> file on disk (null = missing). */
    val textureFiles: List<File?>,
) {
    val runtime = MmdRuntime(model)
    val physics: MmdPhysics? = if (model.rigidBodies.isNotEmpty()) MmdPhysics(model) else null
    var motion: MotionBinding? = null
    var motionName: String? = null
    var gpu: ModelGpu? = null
    var visible = true
    /** Manual morph weights (used for morphs the motion does not animate). */
    val manualMorphs = FloatArray(model.morphs.size)
    val missingTextures: List<String> get() = model.textures.filterIndexed { i, _ -> textureFiles.getOrNull(i) == null }
    val unboundBones: Int get() = motion?.unboundBoneNames?.size ?: 0

    fun release() { physics?.close() }
}

/** UI-facing settings; plain volatile fields read by the GL thread every frame. */
class StageSettings {
    @Volatile var physicsEnabled = true
    @Volatile var showRigidBodies = false
    @Volatile var showJoints = false
    @Volatile var groundShadow = true
    @Volatile var selfShadow = true
    @Volatile var edges = true
    @Volatile var edgeScale = 1f
    @Volatile var showFloor = true
    @Volatile var darkBackground = true
    @Volatile var useMotionCamera = true
    @Volatile var useMotionLight = true
    /** MMD light: direction the light travels (MMD space) and colour. */
    @Volatile var lightDir = Vec3(-0.5, -1.0, 0.5)
    @Volatile var lightColor = Vec3(154 / 255.0, 154 / 255.0, 154 / 255.0)
    @Volatile var gravity = 98f
    @Volatile var loop = true
    @Volatile var speed = 1f
}

/**
 * The scene: models with their motions, an optional camera/light motion and the playback clock (30 frames per
 * second, as in MMD). Owned by the GL thread; the UI talks to it through [StageController].
 */
class Stage {
    /** Fair lock: the GL thread takes it for every frame, the UI and loaders must still get their turn. */
    val lock = java.util.concurrent.locks.ReentrantLock(true)
    inline fun <T> locked(block: () -> T): T { lock.lock(); try { return block() } finally { lock.unlock() } }

    val settings = StageSettings()
    val models = ArrayList<StageModel>()
    var cameraMotion: MmdMotion? = null
    var cameraMotionName: String? = null

    var frame = 0f
    var playing = false
    /** Physics must be re-seeded from the pose (after load, seek, loop). */
    var physicsDirty = true
    var audioClock: (() -> Float?)? = null

    val maxFrame: Int get() = maxOf(models.maxOfOrNull { it.motion?.motion?.maxFrame ?: 0 } ?: 0, cameraMotion?.maxFrame ?: 0)

    companion object { private val ids = AtomicLong(1); fun nextId() = ids.getAndIncrement() }

    /** Advances the clock by [dt] seconds of wall time and poses every model (motion, morphs, IK, physics). */
    fun step(dt: Float) {
        val s = settings
        val max = maxFrame
        if (playing) {
            val audioFrame = audioClock?.invoke()
            frame = audioFrame ?: (frame + dt * 30f * s.speed)
            if (frame > max) {
                if (s.loop && max > 0) { frame = 0f; physicsDirty = true }
                else { frame = max.toFloat(); playing = false }
            }
        }
        val simDt = if (playing) dt * s.speed else dt
        for (m in models) {
            val rt = m.runtime
            val bind = m.motion
            if (bind != null) bind.apply(frame, rt) else rt.resetPose()
            for (i in m.manualMorphs.indices) if (bind == null || !bind.hasMorphTrack(i)) rt.morphWeights[i] = m.manualMorphs[i]
            val ph = m.physics
            if (ph != null && s.physicsEnabled) {
                ph.gravity = s.gravity
                if (physicsDirty) {
                    rt.update()
                    ph.settle(rt, 0.6f)
                }
                rt.update(ph, simDt)
            } else rt.update()
        }
        physicsDirty = false
    }

    fun seek(f: Float) { frame = f.coerceIn(0f, maxFrame.toFloat()); physicsDirty = true }

    fun camera(): CameraPose? {
        val cm = cameraMotion ?: return null
        if (!settings.useMotionCamera || cm.camera.isEmpty()) return null
        return CameraSampler.sample(cm.camera, frame)
    }

    fun light(): LightState {
        val cm = cameraMotion
        if (settings.useMotionLight && cm != null && cm.light.isNotEmpty()) return CameraSampler.sampleLight(cm.light, frame)
        return LightState(settings.lightColor, settings.lightDir)
    }

    /** Centre and radius of what is on stage (for the shadow map and camera framing). */
    fun bounds(): Pair<Vec3, Double> {
        var n = 0; var c = Vec3.ZERO
        for (m in models) if (m.visible) for (p in m.runtime.worldPos) { c += p; n++ }
        if (n == 0) return Vec3(0.0, 10.0, 0.0) to 15.0
        c = c / n.toDouble()
        var r = 0.0
        for (m in models) if (m.visible) for (p in m.runtime.worldPos) r = maxOf(r, (p - c).length())
        return c to (r + 4.0)
    }
}
