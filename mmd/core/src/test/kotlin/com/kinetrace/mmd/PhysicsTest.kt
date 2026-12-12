package com.kinetrace.mmd

import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Vec3
import com.kinetrace.mmd.anim.MmdRuntime
import com.kinetrace.mmd.anim.MotionBinding
import com.kinetrace.mmd.format.MmdLoader
import com.kinetrace.mmd.model.MmdModel
import com.kinetrace.mmd.model.RigidMode
import com.kinetrace.mmd.physics.MmdPhysics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhysicsTest {
    private class Check(val model: MmdModel, val physics: MmdPhysics) {
        val poses = FloatArray(model.rigidBodies.size * 7)
        var worstJoint = 0.0; var worstJointName = ""
        var last = DoubleArray(0)
        fun pose(i: Int): Pair<Vec3, Quat> {
            val o = i * 7
            return Vec3(poses[o].toDouble(), poses[o + 1].toDouble(), poses[o + 2].toDouble()) to
                Quat(poses[o + 6].toDouble(), poses[o + 3].toDouble(), poses[o + 4].toDouble(), poses[o + 5].toDouble())
        }
        /** Joint anchor seen from body A vs from body B: a holding joint keeps them (nearly) together. */
        fun run(label: String) {
            physics.bodyPoses(poses)
            last = DoubleArray(model.joints.size)
            assertTrue("$label: NaN", poses.all { it.isFinite() })
            for (j in model.joints) {
                if (j.rigidA !in model.rigidBodies.indices || j.rigidB !in model.rigidBodies.indices) continue
                val ra = model.rigidBodies[j.rigidA]; val rb = model.rigidBodies[j.rigidB]
                val (pa, qa) = pose(j.rigidA); val (pb, qb) = pose(j.rigidB)
                val la = MmdPhysics.eulerYxz(ra.rotation).conjugate().rotate(j.position - ra.position)
                val lb = MmdPhysics.eulerYxz(rb.rotation).conjugate().rotate(j.position - rb.position)
                val d = ((pa + qa.rotate(la)) - (pb + qb.rotate(lb))).length()
                last[model.joints.indexOf(j)] = maxOf(0.0, d - (j.linearMax - j.linearMin).length())
                // allowed travel = the joint's own linear limits
                val allow = (j.linearMax - j.linearMin).length()
                if (d - allow > worstJoint) { worstJoint = d - allow; worstJointName = "${j.name}@$label" }
            }
        }
    }

    /** PMD rigid bodies are stored relative to their bone: after conversion they must hang where they belong. */
    @Test fun mikuPmdPhysics() {
        val model = MmdLoader.loadModel(TestAssets.file("three/miku/miku_v2.pmd").readBytes())
        val rt = MmdRuntime(model)
        MmdPhysics(model).use { ph ->
            assertEquals(45, ph.bodyCount); assertEquals(27, ph.jointCount)
            rt.update(); ph.settle(rt, 2f)
            val c = Check(model, ph)
            for (f in 0 until 60) { rt.update(ph, 1f / 60f); c.run("rest$f") }
            val sorted = c.last.sorted()
            println("miku rest: joint separation p50 %.4f max %.4f (${c.worstJointName})".format(sorted[sorted.size / 2], c.worstJoint))
            assertTrue(c.worstJoint < 0.5)
            // dynamic bodies start on their bones: the first simulated frame barely moves them
            val fresh = MmdRuntime(model); fresh.update()
            MmdPhysics(model).use { p2 ->
                p2.reset(fresh); fresh.update(p2, 1f / 60f)
                val stiff = MmdRuntime(model); stiff.update()
                val jump = model.rigidBodies.filter { it.bone >= 0 }.maxOf { (fresh.worldPos[it.bone] - stiff.worldPos[it.bone]).length() }
                println("miku first-step displacement %.4f".format(jump))
                assertTrue("bodies not aligned with bones: $jump", jump < 0.1)
            }
            val motion = MmdLoader.loadMotion(TestAssets.file("three/vmds/wavefile_v2.vmd").readBytes())
            val bind = MotionBinding(model, motion)
            for (f in 0 until 600) { bind.apply(f.toFloat(), rt); rt.update(ph, 1f / 30f); c.run("dance$f") }
            assertTrue("miku dance tears: ${c.worstJoint}", c.worstJoint < 2.5)
        }
    }

    @Test fun tetoSettlesAndDances() {
        val model = MmdLoader.loadModel(TestAssets.file("teto/Kasane Teto SV_TEX.pmx").readBytes())
        val rt = MmdRuntime(model)
        MmdPhysics(model).use { ph ->
            assertEquals(130, ph.bodyCount); assertEquals(198, ph.jointCount)
            rt.update()
            ph.settle(rt, 2f)
            val c = Check(model, ph)
            // rest: hold still for 3 s, bodies must come to rest close to where they hang
            val hairTip = model.boneByName.keys.filter { it.contains("髪") }.mapNotNull { model.boneByName[it] }
            var maxMove = 0.0
            var prev: List<Vec3>? = null
            var settled = 0.0
            for (f in 0 until 180) {
                rt.update(ph, 1f / 60f)
                if (f == 120) { settled = c.worstJoint; c.worstJoint = 0.0 }
                c.run("rest$f")
                val now = hairTip.map { rt.worldPos[it] }
                if (f > 120 && prev != null) maxMove = maxOf(maxMove, now.zip(prev).maxOf { (a, b) -> (a - b).length() })
                prev = now
            }
            println("rest: worst joint separation while settling %.4f, after 2 s %.4f (${c.worstJointName}), hair jitter per frame after 2 s %.5f".format(settled, c.worstJoint, maxMove))
            assertTrue("joints separate while settling: $settled", settled < 0.5)
            val p95 = c.last.sorted()[(c.last.size * 95) / 100]
            println("rest: 95th percentile joint separation %.4f".format(p95))
            assertTrue("joints separate at rest: p95=$p95", p95 < 0.1)
            assertTrue("a joint tears at rest: ${c.worstJoint}", c.worstJoint < 0.5)
            c.worstJoint = 0.0
            assertTrue("hair keeps moving at rest: $maxMove", maxMove < 0.01)

            // dance: 40 s of wavefile at 30 fps
            val motion = MmdLoader.loadMotion(TestAssets.file("three/vmds/wavefile_v2.vmd").readBytes())
            val bind = MotionBinding(model, motion)
            bind.apply(0f, rt); rt.update(); ph.reset(rt); ph.settle(rt, 1f)
            val noPhys = MmdRuntime(model)
            var maxDiff = 0.0
            var worstBelowGround = 0.0
            val dyn = model.rigidBodies.withIndex().filter { it.value.mode != RigidMode.FOLLOW_BONE && it.value.bone >= 0 }.map { it.value.bone }
            val all = ArrayList<Double>()
            for (f in 0 until 1200) {
                bind.apply(f.toFloat(), rt); rt.update(ph, 1f / 30f)
                c.run("dance$f")
                all.addAll(c.last.toList())
                if (f % 30 == 0) {
                    bind.apply(f.toFloat(), noPhys); noPhys.update()
                    maxDiff = maxOf(maxDiff, dyn.maxOf { (rt.worldPos[it] - noPhys.worldPos[it]).length() })
                }
                for (b in dyn) worstBelowGround = minOf(worstBelowGround, rt.worldPos[b].y)
                for (i in 0 until rt.boneCount) assertTrue("bone NaN at $f", rt.worldPos[i].isFinite())
            }
            all.sort()
            val p99 = all[all.size * 99 / 100]
            println("dance: joint separation p50 %.4f p99 %.4f max %.4f (${c.worstJointName}); physics moves bones up to %.2f; lowest dynamic bone y %.2f"
                .format(all[all.size / 2], p99, c.worstJoint, maxDiff, worstBelowGround))
            assertTrue("joints stretch in dance: p99=$p99", p99 < 0.5)
            assertTrue("a joint tears or explodes: ${c.worstJoint}", c.worstJoint < 2.5)
            assertTrue("physics has no effect", maxDiff > 0.5)
            assertTrue("bodies fell through the floor", worstBelowGround > -1.0)
        }
    }
}
