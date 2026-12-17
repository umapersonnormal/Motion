package com.kinetrace.mocap.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.kinetrace.mocap.processing.Stage

@Composable
fun ProcessingScreen(vm: AppViewModel, projectId: String) {
    val s by vm.processing.collectAsState()
    val project = vm.project(projectId)
    LaunchedEffect(s.stage) {
        if (s.stage == Stage.DONE && s.projectId == projectId) vm.replace(Screen.Animation(projectId))
    }
    Column(Modifier.fillMaxSize().background(Kt.Bg).statusBarsPadding().navigationBarsPadding().padding(16.dp)) {
        Text("Processando", style = MaterialTheme.typography.titleLarge)
        Text(project?.name ?: "", color = Kt.TextDim)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val aspect = s.previewFrame?.let { it.width.toFloat() / it.height } ?: (16f / 9f)
            FrameWithLandmarks(s.previewFrame, s.previewCapture, Modifier.fillMaxWidth().aspectRatio(aspect.coerceIn(0.5f, 2.2f)))
            SectionCard("Progresso da análise") {
                LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth().height(8.dp).testTag("progress"))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(s.stage.label, color = when (s.stage) { Stage.FAILED -> Kt.Red; Stage.CANCELLED -> Kt.Amber; else -> Kt.Teal })
                    Text("${(s.progress * 100).toInt()}%")
                }
                if (s.framesTotal > 0) StatRow("Quadros analisados", "${s.framesAnalyzed} / ${s.framesTotal}")
                if (s.fpsProcessing > 0) {
                    val remaining = (s.framesTotal - s.framesAnalyzed).coerceAtLeast(0) / s.fpsProcessing
                    StatRow("Velocidade", (if (s.fpsProcessing < 1f) "%.2f" else "%.1f").format(s.fpsProcessing) + " quadros/s • restante ≈ " + formatTime(remaining.toDouble()))
                }
                if (s.accelerator.isNotEmpty()) StatRow("Aceleração", s.accelerator + (if (s.decoderFallback) " • decodificação alternativa" else ""))
                if (s.model.isNotEmpty()) StatRow("Modelo", s.model.removeSuffix(".task"))
            }
            SectionCard("Detecção corporal") {
                val rate = if (s.framesAnalyzed > 0) s.posesDetected * 100 / s.framesAnalyzed else 0
                StatRow("Corpo detectado", "${s.posesDetected} quadros ($rate%)", if (rate >= 80) Kt.Green else if (rate >= 40) Kt.Amber else Kt.Red)
                StatRow("Mãos rastreadas", "${s.handsDetected} detecções")
                StatRow("Rosto rastreado", "${s.facesDetected} quadros")
            }
            SectionCard("Reconstrução 3D") {
                StatRow("Status", when {
                    s.stage == Stage.RECONSTRUCTING -> "Em andamento"
                    s.stage == Stage.DONE || s.stage == Stage.SAVING -> "Concluída"
                    s.stage == Stage.FAILED -> "Não concluída"
                    else -> "Aguardando detecção"
                })
                if (s.reconstructionStep.isNotEmpty()) Text(s.reconstructionStep, color = Kt.TextDim, style = MaterialTheme.typography.bodySmall)
            }
            s.error?.let { SectionCard("Erro") { Text(it, color = Kt.Red) } }
        }
        when (s.stage) {
            Stage.FAILED, Stage.CANCELLED -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.home() }, modifier = Modifier.weight(1f)) { Text("Início") }
                Button(onClick = { vm.replace(Screen.Setup(projectId)) }, modifier = Modifier.weight(1f)) { Text("Ajustar e tentar de novo") }
            }
            Stage.DONE -> Button(onClick = { vm.replace(Screen.Animation(projectId)) }, modifier = Modifier.fillMaxWidth()) { Text("Abrir animação") }
            else -> OutlinedButton(onClick = { vm.cancelAnalysis() }, modifier = Modifier.fillMaxWidth().testTag("cancel")) { Text("Cancelar") }
        }
    }
}
