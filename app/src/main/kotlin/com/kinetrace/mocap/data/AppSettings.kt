package com.kinetrace.mocap.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class QualityMode(val label: String) {
    AUTO("Automático (pelo aparelho)"), FAST("Rápido (modelo Lite)"), BALANCED("Equilibrado (modelo Full)"), PRECISE("Máxima precisão (modelo Heavy)")
}

enum class AccelerationMode(val label: String) { AUTO("Automático (GPU se disponível)"), GPU("GPU"), CPU("CPU") }

data class SettingsState(
    val quality: QualityMode = QualityMode.AUTO,
    val acceleration: AccelerationMode = AccelerationMode.AUTO,
    val defaultFps: Int = 30,
    val trackHands: Boolean = true,
    val trackFace: Boolean = true,
    val fovDeg: Float = 69f,
    val smoothing: Float = 0.8f,
    val footLocking: Boolean = true,
    val rootMotion: Boolean = true,
    val bvhCentimeters: Boolean = true,
    val glbIncludeMesh: Boolean = true
)

/** User preferences persisted in SharedPreferences, exposed as a StateFlow. */
class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<SettingsState> = _state

    private fun load() = SettingsState(
        quality = QualityMode.entries.getOrElse(prefs.getInt("quality", 0)) { QualityMode.AUTO },
        acceleration = AccelerationMode.entries.getOrElse(prefs.getInt("accel", 0)) { AccelerationMode.AUTO },
        defaultFps = prefs.getInt("fps", 30),
        trackHands = prefs.getBoolean("hands", true),
        trackFace = prefs.getBoolean("face", true),
        fovDeg = prefs.getFloat("fov", 69f),
        smoothing = prefs.getFloat("smoothing", 0.8f),
        footLocking = prefs.getBoolean("footLock", true),
        rootMotion = prefs.getBoolean("rootMotion", true),
        bvhCentimeters = prefs.getBoolean("bvhCm", true),
        glbIncludeMesh = prefs.getBoolean("glbMesh", true)
    )

    fun update(transform: (SettingsState) -> SettingsState) {
        val s = transform(_state.value)
        prefs.edit {
            putInt("quality", s.quality.ordinal); putInt("accel", s.acceleration.ordinal); putInt("fps", s.defaultFps)
            putBoolean("hands", s.trackHands); putBoolean("face", s.trackFace); putFloat("fov", s.fovDeg); putFloat("smoothing", s.smoothing)
            putBoolean("footLock", s.footLocking); putBoolean("rootMotion", s.rootMotion)
            putBoolean("bvhCm", s.bvhCentimeters); putBoolean("glbMesh", s.glbIncludeMesh)
        }
        _state.value = s
    }
}
