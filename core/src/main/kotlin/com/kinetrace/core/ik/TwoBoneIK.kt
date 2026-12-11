package com.kinetrace.core.ik

import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Vec3
import kotlin.math.acos

/**
 * Analytic two-bone inverse kinematics (thigh/shin, upper-arm/forearm). Works on global rotations:
 * returns new global rotations of the root and middle joints so the end joint reaches [target]
 * while keeping the bend plane (pole) of the input pose.
 */
object TwoBoneIK {

    data class Solution(val rootRotation: Quat, val midRotation: Quat, val reached: Boolean)

    /**
     * @param a root joint position (hip / shoulder)
     * @param b middle joint position (knee / elbow)
     * @param c end joint position (ankle / wrist)
     * @param ra global rotation of the root joint, rb global rotation of the middle joint
     * @param pole optional bend direction hint (where the middle joint should point); default keeps current.
     */
    fun solve(a: Vec3, b: Vec3, c: Vec3, ra: Quat, rb: Quat, target: Vec3, pole: Vec3? = null, eps: Double = 1e-4): Solution {
        val lab = (b - a).length()
        val lcb = (c - b).length()
        val distT = (target - a).length()
        val lat = distT.coerceIn(abs(lab - lcb) + eps, lab + lcb - eps)
        val reached = distT in (abs(lab - lcb) + eps)..(lab + lcb - eps)

        // Bend axis: perpendicular to the limb plane.
        var axis = (b - a) cross (c - b)
        if (axis.lengthSq() < 1e-12) {
            val hint = if (pole != null) pole - a else Vec3.UNIT_Z
            axis = (c - a) cross hint
            if (axis.lengthSq() < 1e-12) axis = (c - a) cross Vec3.UNIT_X
        }
        axis = axis.normalized()

        // Current and desired interior angles.
        val angA0 = angle(c - a, b - a)
        val angB0 = angle(a - b, c - b)
        val angA1 = acos(((lcb * lcb - lab * lab - lat * lat) / (-2.0 * lab * lat)).coerceIn(-1.0, 1.0))
        val angB1 = acos(((lat * lat - lab * lab - lcb * lcb) / (-2.0 * lab * lcb)).coerceIn(-1.0, 1.0))

        // Rotate the middle joint to open/close the knee; rotate root so the angle at A matches.
        val sA = signedAngleSign(c - a, b - a, axis)
        val sB = signedAngleSign(a - b, c - b, axis)
        val qA = Quat.axisAngle(axis, (angA1 - angA0) * sA)
        val qB = Quat.axisAngle(axis, (angB1 - angB0) * sB)

        var raNew = qA * ra
        var rbNew = qB * qA * rb
        // Positions after bending.
        val b1 = a + qA.rotate(b - a)
        val c1 = b1 + (qB * qA).rotate(c - b)
        // Swing the whole limb so the end points at the target.
        val swing = Quat.fromTo(c1 - a, target - a)
        raNew = swing * raNew
        rbNew = swing * rbNew
        if (pole != null) {
            // Twist around the root->target axis so the middle joint aligns with the pole hint.
            val axisT = (target - a).normalized()
            val bNow = a + swing.rotate(b1 - a)
            val cur = (bNow - a).rejectFrom(axisT)
            val want = (pole - a).rejectFrom(axisT)
            if (cur.lengthSq() > 1e-10 && want.lengthSq() > 1e-10) {
                val tw = Quat.fromTo(cur, want)
                raNew = tw * raNew; rbNew = tw * rbNew
            }
        }
        return Solution(raNew.normalized(), rbNew.normalized(), reached)
    }

    private fun abs(v: Double) = kotlin.math.abs(v)

    private fun angle(u: Vec3, v: Vec3): Double =
        acos((u.normalized() dot v.normalized()).coerceIn(-1.0, 1.0))

    /** +1 if rotating u towards v is counter-clockwise around axis, else -1. */
    private fun signedAngleSign(u: Vec3, v: Vec3, axis: Vec3): Double = if (((u cross v) dot axis) >= 0) 1.0 else -1.0
}
