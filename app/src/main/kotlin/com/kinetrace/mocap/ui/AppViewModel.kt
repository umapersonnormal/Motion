package com.kinetrace.mocap.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kinetrace.mocap.KineTraceApp
import com.kinetrace.mocap.data.AnalysisConfig
import com.kinetrace.mocap.data.Project
import com.kinetrace.mocap.data.ProjectStatus
import com.kinetrace.mocap.data.QualityMode
import com.kinetrace.mocap.processing.ProcessingService
import com.kinetrace.mocap.processing.ProcessingState
import com.kinetrace.mocap.video.VideoImporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val kt = app as KineTraceApp
    val projects = kt.projects.projects
    val settings = kt.settings.state
    val device = kt.device
    val processing = ProcessingState.flow

    private val _stack = MutableStateFlow<List<Screen>>(listOf(Screen.Home))
    val stack: StateFlow<List<Screen>> = _stack
    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    fun navigate(s: Screen) { _stack.value = _stack.value + s }
    fun replace(s: Screen) { _stack.value = _stack.value.dropLast(1) + s }
    fun back(): Boolean {
        if (_stack.value.size <= 1) return false
        _stack.value = _stack.value.dropLast(1); return true
    }
    fun home() { _stack.value = listOf(Screen.Home) }
    fun clearMessage() { _message.value = null }
    fun showMessage(m: String) { _message.value = m }

    /** Imports a video and opens the analysis setup for a new project. */
    fun importVideo(uri: Uri) {
        viewModelScope.launch {
            _busy.value = true
            try {
                val info = withContext(Dispatchers.IO) { VideoImporter.import(kt, uri) }
                val s = settings.value
                val cfg = AnalysisConfig(
                    trimStartMs = 0, trimEndMs = info.durationMs, fps = minOf(s.defaultFps.toDouble(), info.frameRate.coerceAtLeast(1.0)),
                    poseModel = device.poseModel(s.quality), trackHands = s.trackHands, trackFace = s.trackFace, maxSide = device.analysisMaxSide(),
                    useGpu = device.useGpu(s.acceleration), fovDeg = s.fovDeg.toDouble(), smoothing = s.smoothing.toDouble(),
                    footLocking = s.footLocking, rootMotion = s.rootMotion
                )
                val name = info.displayName.substringBeforeLast('.').ifBlank { "Captura" }
                val p = withContext(Dispatchers.IO) { kt.projects.create(name, info, cfg) }
                navigate(Screen.Setup(p.id))
            } catch (e: Exception) {
                _message.value = e.message ?: "Falha ao importar o vídeo"
            } finally {
                _busy.value = false
            }
        }
    }

    fun project(id: String): Project? = kt.projects.get(id)

    fun updateConfig(id: String, transform: (AnalysisConfig) -> AnalysisConfig) {
        val p = kt.projects.get(id) ?: return
        kt.projects.save(p.copy(config = transform(p.config)))
    }

    fun rename(id: String, name: String) { kt.projects.get(id)?.let { kt.projects.save(it.copy(name = name)) } }

    fun startAnalysis(id: String, analyzeVideo: Boolean = true) {
        // stop the workspace first so a pending autosave cannot overwrite the new reconstruction
        if (anim?.projectId == id) { anim?.dispose(); anim = null }
        ProcessingService.start(kt, id, analyzeVideo)
        if (_stack.value.lastOrNull() is Screen.Setup || _stack.value.lastOrNull() is Screen.Animation) replace(Screen.Processing(id))
        else navigate(Screen.Processing(id))
    }

    fun cancelAnalysis() = ProcessingService.cancel(kt)

    fun open(p: Project) {
        when (p.status) {
            ProjectStatus.READY -> navigate(Screen.Animation(p.id))
            else -> if (processing.value.projectId == p.id && processing.value.running) navigate(Screen.Processing(p.id))
            else if (kt.projects.clipFile(p.id).exists()) navigate(Screen.Animation(p.id)) else navigate(Screen.Setup(p.id))
        }
    }

    fun delete(id: String) = viewModelScope.launch(Dispatchers.IO) { kt.projects.delete(id) }

    fun modelFor(q: QualityMode) = device.poseModel(q)

    private var anim: AnimationViewModel? = null

    /** Workspace state for [id]; rebuilt when the project was re-processed (its timestamp changed). */
    fun animation(id: String): AnimationViewModel {
        val stamp = kt.projects.get(id)?.updatedAt ?: 0L
        anim?.let { if (it.projectId == id && it.stamp == stamp) return it; it.dispose() }
        return AnimationViewModel(kt, id, stamp).also { anim = it }
    }

    override fun onCleared() {
        anim?.dispose()
        super.onCleared()
    }

}
