package com.kinetrace.core

import com.kinetrace.core.math.Frames
import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Stats
import com.kinetrace.core.math.Mat3
import com.kinetrace.core.math.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class MathTest {
    private val rnd = Random(1)
    private fun randomQuat() = Quat(rnd.nextGaussian(), rnd.nextGaussian(), rnd.nextGaussian(), rnd.nextGaussian()).normalized()
    private fun randomVec() = Vec3(rnd.nextGaussian(), rnd.nextGaussian(), rnd.nextGaussian())

    @Test fun quaternionRotationMatchesMatrix() {
        repeat(200) {
            val q = randomQuat(); val v = randomVec()
            val a = q.rotate(v); val b = q.toMat3() * v
            assertEquals(0.0, (a - b).length(), 1e-9)
            assertEquals(v.length(), a.length(), 1e-9)
        }
    }

    @Test fun matrixRoundTrip() {
        repeat(200) {
            val q = randomQuat()
            val back = Quat.fromMat3(q.toMat3())
            assertTrue(Quat.angleBetween(q, back) < 1e-6)
        }
    }

    @Test fun eulerZXYRoundTrip() {
        repeat(500) {
            val q = randomQuat()
            val (z, x, y) = q.toEulerZXY()
            val back = Quat.fromEulerZXY(z, x, y)
            assertTrue("euler roundtrip", Quat.angleBetween(q, back) < 1e-6)
        }
    }

    @Test fun eulerXYZRoundTrip() {
        repeat(500) {
            val q = randomQuat()
            val (x, y, z) = q.toEulerXYZ()
            val back = Quat.axisAngle(Vec3.UNIT_Z, Math.toRadians(z)) * Quat.axisAngle(Vec3.UNIT_Y, Math.toRadians(y)) * Quat.axisAngle(Vec3.UNIT_X, Math.toRadians(x))
            assertTrue(Quat.angleBetween(q, back) < 1e-6)
        }
    }

    @Test fun fromToMapsDirection() {
        repeat(200) {
            val a = randomVec().normalized(); val b = randomVec().normalized()
            val q = Quat.fromTo(a, b)
            assertEquals(0.0, (q.rotate(a) - b).length(), 1e-9)
        }
        val q = Quat.fromTo(Vec3.UNIT_X, -Vec3.UNIT_X)
        assertEquals(0.0, (q.rotate(Vec3.UNIT_X) + Vec3.UNIT_X).length(), 1e-9)
    }

    @Test fun frameRotationMapsBothAxes() {
        repeat(200) {
            val q = randomQuat()
            val p0 = randomVec(); val s0 = randomVec()
            val r = Frames.rotationBetweenFrames(p0, s0, q.rotate(p0), q.rotate(s0))
            assertTrue(Quat.angleBetween(q, r) < 1e-6)
        }
    }

    @Test fun slerpEndpointsAndMidpoint() {
        val a = Quat.axisAngle(Vec3.UNIT_Y, 0.2); val b = Quat.axisAngle(Vec3.UNIT_Y, 1.4)
        assertTrue(Quat.angleBetween(Quat.slerp(a, b, 0.0), a) < 1e-9)
        assertTrue(Quat.angleBetween(Quat.slerp(a, b, 1.0), b) < 1e-9)
        assertTrue(Quat.angleBetween(Quat.slerp(a, b, 0.5), Quat.axisAngle(Vec3.UNIT_Y, 0.8)) < 1e-9)
    }

    @Test fun rotationVectorRoundTrip() {
        repeat(200) {
            val q = randomQuat()
            assertTrue(Quat.angleBetween(q, Quat.fromRotationVector(q.toRotationVector())) < 1e-6)
        }
    }

    @Test fun eigenDecompositionFindsPlaneNormal() {
        val pts = (0 until 200).map { Vec3(rnd.nextGaussian(), 0.001 * rnd.nextGaussian(), rnd.nextGaussian()) }
        var sxx = 0.0; var sxy = 0.0; var sxz = 0.0; var syy = 0.0; var syz = 0.0; var szz = 0.0
        for (p in pts) { sxx += p.x * p.x; sxy += p.x * p.y; sxz += p.x * p.z; syy += p.y * p.y; syz += p.y * p.z; szz += p.z * p.z }
        val (vals, vecs) = Stats.symmetricEigen(Mat3(sxx, sxy, sxz, sxy, syy, syz, sxz, syz, szz))
        assertTrue(vals[0] < vals[1] && vals[1] <= vals[2])
        assertTrue(kotlin.math.abs(vecs[0].y) > 0.999)
    }
}
