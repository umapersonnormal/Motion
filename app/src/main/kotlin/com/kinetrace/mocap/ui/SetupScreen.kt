package com.kinetrace.mocap.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import com.kinetrace.mocap.ui.icons.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.kinetrace.mocap.data.QualityMode
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun SetupScreen(vm: AppViewModel, projectId: String) {
    val project = remember(projectId) { vm.project(projectId) } ?: run { EmptyState("Projeto não encontrado"); return }
    val v = project.video
    val c = project.config
    val player = rememberPlayer(v.uri)
    var playing by remember { mutableStateOf(false) }
    var position by remember { mutableLongStateOf(0L) }
    val durMs = v.durationMs.coerceAtLeast(1)
    var trim by remember { mutableStateOf(c.trimStartMs.toFloat()..minOf(c.trimEndMs, durMs).toFloat()) }
    val maxFps = v.frameRate.coerceAtLeast(1.0)
    var fps by remember { mutableStateOf(c.fps) }
    var quality by remember { mutableStateOf(vm.settings.value.quality) }
    var hands by remember { mutableStateOf(c.trackHands) }
    var face by remember { mutableStateOf(c.trackFace) }
    var fov by remember { mutableFloatStateOf(c.fovDeg.toFloat()) }
    var smoothing by remember { mutableFloatStateOf(c.smoothing.toFloat()) }
    var footLock by remember { mutableStateOf(c.footLocking) }
    var rootMotion by remember { mutableStateOf(c.rootMotion) }
    var name by remember { mutableStateOf(project.name) }

    LaunchedEffect(player) {
        while (true) {
            position = player.currentPosition
            playing = player.isPlaying
            if (playing && position >= trim.endInclusive) { player.pause(); player.seekTo(trim.start.toLong()) }
            delay(100)
        }
    }

    val frames = ((trim.endInclusive - trim.start) / 1000.0 * fps).toInt() + 1
    val maxFrames = vm.device.maxAnalysisFrames()

    Column(Modifier.fillMaxSize().background(Kt.Bg).statusBarsPadding().navigationBarsPadding()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(4.dp)) {
            IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") }
            Text("Configurar análise", style = MaterialTheme.typography.titleLarge)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            VideoSurface(player, Modifier.fillMaxWidth().aspectRatio((v.width.toFloat() / v.height).coerceIn(0.5f, 2.2f)).heightIn(max = 360.dp).background(androidx.compose.ui.graphics.Color.Black))
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { if (player.isPlaying) player.pause() else { if (position < trim.start || position >= trim.endInclusive) player.seekTo(trim.start.toLong()); player.play() } }) {
                    Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, "Reproduzir")
                }
                Text("${formatTime(position / 1000.0)} / ${formatTime(durMs / 1000.0)}", style = MaterialTheme.typography.labelSmall)
            }
            SectionCard("Vídeo") {
                OutlinedTextField(name, { name = it }, label = { Text("Nome do projeto") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                StatRow("Arquivo", v.displayName)
                StatRow("Resolução", "${v.width}×${v.height}${if (v.rotation != 0) " (rotação ${v.rotation}°)" else ""}")
                StatRow("Taxa de quadros", "%.2f fps".format(v.frameRate))
                StatRow("Duração", formatTime(durMs / 1000.0))
                StatRow("Formato", v.mimeType)
                StatRow("Tamanho", formatBytes(v.sizeBytes))
            }
            SectionCard("Trecho a analisar") {
                RangeSlider(value = trim, onValueChange = { trim = it; player.seekTo(it.start.toLong()) }, valueRange = 0f..durMs.toFloat(), modifier = Modifier.testTag("trim"))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Início ${formatTime(trim.start / 1000.0)}", style = MaterialTheme.typography.labelSmall)
                    Text("Fim ${formatTime(trim.endInclusive / 1000.0)}", style = MaterialTheme.typography.labelSmall)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { trim = position.toFloat().coerceAtMost(trim.endInclusive - 100)..trim.endInclusive }) { Text("Início = atual") }
                    OutlinedButton(onClick = { trim = trim.start..position.toFloat().coerceAtLeast(trim.start + 100) }) { Text("Fim = atual") }
                }
            }
            SectionCard("Taxa de quadros da análise") {
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (opt in listOf(12.0, 15.0, 24.0, 25.0, 30.0, 60.0).filter { it <= maxFps + 0.5 } + listOf(maxFps)) {
                        FilterChip(selected = kotlin.math.abs(fps - opt) < 0.01, onClick = { fps = opt },
                            label = { Text(if (opt == maxFps) "Original (%.0f)".format(opt) else "%.0f fps".format(opt)) })
                    }
                }
                Text("$frames quadros serão analisados" + if (frames > maxFrames) " — acima do limite recomendado deste aparelho ($maxFrames). Reduza o trecho ou a taxa." else ".",
                    color = if (frames > maxFrames) Kt.Amber else Kt.TextDim, style = MaterialTheme.typography.bodySmall)
            }
            SectionCard("Qualidade da IA") {
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QualityMode.entries.forEach { q -> FilterChip(selected = quality == q, onClick = { quality = q }, label = { Text(q.label.substringBefore(" (")) }) }
                }
                StatRow("Modelo de pose", vm.modelFor(quality).removeSuffix(".task"))
                StatRow("Aparelho", "${vm.device.tier.label} • ${vm.device.totalRamMb / 1024} GB • ${vm.device.cores} núcleos")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Rastrear mãos e dedos")
                        Text("Hand Landmarker em recortes ampliados ao redor dos pulsos", color = Kt.TextDim, style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(hands, { hands = it }, modifier = Modifier.testTag("hands_switch"))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Rastrear rosto")
                        Text("Olhos, piscadas, olhar, boca e sobrancelhas (Face Landmarker num recorte da cabeça)", color = Kt.TextDim, style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(face, { face = it }, modifier = Modifier.testTag("face_switch"))
                }
            }
            SectionCard("Reconstrução 3D") {
                Text("Campo de visão horizontal da câmera: %.0f°".format(fov))
                Slider(fov, { fov = it }, valueRange = 30f..120f)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(fov == 69f, { fov = 69f }, label = { Text("Principal") })
                    FilterChip(fov == 105f, { fov = 105f }, label = { Text("Ultra-wide") })
                    FilterChip(fov == 35f, { fov = 35f }, label = { Text("Tele") })
                }
                Text("Usado para estimar a distância até a pessoa. A profundidade é sempre inferida pela IA.", color = Kt.TextDim, style = MaterialTheme.typography.bodySmall)
                Text("Suavização temporal: %.1f".format(smoothing))
                Slider(smoothing, { smoothing = it }, valueRange = 0f..2f)
                Row(verticalAlignment = Alignment.CenterVertically) { Text("Foot locking (reduz deslizamento)", Modifier.weight(1f)); Switch(footLock, { footLock = it }) }
                Row(verticalAlignment = Alignment.CenterVertically) { Text("Deslocamento global (root motion)", Modifier.weight(1f)); Switch(rootMotion, { rootMotion = it }) }
            }
            Spacer(Modifier.height(8.dp))
        }
        Button(
            onClick = {
                player.pause()
                vm.rename(projectId, name.ifBlank { project.name })
                vm.updateConfig(projectId) {
                    it.copy(trimStartMs = trim.start.toLong(), trimEndMs = trim.endInclusive.toLong(), fps = fps, poseModel = vm.modelFor(quality),
                        trackHands = hands, trackFace = face, fovDeg = fov.toDouble(), smoothing = smoothing.toDouble(), footLocking = footLock, rootMotion = rootMotion)
                }
                vm.startAnalysis(projectId)
            },
            modifier = Modifier.fillMaxWidth().padding(16.dp).height(52.dp).testTag("start_analysis")
        ) { Text("Iniciar análise") }
    }
}
