package com.kinetrace.mocap.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import com.kinetrace.mocap.ui.icons.Redo
import com.kinetrace.mocap.ui.icons.Undo
import com.kinetrace.mocap.ui.icons.Loop
import com.kinetrace.mocap.ui.icons.Pause
import androidx.compose.material.icons.filled.PlayArrow
import com.kinetrace.mocap.ui.icons.SkipNext
import com.kinetrace.mocap.ui.icons.SkipPrevious
import com.kinetrace.mocap.ui.icons.FastForward
import com.kinetrace.mocap.ui.icons.FastRewind
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SecondaryScrollableTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.core.content.FileProvider
import com.kinetrace.core.export.ExportFormat
import com.kinetrace.core.math.Vec3
import com.kinetrace.core.skeleton.HumanSkeleton
import com.kinetrace.mocap.KineTraceApp
import kotlinx.coroutines.delay

@Composable
fun AnimationScreen(app: AppViewModel, projectId: String) {
    val ctx = LocalContext.current
    val vm: AnimationViewModel = remember(projectId) { app.animation(projectId) }
    val loaded by vm.loaded.collectAsState()
    val error by vm.error.collectAsState()
    val toast by vm.toast.collectAsState()
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(toast) { toast?.let { snack.showSnackbar(it); vm.clearToast() } }

    Box(Modifier.fillMaxSize().background(Kt.Bg)) {
        when {
            error != null -> Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
                Text(error!!, color = Kt.Red)
                Spacer(Modifier.height(12.dp))
                val hasCapture = (ctx.applicationContext as KineTraceApp).projects.captureFile(projectId).exists()
                Button(onClick = { app.startAnalysis(projectId, analyzeVideo = !hasCapture) }) { Text("Processar novamente") }
                TextButton(onClick = { app.back() }) { Text("Voltar") }
            }
            !loaded -> EmptyState("Carregando animação…")
            else -> Workspace(app, vm)
        }
        SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).padding(bottom = 80.dp))
    }
}

@Composable
private fun Workspace(app: AppViewModel, vm: AnimationViewModel) {
    val clip = vm.clip!!
    val frame by vm.frame.collectAsState()
    val playing by vm.playing.collectAsState()
    val version by vm.version.collectAsState()
    val range by vm.range.collectAsState()
    val selected by vm.selected.collectAsState()
    val compare by vm.compare.collectAsState()
    val saving by vm.saving.collectAsState()
    var tab by remember { mutableIntStateOf(0) }

    // Playback clock (when the video comparison is visible, the video drives the clock instead).
    LaunchedEffect(playing, compare) {
        if (!playing || compare) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            vm.tick((now - last) / 1e9)
            last = now
            if (!vm.playing.value) break
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        // top bar
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            IconButton(onClick = { app.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") }
            Column(Modifier.weight(1f)) {
                Text(vm.project?.name ?: "", style = MaterialTheme.typography.titleMedium, maxLines = 1)
                Text(if (saving) "Salvando…" else "${clip.frameCount} quadros • %.0f fps • %s".format(clip.fps, formatTime(clip.durationSeconds)),
                    color = Kt.TextDim, style = MaterialTheme.typography.labelSmall)
            }
            IconButton(onClick = { vm.undo() }, enabled = vm.editor?.canUndo == true) { Icon(Icons.AutoMirrored.Filled.Undo, "Desfazer") }
            IconButton(onClick = { vm.redo() }, enabled = vm.editor?.canRedo == true) { Icon(Icons.AutoMirrored.Filled.Redo, "Refazer") }
        }
        // viewport (+ optional video comparison)
        Column(Modifier.weight(1f).fillMaxWidth()) {
            if (compare) VideoCompare(vm, Modifier.weight(0.45f).fillMaxWidth())
            Box(Modifier.weight(if (compare) 0.55f else 1f).fillMaxWidth()) {
                Viewport3D(vm.renderer, onReady = { r -> vm.requestRender = r; vm.refresh() }, onTap = { j -> if (j >= 0) vm.select(j) }, modifier = Modifier.fillMaxSize())
                CameraPresets(vm, Modifier.align(Alignment.TopStart).padding(6.dp))
                if (selected >= 0) Text(HumanSkeleton.joints[selected].name + " • conf %.2f".format(clip.confidence(frame, selected)) +
                    if (clip.confidence(frame, selected) < 0.5f) " (inferido)" else "",
                    color = if (clip.confidence(frame, selected) < 0.5f) Kt.Red else Kt.Amber, style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.align(Alignment.BottomStart).padding(8.dp).background(Color(0x99000000)).padding(4.dp))
                InferredBadge(vm, frame, Modifier.align(Alignment.BottomEnd).padding(8.dp))
            }
        }
        // timeline + transport
        Timeline(clip, frame, version, range, vm.keyPoses, vm.editor?.keys ?: emptyList(), selected, onSeek = { vm.pause(); vm.seek(it) })
        Transport(vm, frame, playing)
        SecondaryScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp, containerColor = Kt.Bg) {
            listOf("Exibir", "Editar", "Exportar", "Análise").forEachIndexed { i, t ->
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) }, modifier = Modifier.testTag("tab_$i"))
            }
        }
        Box(Modifier.fillMaxWidth().height(250.dp)) {
            when (tab) {
                0 -> ViewPanel(vm)
                1 -> EditPanel(vm, frame)
                2 -> ExportPanel(vm)
                3 -> AnalysisPanel(vm, app, frame)
            }
        }
    }
}

@Composable
private fun InferredBadge(vm: AnimationViewModel, frame: Int, modifier: Modifier) {
    val c = vm.clip ?: return
    var low = 0
    for (j in 0 until c.jointCount) if (c.confidence(frame, j) < 0.5f) low++
    if (low > 0) Text("$low articulações inferidas", color = Kt.Red, style = MaterialTheme.typography.labelSmall,
        modifier = modifier.background(Color(0x99000000)).padding(4.dp))
}

@Composable
private fun CameraPresets(vm: AnimationViewModel, modifier: Modifier) {
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        @Composable fun chip(label: String, onClick: () -> Unit) {
            Text(label, color = Kt.Text, style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.background(Color(0xAA161B23), MaterialTheme.shapes.small).padding(horizontal = 8.dp, vertical = 5.dp)
                    .let { m -> m }.then(Modifier.testTag("cam_$label")).clickableNoRipple(onClick))
        }
        chip("Frente") { vm.preset(0f, 8f) }
        chip("Lado E") { vm.preset(90f, 8f) }
        chip("Lado D") { vm.preset(-90f, 8f) }
        chip("Costas") { vm.preset(180f, 8f) }
        chip("Topo") { vm.preset(0f, 88f) }
        chip("Câmera") { vm.originalCameraView() }
    }
}

@Composable
private fun Transport(vm: AnimationViewModel, frame: Int, playing: Boolean) {
    val speed by vm.speed.collectAsState()
    val loop by vm.loop.collectAsState()
    val clip = vm.clip!!
    var speedMenu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { vm.seekStart() }) { Icon(Icons.Default.SkipPrevious, "Início") }
        IconButton(onClick = { vm.step(-1) }, modifier = Modifier.testTag("step_back")) { Icon(Icons.Default.FastRewind, "Quadro anterior") }
        IconButton(onClick = { vm.togglePlay() }, modifier = Modifier.testTag("play")) {
            Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, if (playing) "Pausar" else "Reproduzir", tint = Kt.Teal)
        }
        IconButton(onClick = { vm.step(1) }, modifier = Modifier.testTag("step_fwd")) { Icon(Icons.Default.FastForward, "Próximo quadro") }
        IconButton(onClick = { vm.seekEnd() }) { Icon(Icons.Default.SkipNext, "Fim") }
        Box {
            TextButton(onClick = { speedMenu = true }) { Text("%.2gx".format(speed)) }
            DropdownMenu(speedMenu, { speedMenu = false }) {
                listOf(0.1, 0.25, 0.5, 1.0, 1.5, 2.0).forEach { s -> DropdownMenuItem(text = { Text("${s}x") }, onClick = { vm.setSpeed(s); speedMenu = false }) }
            }
        }
        IconButton(onClick = { vm.toggleLoop() }) { Icon(Icons.Default.Loop, "Repetir", tint = if (loop) Kt.Teal else Kt.TextDim) }
        Spacer(Modifier.weight(1f))
        Text("${frame + 1}/${clip.frameCount}\n${formatTime(clip.timeOf(frame))}", style = MaterialTheme.typography.labelSmall, color = Kt.TextDim, softWrap = false,
            modifier = Modifier.testTag("frame_label"))
        Spacer(Modifier.width(6.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ViewPanel(vm: AnimationViewModel) {
    val o by vm.view.collectAsState()
    val compare by vm.compare.collectAsState()
    Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(!o.showMannequin, { vm.updateView { it.copy(showMannequin = false) } }, label = { Text("Esqueleto") }, modifier = Modifier.testTag("mode_skeleton"))
            FilterChip(o.showMannequin, { vm.updateView { it.copy(showMannequin = true) } }, label = { Text("Modelo humano 3D") }, modifier = Modifier.testTag("mode_mannequin"))
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(o.showBones, { vm.updateView { it.copy(showBones = !it.showBones) } }, label = { Text("Ossos") })
            FilterChip(o.showJoints, { vm.updateView { it.copy(showJoints = !it.showJoints) } }, label = { Text("Articulações") })
            FilterChip(o.showGrid, { vm.updateView { it.copy(showGrid = !it.showGrid) } }, label = { Text("Chão") })
            FilterChip(o.showTrajectory, { vm.updateView { it.copy(showTrajectory = !it.showTrajectory) } }, label = { Text("Trajetória") })
            FilterChip(o.showContacts, { vm.updateView { it.copy(showContacts = !it.showContacts) } }, label = { Text("Contato dos pés") })
            FilterChip(o.highlightInferred, { vm.updateView { it.copy(highlightInferred = !it.highlightInferred) } }, label = { Text("Destacar inferidos") })
            FilterChip(o.showCamera, { vm.updateView { it.copy(showCamera = !it.showCamera) } }, label = { Text("Câmera estimada") })
            FilterChip(vm.camera.follow, { vm.camera.follow = !vm.camera.follow; vm.refresh() }, label = { Text("Seguir personagem") })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Comparar com o vídeo original")
                Text("Vídeo sincronizado com landmarks 2D da IA sobrepostos", color = Kt.TextDim, style = MaterialTheme.typography.bodySmall)
            }
            Switch(compare, { vm.setCompare(it) }, modifier = Modifier.testTag("compare_switch"))
        }
        Text("Cores: azul-esverdeado = lado esquerdo, âmbar = lado direito, vermelho = articulação inferida/baixa confiança.",
            color = Kt.TextDim, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun JointPicker(vm: AnimationViewModel, selected: Int) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.testTag("joint_picker")) {
            Text(if (selected >= 0) HumanSkeleton.joints[selected].name else "Selecionar articulação")
        }
        DropdownMenu(open, { open = false }) {
            HumanSkeleton.joints.forEachIndexed { j, jd ->
                DropdownMenuItem(text = { Text(jd.name) }, onClick = { vm.select(j); open = false })
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditPanel(vm: AnimationViewModel, frame: Int) {
    val selected by vm.selected.collectAsState()
    val range by vm.range.collectAsState()
    var rx by remember { mutableFloatStateOf(0f) }
    var ry by remember { mutableFloatStateOf(0f) }
    var rz by remember { mutableFloatStateOf(0f) }
    var radius by remember { mutableFloatStateOf(6f) }
    var step by remember { mutableFloatStateOf(0.02f) }
    var strength by remember { mutableFloatStateOf(0.5f) }
    var jointOnly by remember { mutableStateOf(vm.jointOnly) }
    val clip = vm.clip!!
    Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            JointPicker(vm, selected)
            if (selected >= 0) {
                val (z, x, y) = clip.rotation(frame, selected).toEulerZXY()
                Text("Rot. local X %.0f° Y %.0f° Z %.0f°".format(x, y, z), style = MaterialTheme.typography.labelSmall, color = Kt.TextDim)
            }
        }
        Text("Dica: toque em uma articulação no visualizador para selecioná-la.", color = Kt.TextDim, style = MaterialTheme.typography.bodySmall)
        if (selected >= 0) {
            SectionCard("Ajuste de rotação (quadro ${frame + 1})") {
                Text("X %.0f°".format(rx)); Slider(rx, { rx = it }, valueRange = -90f..90f)
                Text("Y %.0f°".format(ry)); Slider(ry, { ry = it }, valueRange = -90f..90f)
                Text("Z %.0f°".format(rz)); Slider(rz, { rz = it }, valueRange = -90f..90f)
                Text("Propagação: ±%d quadros (transição suave)".format(radius.toInt())); Slider(radius, { radius = it }, valueRange = 0f..60f)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.rotateSelected(rx, ry, rz, radius.toInt()); rx = 0f; ry = 0f; rz = 0f }, modifier = Modifier.testTag("apply_rotation")) { Text("Aplicar") }
                    OutlinedButton(onClick = { rx = 0f; ry = 0f; rz = 0f }) { Text("Zerar") }
                }
            }
            val ik = selected == HumanSkeleton.HIPS || vm.effectorFor(selected) != null
            if (ik) SectionCard(if (selected == HumanSkeleton.HIPS) "Mover quadril" else "Mover por IK (${vm.effectorFor(selected)!!.label})") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0.01f, 0.02f, 0.05f).forEach { s -> FilterChip(step == s, { step = s }, label = { Text("${(s * 100).toInt()} cm") }) }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val r = radius.toInt()
                    OutlinedButton(onClick = { vm.nudge(Vec3(-step.toDouble(), 0.0, 0.0), r) }) { Text("−X") }
                    OutlinedButton(onClick = { vm.nudge(Vec3(step.toDouble(), 0.0, 0.0), r) }) { Text("+X") }
                    OutlinedButton(onClick = { vm.nudge(Vec3(0.0, step.toDouble(), 0.0), r) }, modifier = Modifier.testTag("ik_up")) { Text("+Y ↑") }
                    OutlinedButton(onClick = { vm.nudge(Vec3(0.0, -step.toDouble(), 0.0), r) }) { Text("−Y ↓") }
                    OutlinedButton(onClick = { vm.nudge(Vec3(0.0, 0.0, step.toDouble()), r) }) { Text("+Z") }
                    OutlinedButton(onClick = { vm.nudge(Vec3(0.0, 0.0, -step.toDouble()), r) }) { Text("−Z") }
                }
            }
        }
        SectionCard("Trecho: quadros ${range.first + 1}–${range.second + 1}") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { vm.setRangeStart() }) { Text("Início = atual") }
                OutlinedButton(onClick = { vm.setRangeEnd() }) { Text("Fim = atual") }
                TextButton(onClick = { vm.resetRange() }) { Text("Clipe inteiro") }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Somente a articulação selecionada", Modifier.weight(1f))
                Switch(jointOnly, { jointOnly = it; vm.jointOnly = it })
            }
            Text("Intensidade %.0f%%".format(strength * 100)); Slider(strength, { strength = it }, valueRange = 0.05f..1f)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(onClick = { vm.smooth(strength.toDouble()) }, modifier = Modifier.testTag("smooth")) { Text("Suavizar") }
                Button(onClick = { vm.dejitter(strength.toDouble()) }) { Text("Remover tremores") }
                Button(onClick = { vm.fixAnomalies() }, modifier = Modifier.testTag("fix_anomalies")) { Text("Corrigir anomalias") }
                OutlinedButton(onClick = { vm.interpolate() }) { Text("Interpolar trecho") }
                OutlinedButton(onClick = { vm.revert() }) { Text("Reverter p/ IA") }
                OutlinedButton(onClick = { vm.relock() }) { Text("Travar pés novamente") }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = { vm.setContact(true, true) }) { Text("Pé E: contato") }
                TextButton(onClick = { vm.setContact(true, false) }) { Text("Pé E: no ar") }
                TextButton(onClick = { vm.setContact(false, true) }) { Text("Pé D: contato") }
                TextButton(onClick = { vm.setContact(false, false) }) { Text("Pé D: no ar") }
            }
        }
    }
}

@Composable
private fun ExportPanel(vm: AnimationViewModel) {
    val ctx = LocalContext.current
    val exporting by vm.exporting.collectAsState()
    val last by vm.lastExport.collectAsState()
    val range by vm.range.collectAsState()
    var format by remember { mutableStateOf(ExportFormat.BVH) }
    var rangeOnly by remember { mutableStateOf(false) }
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val l = vm.lastExport.value
        if (uri != null && l != null) vm.copyTo(l, uri)
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ExportFormat.entries.forEach { f ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                RadioButton(format == f, { format = f }, modifier = Modifier.testTag("fmt_${f.name}"))
                Text(f.label)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Exportar só o trecho selecionado (${range.first + 1}–${range.second + 1})", Modifier.weight(1f))
            Switch(rangeOnly, { rangeOnly = it })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(enabled = !exporting, onClick = {
                vm.export(format, rangeOnly) { r ->
                    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", r.file)
                    val send = Intent(Intent.ACTION_SEND).setType(r.format.mimeType).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    ctx.startActivity(Intent.createChooser(send, "Compartilhar ${r.file.name}"))
                }
            }, modifier = Modifier.testTag("export_share")) { Text(if (exporting) "Exportando…" else "Compartilhar") }
            OutlinedButton(enabled = !exporting, onClick = {
                vm.export(format, rangeOnly) { r -> saveLauncher.launch(r.file.name) }
            }, modifier = Modifier.testTag("export_save")) { Text("Salvar em…") }
        }
        last?.let { Text("Último arquivo: ${it.file.name} (${formatBytes(it.bytes)})", color = Kt.Green, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("export_result")) }
        if (format == ExportFormat.VMD)
            Text("VMD para MikuMikuDance e modelos MMD (PMX/PMD) com os nomes de ossos padrão (センター, 上半身, 左腕…). " +
                "30 quadros por segundo, começando no centro do palco. O IK das pernas vem desligado, para as pernas seguirem a captura; " +
                "os ossos de IK acompanham os pés, se você quiser religá-lo no MMD. Feito para modelos em pose A padrão: " +
                "em modelos com outra pose de repouso, os braços podem ficar alguns graus diferentes. Sem expressões faciais.",
                color = Kt.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("vmd_note"))
        else
            Text("BVH/FBX/GLB preservam hierarquia, rotações e duração; compatíveis com Blender, Unity, Unreal e Godot. Unidades e eixos: Y para cima, personagem de frente para +Z.",
                color = Kt.TextDim, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun AnalysisPanel(vm: AnimationViewModel, app: AppViewModel, frame: Int) {
    val clip = vm.clip!!
    val m = clip.meta
    val l = clip.locomotion
    Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionCard("Qualidade da captura") {
            StatRow("Corpo detectado", "%.0f%% dos quadros".format(m.poseDetectionRate * 100))
            StatRow("Mãos detectadas", "%.0f%% (por mão)".format(m.handDetectionRate * 100))
            clip.face?.let { StatRow("Rosto rastreado", "%.0f%% dos quadros".format(it.coverage() * 100)) }
            StatRow("Articulações inferidas", "%.0f%% das amostras".format(m.inferredJointRatio * 100), if (m.inferredJointRatio > 0.3) Kt.Amber else Kt.Text)
            StatRow("Quadros interpolados", "${m.interpolatedFrames}")
            StatRow("Anomalias corrigidas", "${m.anomaliesCorrected}")
            StatRow("Deslizamento dos pés", "%.2f → %.2f m/s".format(m.footSlideBefore, m.footSlideAfter))
        }
        SectionCard("Câmera e chão (estimados)") {
            StatRow("Inclinação da câmera", "%.1f°".format(m.cameraTiltDeg))
            StatRow("Altura da câmera", "%.2f m".format(m.cameraPosition.y))
            StatRow("Chão", if (m.floorFromFit) "ajustado aos contatos" else "estimado pela postura")
            StatRow("FOV assumido", "%.0f°".format(m.horizontalFovDeg))
        }
        if (l != null) SectionCard("Locomoção (estimativa)") {
            StatRow("Passos", "${l.steps}")
            StatRow("Distância", "%.2f m".format(l.distanceMeters))
            StatRow("Velocidade média / máx.", "%.2f / %.2f m/s".format(l.averageSpeed, l.maxSpeed))
            if (l.cadenceStepsPerMin > 0) StatRow("Cadência", "%.0f passos/min".format(l.cadenceStepsPerMin))
            val seg = l.segments.firstOrNull { frame in it.start..it.end }
            StatRow("Agora", seg?.state?.label ?: "—", seg?.let { locomotionColor(it.state) } ?: Kt.Text)
        }
        SectionCard("Mãos neste quadro") {
            for (left in listOf(true, false)) {
                val curls = vm.fingerCurls(left) ?: continue
                val handConf = clip.confidence(frame, HumanSkeleton.FINGERS[if (left) 0 else 1][1][0])
                val names = listOf("Pol", "Ind", "Méd", "Anel", "Mín")
                Text((if (left) "Esquerda" else "Direita") + if (handConf < 0.5f) " — sem dados da IA (pose neutra/mantida)" else "",
                    color = if (handConf < 0.5f) Kt.Red else Kt.Text)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    curls.forEachIndexed { i, c ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Canvas(Modifier.width(22.dp).height(40.dp)) {
                                val f = (c / 240.0).coerceIn(0.0, 1.0).toFloat()
                                drawRect(Kt.SurfaceHi)
                                drawRect(Kt.Teal, topLeft = androidx.compose.ui.geometry.Offset(0f, size.height * (1 - f)), size = androidx.compose.ui.geometry.Size(size.width, size.height * f))
                            }
                            Text(names[i], style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
            Text("Barra = flexão total do dedo (vazia = estendido).", color = Kt.TextDim, style = MaterialTheme.typography.bodySmall)
        }
        clip.face?.let { ft -> SectionCard("Rosto neste quadro") { FaceReadout(ft, frame.coerceIn(0, ft.frameCount - 1)) } }
        SectionCard("Avisos de inferência") {
            m.notes.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, color = Kt.TextDim) }
        }
        OutlinedButton(onClick = { app.startAnalysis(vm.projectId, analyzeVideo = false) }, modifier = Modifier.fillMaxWidth()) {
            Text("Reconstruir novamente (descarta edições)")
        }
        OutlinedButton(onClick = { app.replace(Screen.Setup(vm.projectId)) }, modifier = Modifier.fillMaxWidth()) {
            Text("Alterar configurações e reanalisar o vídeo")
        }
    }
}

@Composable
private fun VideoCompare(vm: AnimationViewModel, modifier: Modifier) {
    val project = vm.project ?: return
    val player = rememberPlayer(project.video.uri)
    val frame by vm.frame.collectAsState()
    val playing by vm.playing.collectAsState()
    val speed by vm.speed.collectAsState()
    // Video drives the clock while playing; when paused the video follows the timeline.
    LaunchedEffect(playing, speed) {
        player.setPlaybackSpeed(speed.toFloat())
        if (playing) {
            player.seekTo(vm.sourceTimeMs(vm.frame.value)); player.play()
            val clip = vm.clip!!
            val endMs = vm.sourceTimeMs(clip.frameCount - 1)
            while (vm.playing.value) {
                val pos = player.currentPosition
                if (pos >= endMs) {
                    if (vm.loop.value) player.seekTo(vm.sourceTimeMs(0)) else { vm.pause(); break }
                }
                vm.timeline?.seek(vm.frameForSourceTime(pos)); vm.refresh()
                delay(16)
            }
            player.pause()
        } else player.pause()
    }
    LaunchedEffect(frame, playing) { if (!playing) player.seekTo(vm.sourceTimeMs(frame)) }
    Box(modifier.background(Color.Black)) {
        VideoSurface(player, Modifier.fillMaxSize())
        Canvas(Modifier.fillMaxSize()) {
            val cf = vm.overlay.getOrNull(frame) ?: return@Canvas
            val vw = project.video.width.toFloat(); val vh = project.video.height.toFloat()
            val s = minOf(size.width / vw, size.height / vh)
            val w = vw * s; val h = vh * s
            drawLandmarks(cf, (size.width - w) / 2, (size.height - h) / 2, w, h)
        }
    }
}

private fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier = this.then(
    Modifier.pointerInputTap(onClick)
)

private fun Modifier.pointerInputTap(onClick: () -> Unit): Modifier =
    this.then(Modifier.pointerInput(Unit) { detectTapGestures { onClick() } })

@Composable
private fun FaceReadout(ft: com.kinetrace.core.motion.FaceTrack, frame: Int) {
    val st = com.kinetrace.core.face.FaceState.of(ft, frame)
    val conf = ft.confidence[frame]
    if (conf < 0.5f) Text(if (conf > 0f) "Rosto não visto neste quadro — expressão interpolada" else "Rosto não visto — expressão neutra",
        color = Kt.Amber, style = MaterialTheme.typography.bodySmall)
    @Composable fun bar(label: String, v: Double) = Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(130.dp), style = MaterialTheme.typography.bodySmall)
        Canvas(Modifier.weight(1f).height(10.dp)) {
            drawRect(Kt.SurfaceHi)
            drawRect(Kt.Teal, size = androidx.compose.ui.geometry.Size(size.width * v.toFloat().coerceIn(0f, 1f), size.height))
        }
        Text("%3.0f%%".format(v * 100), Modifier.width(44.dp), style = MaterialTheme.typography.labelSmall, color = Kt.TextDim)
    }
    fun eye(c: Double) = when { c > 0.6 -> "fechado"; c > 0.3 -> "semicerrado"; else -> "aberto" }
    StatRow("Olho esquerdo / direito", "${eye(st.eyeClosedLeft)} / ${eye(st.eyeClosedRight)}")
    val h = when { st.gazeYawDeg > 4 -> "à esquerda"; st.gazeYawDeg < -4 -> "à direita"; else -> "" }
    val v = when { st.gazePitchDeg > 4 -> "para cima"; st.gazePitchDeg < -4 -> "para baixo"; else -> "" }
    StatRow("Olhar", listOf(h, v).filter { it.isNotEmpty() }.joinToString(" e ").ifEmpty { "à frente" } +
        " (%+.0f°, %+.0f°)".format(st.gazeYawDeg, st.gazePitchDeg))
    bar("Piscar esq.", st.eyeClosedLeft)
    bar("Piscar dir.", st.eyeClosedRight)
    bar("Boca aberta", st.jawOpen)
    bar("Sorriso", st.smile)
    bar("Bico / “O”", maxOf(st.pucker, st.funnel))
    bar("Boca esticada", st.stretch)
    bar("Sobrancelhas ↑", st.browUp)
    bar("Preocupação", st.browInnerUp)
    bar("Sobrancelhas ↓", st.browDown)
    Text("Esquerda/direita são do ponto de vista da pessoa filmada. Exportado como morphs e olhar no VMD e como pesos no JSON/CSV.",
        color = Kt.TextDim, style = MaterialTheme.typography.bodySmall)
}
