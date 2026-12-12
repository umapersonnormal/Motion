package com.kinetrace.mmd.physics

import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Quaternion
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.physics.bullet.Bullet
import com.badlogic.gdx.physics.bullet.collision.btBoxShape
import com.badlogic.gdx.physics.bullet.collision.btBroadphaseInterface
import com.badlogic.gdx.physics.bullet.collision.btCapsuleShape
import com.badlogic.gdx.physics.bullet.collision.btCollisionDispatcher
import com.badlogic.gdx.physics.bullet.collision.btCollisionObject
import com.badlogic.gdx.physics.bullet.collision.btCollisionShape
import com.badlogic.gdx.physics.bullet.collision.btDbvtBroadphase
import com.badlogic.gdx.physics.bullet.collision.btDefaultCollisionConfiguration
import com.badlogic.gdx.physics.bullet.collision.btSphereShape
import com.badlogic.gdx.physics.bullet.collision.btStaticPlaneShape
import com.badlogic.gdx.physics.bullet.dynamics.btDiscreteDynamicsWorld
import com.badlogic.gdx.physics.bullet.dynamics.btGeneric6DofSpringConstraint
import com.badlogic.gdx.physics.bullet.dynamics.btRigidBody
import com.badlogic.gdx.physics.bullet.dynamics.btSequentialImpulseConstraintSolver
import com.badlogic.gdx.physics.bullet.linearmath.btDefaultMotionState
import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Vec3
import com.kinetrace.mmd.anim.MmdRuntime
import com.kinetrace.mmd.anim.PhysicsHook
import com.kinetrace.mmd.model.MmdModel
import com.kinetrace.mmd.model.RigidMode
import com.kinetrace.mmd.model.RigidShape

/**
 * Rigid-body simulation of an MMD model with Bullet (zlib licence, through libGDX's gdx-bullet wrapper).
 *
 * MMD semantics: bodies either follow their bone (kinematic), drive their bone (dynamic), or drive only the
 * bone's rotation (dynamic + bone position). Joints are 6-DOF springs with linear/angular limits. Collision
 * group n is bit n, and the model's 16-bit mask lists the groups a body collides with. Units are MMD's
 * (gravity 98 ≈ 9.8 m/s² at 1 unit = 10 cm), stepped at a fixed 60 Hz, with a ground plane at y = 0.
 */
class MmdPhysics(private val model: MmdModel) : PhysicsHook, AutoCloseable {
    companion object {
        @Volatile private var initialised = false
        fun ensureInit() { if (!initialised) synchronized(this) { if (!initialised) { Bullet.init(); initialised = true } } }

        /** Rotation of rigid bodies and joints: R = Ry · Rx · Rz (MMD convention). */
        fun eulerYxz(r: Vec3): Quat = Quat.axisAngle(Vec3.UNIT_Y, r.y) * Quat.axisAngle(Vec3.UNIT_X, r.x) * Quat.axisAngle(Vec3.UNIT_Z, r.z)
    }

    init { ensureInit() }

    private val config = btDefaultCollisionConfiguration()
    private val dispatcher = btCollisionDispatcher(config)
    private val broadphase: btBroadphaseInterface = btDbvtBroadphase()
    private val solver = btSequentialImpulseConstraintSolver()
    private val world = btDiscreteDynamicsWorld(dispatcher, broadphase, solver, config)

    private val shapes = ArrayList<btCollisionShape>()
    private val states = ArrayList<btDefaultMotionState>()
    private val bodies = ArrayList<btRigidBody?>()
    private val joints = ArrayList<btGeneric6DofSpringConstraint>()
    private val groundShape = btStaticPlaneShape(Vector3(0f, 1f, 0f), 0f)
    private val groundState = btDefaultMotionState(Matrix4())
    private val ground = btRigidBody(0f, groundState, groundShape)

    /** Body pose relative to its bone (bone rest frame has no rotation). */
    private val offsetPos = ArrayList<Vec3>()
    private val offsetRot = ArrayList<Quat>()
    private val boneOf = IntArray(model.rigidBodies.size) { model.rigidBodies[it].bone.takeIf { b -> b in model.bones.indices } ?: -1 }

    override val drivenBones = BooleanArray(model.bones.size)

    var enabled = true
    var gravity: Float = 98f
        set(v) { field = v; world.gravity = Vector3(0f, -v, 0f) }
    /** Solver sub-step frequency; MMD uses 60 Hz. */
    var fixedStep = 1f / 60f
    var maxSubSteps = 5
    var groundEnabled = true
        set(v) { if (v != field) { field = v; if (v) world.addRigidBody(ground, 1 shl 15, 0xFFFF) else world.removeRigidBody(ground) } }

    private val m4 = Matrix4(); private val q4 = Quaternion(); private val v3 = Vector3()

    val bodyCount get() = bodies.count { it != null }
    val jointCount get() = joints.size

    init {
        world.gravity = Vector3(0f, -gravity, 0f)
        ground.friction = 0.5f; ground.restitution = 0f
        world.addRigidBody(ground, 1 shl 15, 0xFFFF)
        for ((i, rb) in model.rigidBodies.withIndex()) {
            val shape: btCollisionShape = when (rb.shape) {
                RigidShape.SPHERE -> btSphereShape(maxOf(rb.size.x.toFloat(), 1e-3f))
                RigidShape.BOX -> btBoxShape(Vector3(maxOf(rb.size.x.toFloat(), 1e-3f), maxOf(rb.size.y.toFloat(), 1e-3f), maxOf(rb.size.z.toFloat(), 1e-3f)))
                RigidShape.CAPSULE -> btCapsuleShape(maxOf(rb.size.x.toFloat(), 1e-3f), maxOf(rb.size.y.toFloat(), 1e-3f))
            }
            shapes.add(shape)
            val rot = eulerYxz(rb.rotation)
            val b = boneOf[i]
            val bonePos = if (b >= 0) model.bones[b].position else Vec3.ZERO
            offsetPos.add(rb.position - bonePos); offsetRot.add(rot)
            val dynamic = rb.mode != RigidMode.FOLLOW_BONE
            val mass = if (dynamic) maxOf(rb.mass, 1e-4f) else 0f
            val inertia = Vector3()
            if (mass > 0f) shape.calculateLocalInertia(mass, inertia)
            val st = btDefaultMotionState(toMatrix(rb.position, rot))
            states.add(st)
            val body = btRigidBody(mass, st, shape, inertia)
            body.setDamping(rb.linearDamping, rb.angularDamping)
            body.restitution = rb.restitution
            body.friction = rb.friction
            body.activationState = 4 // DISABLE_DEACTIVATION
            body.setSleepingThresholds(0.01f, Math.toRadians(0.1).toFloat())
            if (!dynamic) body.collisionFlags = body.collisionFlags or btCollisionObject.CollisionFlags.CF_KINEMATIC_OBJECT
            world.addRigidBody(body, 1 shl rb.group.coerceIn(0, 15), rb.collisionMask and 0xFFFF)
            bodies.add(body)
            if (dynamic && b >= 0) drivenBones[b] = true
        }
        for (j in model.joints) {
            val a = bodies.getOrNull(j.rigidA) ?: continue
            val b = bodies.getOrNull(j.rigidB) ?: continue
            if (j.rigidA == j.rigidB) continue
            val jr = eulerYxz(j.rotation)
            val ra = model.rigidBodies[j.rigidA]; val rbb = model.rigidBodies[j.rigidB]
            val frameA = localFrame(ra.position, eulerYxz(ra.rotation), j.position, jr)
            val frameB = localFrame(rbb.position, eulerYxz(rbb.rotation), j.position, jr)
            val c = btGeneric6DofSpringConstraint(a, b, frameA, frameB, true)
            c.setLinearLowerLimit(j.linearMin.gdx()); c.setLinearUpperLimit(j.linearMax.gdx())
            c.setAngularLowerLimit(j.angularMin.gdx()); c.setAngularUpperLimit(j.angularMax.gdx())
            val ls = j.linearSpring; val asp = j.angularSpring
            for (k in 0..2) {
                val lk = when (k) { 0 -> ls.x; 1 -> ls.y; else -> ls.z }.toFloat()
                if (lk != 0f) { c.enableSpring(k, true); c.setStiffness(k, lk) }
                val ak = when (k) { 0 -> asp.x; 1 -> asp.y; else -> asp.z }.toFloat()
                if (ak != 0f) { c.enableSpring(k + 3, true); c.setStiffness(k + 3, ak) }
            }
            world.addConstraint(c, false)
            joints.add(c)
        }
    }

    private fun Vec3.gdx() = Vector3(x.toFloat(), y.toFloat(), z.toFloat())

    private fun toMatrix(p: Vec3, q: Quat, out: Matrix4 = Matrix4()): Matrix4 =
        out.set(p.x.toFloat(), p.y.toFloat(), p.z.toFloat(), q.x.toFloat(), q.y.toFloat(), q.z.toFloat(), q.w.toFloat())

    /** Joint frame expressed in the body's local frame. */
    private fun localFrame(bodyPos: Vec3, bodyRot: Quat, jointPos: Vec3, jointRot: Quat): Matrix4 {
        val inv = bodyRot.conjugate()
        return toMatrix(inv.rotate(jointPos - bodyPos), (inv * jointRot).normalized())
    }

    /** World pose of body [i] when its bone has world transform ([bp], [bq]). */
    private fun bodyPoseFromBone(i: Int, rt: MmdRuntime): Pair<Vec3, Quat> {
        val b = boneOf[i]
        if (b < 0) return model.rigidBodies[i].position to offsetRot[i]
        val bq = rt.worldRot[b]
        return (rt.worldPos[b] + bq.rotate(offsetPos[i])) to (bq * offsetRot[i]).normalized()
    }

    /** Puts every body where the current pose says it should be, with no velocity (after load / seek). */
    fun reset(rt: MmdRuntime) {
        for ((i, body) in bodies.withIndex()) {
            body ?: continue
            val (p, q) = bodyPoseFromBone(i, rt)
            toMatrix(p, q, m4)
            body.worldTransform = m4
            body.setCenterOfMassTransform(m4)
            body.interpolationWorldTransform = m4
            states[i].setWorldTransform(m4)
            body.linearVelocity = Vector3.Zero; body.angularVelocity = Vector3.Zero
            body.interpolationLinearVelocity = Vector3.Zero; body.interpolationAngularVelocity = Vector3.Zero
            body.clearForces()
            kinPrevPos[i] = p; kinPrevRot[i] = q
        }
        world.clearForces()
        timeDebt = 0f
    }

    /** Lets the model settle in its current pose (MMD does this when physics is turned on). */
    fun settle(rt: MmdRuntime, seconds: Float = 1f) {
        reset(rt)
        var t = 0f
        while (t < seconds) { simulate(rt, fixedStep); t += fixedStep }
    }

    override fun step(rt: MmdRuntime, dt: Float) {
        if (!enabled) { writeKinematicOnly(rt); return }
        simulate(rt, dt)
        writeBones(rt)
    }

    private val kinPrevPos = arrayOfNulls<Vec3>(model.rigidBodies.size)
    private val kinPrevRot = arrayOfNulls<Quat>(model.rigidBodies.size)
    private var timeDebt = 0f

    /**
     * Advances the world by [dt] in fixed sub-steps. Bone-following bodies are moved along the path from their
     * previous to their current pose over the sub-steps, instead of jumping there at once, so fast motion does
     * not yank the chains hanging from them.
     */
    private fun simulate(rt: MmdRuntime, dt: Float) {
        timeDebt += dt.coerceIn(0f, 0.25f)
        val n = minOf((timeDebt / fixedStep + 1e-3f).toInt(), maxSubSteps)
        if (n <= 0) return
        timeDebt = if (n == maxSubSteps) 0f else timeDebt - n * fixedStep
        val kin = model.rigidBodies.indices.filter { bodies[it] != null && model.rigidBodies[it].mode == RigidMode.FOLLOW_BONE }
        val target = kin.map { bodyPoseFromBone(it, rt) }
        for (s in 1..n) {
            val t = s.toDouble() / n
            for ((k, i) in kin.withIndex()) {
                val (p, q) = target[k]
                val pp = kinPrevPos[i] ?: p; val pq = kinPrevRot[i] ?: q
                states[i].setWorldTransform(toMatrix(pp.lerp(p, t), Quat.slerp(pq, q, t), m4))
            }
            world.stepSimulation(fixedStep, 0, fixedStep)
        }
        for ((k, i) in kin.withIndex()) { kinPrevPos[i] = target[k].first; kinPrevRot[i] = target[k].second }
    }

    /** With physics off, dynamic bones simply keep their animated pose. */
    private fun writeKinematicOnly(rt: MmdRuntime) { /* bones already posed by the animation */ }

    private fun writeBones(rt: MmdRuntime) {
        // parents before children so PHYSICS_WITH_BONE positions follow moved parents
        val order = model.rigidBodies.indices.filter { boneOf[it] >= 0 && model.rigidBodies[it].mode != RigidMode.FOLLOW_BONE }
            .sortedBy { depth(boneOf[it]) }
        for (i in order) {
            val body = bodies[i] ?: continue
            body.getWorldTransform(m4)
            m4.getTranslation(v3); m4.getRotation(q4, true)
            val bp = Vec3(v3.x.toDouble(), v3.y.toDouble(), v3.z.toDouble())
            val bq = Quat(q4.w.toDouble(), q4.x.toDouble(), q4.y.toDouble(), q4.z.toDouble()).normalized()
            if (!bp.isFinite() || !bq.w.isFinite()) continue
            val boneRot = (bq * offsetRot[i].conjugate()).normalized()
            val b = boneOf[i]
            if (model.rigidBodies[i].mode == RigidMode.PHYSICS) {
                rt.worldRot[b] = boneRot
                rt.worldPos[b] = bp - boneRot.rotate(offsetPos[i])
            } else {
                // rotation from the simulation, position from the (possibly moved) parent chain
                val p = model.bones[b].parent
                if (p in model.bones.indices) rt.worldPos[b] = rt.worldPos[p] + rt.worldRot[p].rotate(model.bones[b].position - model.bones[p].position + rt.localT[b])
                rt.worldRot[b] = boneRot
            }
        }
    }

    private val depthCache = IntArray(model.bones.size) { -1 }
    private fun depth(b: Int): Int {
        if (depthCache[b] >= 0) return depthCache[b]
        var d = 0; var p = model.bones[b].parent; var guard = 0
        while (p in model.bones.indices && guard++ < 512) { d++; p = model.bones[p].parent }
        depthCache[b] = d; return d
    }

    /** World pose of every body (for the debug overlay): position + quaternion (x, y, z, w), 7 floats each. */
    fun bodyPoses(out: FloatArray) {
        for ((i, body) in bodies.withIndex()) {
            body ?: continue
            body.getWorldTransform(m4); m4.getTranslation(v3); m4.getRotation(q4, true)
            val o = i * 7
            out[o] = v3.x; out[o + 1] = v3.y; out[o + 2] = v3.z; out[o + 3] = q4.x; out[o + 4] = q4.y; out[o + 5] = q4.z; out[o + 6] = q4.w
        }
    }

    override fun close() {
        for (c in joints) { world.removeConstraint(c); c.dispose() }
        for (b in bodies) b?.let { world.removeRigidBody(it); it.dispose() }
        world.removeRigidBody(ground); ground.dispose(); groundState.dispose(); groundShape.dispose()
        states.forEach { it.dispose() }; shapes.forEach { it.dispose() }
        world.dispose(); solver.dispose(); broadphase.dispose(); dispatcher.dispose(); config.dispose()
    }
}
