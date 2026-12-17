package com.kinetrace.core.reconstruction

data class ReconstructionParams(
    /** Horizontal field of view (along the longer image side) assumed for the source camera. */
    val horizontalFovDeg: Double = 69.0,
    /** Temporal smoothing multiplier: 0 = raw, 1 = default, 2 = strong. */
    val smoothing: Double = 0.8,
    /** Longest gap (s) bridged by interpolation when a joint/body is lost. */
    val maxGapSeconds: Double = 0.7,
    /** Landmarks below this visibility are treated as inferred. */
    val lowVisibility: Float = 0.5f,
    val handMinScore: Float = 0.5f,
    val estimateFloor: Boolean = true,
    /** Keep global translation (false = in-place animation). */
    val rootMotion: Boolean = true,
    val footLocking: Boolean = true,
    /** 0..1: how strongly planted feet pull the root to stop sliding (1 = planted feet never slide). */
    val rootStabilization: Double = 1.0,
    /** Planted feet on the floor, short flights kept, nothing below the floor. */
    val grounding: Boolean = true,
    /** Rotation smoothing applied after solving (0 disables). */
    val rotationSmoothing: Double = 1.0
)
