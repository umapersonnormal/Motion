package com.kinetrace.mocap.vision

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import com.kinetrace.mocap.data.AccelerationMode
import com.kinetrace.mocap.data.QualityMode

enum class DeviceTier(val label: String) { LOW("Básico"), MID("Intermediário"), HIGH("Alto desempenho") }

/**
 * Detects the hardware class of the phone and derives analysis defaults. Different chips (Snapdragon,
 * Exynos, Tensor, MediaTek) vary widely in NPU/GPU support, so the GPU delegate is always tried with a
 * CPU fallback at runtime rather than assumed.
 */
data class DeviceCapabilities(
    val totalRamMb: Long,
    val cores: Int,
    val soc: String,
    val manufacturer: String,
    val model: String,
    val sdk: Int,
    val lowRamDevice: Boolean,
    val tier: DeviceTier,
    val is64Bit: Boolean
) {
    /** Pose model file for the selected quality. */
    fun poseModel(quality: QualityMode): String = when (quality) {
        QualityMode.FAST -> "pose_landmarker_lite.task"
        QualityMode.BALANCED -> "pose_landmarker_full.task"
        QualityMode.PRECISE -> "pose_landmarker_heavy.task"
        QualityMode.AUTO -> when (tier) {
            DeviceTier.HIGH -> "pose_landmarker_heavy.task"
            DeviceTier.MID -> "pose_landmarker_full.task"
            DeviceTier.LOW -> "pose_landmarker_lite.task"
        }
    }

    /** Longest side (px) of the frames given to the models. */
    fun analysisMaxSide(): Int = when (tier) { DeviceTier.HIGH -> 1280; DeviceTier.MID -> 960; DeviceTier.LOW -> 720 }

    fun useGpu(mode: AccelerationMode) = when (mode) { AccelerationMode.CPU -> false; else -> true }

    /** Upper bound of analysed frames that keeps reconstruction within the heap of this device class. */
    fun maxAnalysisFrames(): Int = when (tier) { DeviceTier.HIGH -> 54_000; DeviceTier.MID -> 27_000; DeviceTier.LOW -> 12_000 }

    companion object {
        fun detect(context: Context): DeviceCapabilities {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
            val ramMb = mi.totalMem / (1024 * 1024)
            val cores = Runtime.getRuntime().availableProcessors()
            val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}".trim() else Build.HARDWARE
            val low = am.isLowRamDevice
            val tier = when {
                low || ramMb < 3500 || cores < 6 -> DeviceTier.LOW
                ramMb >= 7000 && cores >= 8 -> DeviceTier.HIGH
                else -> DeviceTier.MID
            }
            return DeviceCapabilities(ramMb, cores, soc, Build.MANUFACTURER, Build.MODEL, Build.VERSION.SDK_INT, low, tier,
                Build.SUPPORTED_64_BIT_ABIS.isNotEmpty())
        }
    }
}
