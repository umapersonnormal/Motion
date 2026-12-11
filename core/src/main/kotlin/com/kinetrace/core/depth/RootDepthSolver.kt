package com.kinetrace.core.depth

import com.kinetrace.core.capture.PoseLm
import com.kinetrace.core.capture.PoseObservation
import com.kinetrace.core.math.Mat3
import com.kinetrace.core.math.Stats
import com.kinetrace.core.math.Vec3

/**
 * Estimates the subject's position relative to the camera (the part of depth a pose network cannot give):
 * the metric, hip-centred 3D landmarks P_i are translated by t so that their perspective projection
 * matches the detected 2D landmarks:  u_i = cx + f (X_i + tx) / (Z_i + tz)  (same for v).
 * Multiplying out gives equations linear in t, solved by weighted least squares.
 *
 * Coordinates: MediaPipe camera axes (x right, y down, z forward). Result is the hip-centre position in
 * camera space, in metres. Its accuracy depends on the FOV assumption and the model's metric scale.
 */
object RootDepthSolver {
    private val JOINTS = intArrayOf(
        PoseLm.NOSE, PoseLm.LEFT_EAR, PoseLm.RIGHT_EAR,
        PoseLm.LEFT_SHOULDER, PoseLm.RIGHT_SHOULDER, PoseLm.LEFT_ELBOW, PoseLm.RIGHT_ELBOW,
        PoseLm.LEFT_WRIST, PoseLm.RIGHT_WRIST, PoseLm.LEFT_HIP, PoseLm.RIGHT_HIP,
        PoseLm.LEFT_KNEE, PoseLm.RIGHT_KNEE, PoseLm.LEFT_ANKLE, PoseLm.RIGHT_ANKLE,
        PoseLm.LEFT_HEEL, PoseLm.RIGHT_HEEL, PoseLm.LEFT_FOOT_INDEX, PoseLm.RIGHT_FOOT_INDEX
    )

    data class Result(val translation: Vec3, val reprojectionErrorPx: Double, val usedPoints: Int)

    fun solve(pose: PoseObservation, cam: CameraModel, minVisibility: Float = 0.5f): Result? {
        val f = cam.focalPx
        var a00 = 0.0; var a02 = 0.0; var a11 = 0.0; var a12 = 0.0; var a22 = 0.0
        var b0 = 0.0; var b1 = 0.0; var b2 = 0.0
        var used = 0
        for (i in JOINTS) {
            val vis = pose.visibility(i)
            if (vis < minVisibility) continue
            val w = (vis * vis).toDouble()
            val u = pose.x(i) * cam.width - cam.cx
            val v = pose.y(i) * cam.height - cam.cy
            val X = pose.world[i * 3].toDouble(); val Y = pose.world[i * 3 + 1].toDouble(); val Z = pose.world[i * 3 + 2].toDouble()
            // row1: [f, 0, -u] t = u Z - f X ; row2: [0, f, -v] t = v Z - f Y
            val r1b = u * Z - f * X
            val r2b = v * Z - f * Y
            a00 += w * f * f; a02 += w * f * (-u); a22 += w * u * u; b0 += w * f * r1b; b2 += w * (-u) * r1b
            a11 += w * f * f; a12 += w * f * (-v); a22 += w * v * v; b1 += w * f * r2b; b2 += w * (-v) * r2b
            used++
        }
        if (used < 4) return null
        val a = Mat3(a00, 0.0, a02, 0.0, a11, a12, a02, a12, a22)
        val t = Stats.solve3(a, Vec3(b0, b1, b2)) ?: return null
        if (!t.isFinite() || t.z < 0.3) return null
        // reprojection error
        var err = 0.0
        for (i in JOINTS) {
            if (pose.visibility(i) < minVisibility) continue
            val X = pose.world[i * 3] + t.x; val Y = pose.world[i * 3 + 1] + t.y; val Z = pose.world[i * 3 + 2] + t.z
            if (Z < 0.05) return null
            val pu = cam.cx + f * X / Z; val pv = cam.cy + f * Y / Z
            val du = pu - pose.x(i) * cam.width; val dv = pv - pose.y(i) * cam.height
            err += kotlin.math.sqrt(du * du + dv * dv)
        }
        return Result(t, err / used, used)
    }
}
