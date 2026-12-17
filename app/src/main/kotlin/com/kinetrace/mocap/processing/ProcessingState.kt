package com.kinetrace.mocap.processing

import android.graphics.Bitmap
import com.kinetrace.core.capture.CaptureFrame
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class Stage(val label: String) {
    IDLE("Aguardando"),
    LOADING_MODELS("Carregando modelos de IA"),
    DETECTING("Detectando corpo e mãos"),
    RECONSTRUCTING("Reconstruindo esqueleto 3D"),
    SAVING("Salvando projeto"),
    DONE("Concluído"),
    FAILED("Falhou"),
    CANCELLED("Cancelado")
}

data class ProcessingStatus(
    val projectId: String? = null,
    val stage: Stage = Stage.IDLE,
    val progress: Float = 0f,
    val framesAnalyzed: Int = 0,
    val framesTotal: Int = 0,
    val posesDetected: Int = 0,
    val handsDetected: Int = 0,
    val facesDetected: Int = 0,
    val fpsProcessing: Float = 0f,
    val reconstructionStep: String = "",
    val accelerator: String = "",
    val model: String = "",
    val decoderFallback: Boolean = false,
    val previewFrame: Bitmap? = null,
    val previewCapture: CaptureFrame? = null,
    val error: String? = null
) {
    val running get() = stage == Stage.LOADING_MODELS || stage == Stage.DETECTING || stage == Stage.RECONSTRUCTING || stage == Stage.SAVING
}

/** Process-wide processing status observed by the UI (survives activity recreation). */
object ProcessingState {
    val status = MutableStateFlow(ProcessingStatus())
    val flow: StateFlow<ProcessingStatus> get() = status
}
