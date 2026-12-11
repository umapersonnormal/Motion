package com.kinetrace.core

import com.kinetrace.core.ik.TwoBoneIK
import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class InverseKinematicsTest {
    @Test fun twoBoneReachesReachableTargets() {
        val rnd = Random(3)
        var worst = 0.0
        repeat(2000) {
            val ra = Quat(rnd.nextGaussian(), rnd.nextGaussian(), rnd.nextGaussian(), rnd.nextGaussian()).normalized()
            val bendAxis = Vec3(1.0, 0.0, 0.0)
            val rbLocal = Quat.axisAngle(bendAxis, 0.2 + rnd.nextDouble() * 2.0)
            val rb = ra * rbLocal
            val l1 = 0.3 + rnd.nextDouble() * 0.2; val l2 = 0.3 + rnd.nextDouble() * 0.2
            val a = Vec3(rnd.nextGaussian(), rnd.nextGaussian(), rnd.nextGaussian())
            val b = a + ra.rotate(Vec3(0.0, -l1, 0.0))
            val c = b + rb.rotate(Vec3(0.0, -l2, 0.0))
            // target inside the reachable shell
            val dir = Vec3(rnd.nextGaussian(), rnd.nextGaussian(), rnd.nextGaussian()).normalized()
            val dist = kotlin.math.abs(l1 - l2) + 0.05 + rnd.nextDouble() * (l1 + l2 - kotlin.math.abs(l1 - l2) - 0.1)
            val t = a + dir * dist
            val sol = TwoBoneIK.solve(a, b, c, ra, rb, t)
            val b2 = a + sol.rootRotation.rotate(Vec3(0.0, -l1, 0.0))
            val c2 = b2 + sol.midRotation.rotate(Vec3(0.0, -l2, 0.0))
            worst = maxOf(worst, (c2 - t).length())
            assertTrue(sol.reached)
        }
        assertTrue("worst IK error $worst", worst < 1e-6)
    }

    @Test fun unreachableTargetIsApproachedAlongDirection() {
        val a = Vec3.ZERO; val ra = Quat.IDENTITY
        val rb = Quat.axisAngle(Vec3.UNIT_X, 0.5)
        val b = Vec3(0.0, -0.4, 0.0); val c = b + rb.rotate(Vec3(0.0, -0.4, 0.0))
        val t = Vec3(0.0, -2.0, 0.5)
        val sol = TwoBoneIK.solve(a, b, c, ra, rb, t)
        val b2 = sol.rootRotation.rotate(Vec3(0.0, -0.4, 0.0)); val c2 = b2 + sol.midRotation.rotate(Vec3(0.0, -0.4, 0.0))
        assertTrue(!sol.reached)
        assertEquals(0.8, c2.length(), 1e-3)
        assertTrue((c2.normalized() dot t.normalized()) > 0.9999)
    }

    @Test fun poleControlsBendDirection() {
        val a = Vec3.ZERO
        val ra = Quat.IDENTITY; val rb = Quat.axisAngle(Vec3.UNIT_X, 0.6)
        val b = Vec3(0.0, -0.4, 0.0); val c = b + rb.rotate(Vec3(0.0, -0.4, 0.0))
        val t = Vec3(0.0, -0.6, 0.0)
        val pole = Vec3(0.0, -0.3, 1.0)
        val sol = TwoBoneIK.solve(a, b, c, ra, rb, t, pole)
        val knee = sol.rootRotation.rotate(Vec3(0.0, -0.4, 0.0))
        assertTrue("knee should point to +Z: $knee", knee.z > 0.1)
    }
}
