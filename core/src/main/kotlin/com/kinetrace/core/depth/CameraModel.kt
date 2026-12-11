package com.kinetrace.core.depth

import kotlin.math.max
import kotlin.math.tan

/**
 * Pinhole camera for the analysed frames. Real intrinsics are unknown for arbitrary videos, so the
 * focal length is derived from a field-of-view assumption (default: typical phone main camera).
 */
data class CameraModel(val width: Int, val height: Int, val horizontalFovDeg: Double) {
    /** Focal length in pixels, FOV measured across the longer image side. */
    val focalPx: Double get() = (max(width, height) / 2.0) / tan(Math.toRadians(horizontalFovDeg) / 2.0)
    val cx: Double get() = width / 2.0
    val cy: Double get() = height / 2.0
}
