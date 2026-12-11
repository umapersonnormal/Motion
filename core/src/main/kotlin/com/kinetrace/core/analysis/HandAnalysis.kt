package com.kinetrace.core.analysis

import com.kinetrace.core.math.Vec3
import com.kinetrace.core.skeleton.HumanSkeleton
import kotlin.math.acos

/** Finger flexion metrics computed from a posed skeleton (global joint positions). */
object HandAnalysis {
    private fun angle(u: Vec3, v: Vec3) = Math.toDegrees(acos((u.normalized() dot v.normalized()).coerceIn(-1.0, 1.0)))

    /**
     * Total flexion (degrees) of each finger [thumb, index, middle, ring, pinky]: the sum of the bend
     * angles at the knuckle (relative to the palm direction) and at the two finger joints.
     * ~0 = straight finger, > 150 = fully curled.
     */
    fun fingerCurls(pos: Array<Vec3>, left: Boolean, endSites: Map<Int, Vec3>? = null, globalRot: Array<com.kinetrace.core.math.Quat>? = null): DoubleArray {
        val H = HumanSkeleton
        val si = if (left) 0 else 1
        val wrist = pos[H.hand(left)]
        val palmDir = pos[H.FINGERS[si][2][0]] - wrist
        return DoubleArray(5) { fi ->
            val j = H.FINGERS[si][fi]
            val tip = if (endSites != null && globalRot != null) pos[j[2]] + globalRot[j[2]].rotate(endSites.getValue(j[2])) else null
            val s1 = pos[j[1]] - pos[j[0]]
            val s2 = pos[j[2]] - pos[j[1]]
            var sum = angle(s1, s2)
            if (tip != null) sum += angle(s2, tip - pos[j[2]])
            sum += if (fi == 0) 0.0 else angle(palmDir, s1)
            sum
        }
    }

    /** 0 = open hand, 1 = closed fist (average of index..pinky curls). */
    fun closure(curls: DoubleArray): Double = ((curls[1] + curls[2] + curls[3] + curls[4]) / 4.0 / 200.0).coerceIn(0.0, 1.0)
}
