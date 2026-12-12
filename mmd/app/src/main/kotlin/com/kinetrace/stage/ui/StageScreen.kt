package com.kinetrace.stage.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.kinetrace.stage.render.GlView
import com.kinetrace.stage.ui.icons.Loop
import com.kinetrace.stage.ui.icons.Pause
import com.kinetrace.stage.ui.icons.SkipNext
import com.kinetrace.stage.ui.icons.SkipPrevious

enum class Panel(val label: String) { MODELS("Modelos"), MOTION("Movimento"), PHYSICS("Física"), LIGHT("Luz e sombra"), MORPHS("Expressões"), CAMERA("Câmera"), INFO("Info") }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StageScreen(vm: StageViewModel, onBack: () -> Unit) {
    val frame by vm.frame.collectAsState()
    val models by vm.models.collectAsState()
    val active by vm.active.collectAsState()
    val busy by vm.busy.collectAsState()
    val message by vm.message.collectAsState()
    val snack = remember { SnackbarHostState() }
    var panel by remember { mutableStateOf<Panel?>(null) }
    var loop by remember { mutableStateOf(vm.stage.settings.loop) }
    var speed by remember { mutableFloatStateOf(vm.stage.settings.speed) }
    var scrubbing by remember { mutableStateOf<Float?>(null) }

    LaunchedEffect(message) { message?.let { snack.showSnackbar(it); vm.showMessage(null) } }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Viewport(vm, Modifier.fillMaxSize())

        // top bar
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("back")) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar", tint = Color.White) }
            val m = models.firstOrNull { it.id == active }
            Column(Modifier.weight(1f)) {
                Text(m?.name ?: "Palco vazio", color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(m?.motion, "${frame.fps} fps").joinToString(" · "), color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
        }
        if (models.isEmpty()) {
            Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Nenhum modelo no palco", color = Color.White, style = MaterialTheme.typography.titleMedium)
                Text("Abra \"Modelos\" abaixo ou volte à biblioteca e toque em um modelo.", color = Color.White.copy(alpha = 0.7f))
            }
        }

        // bottom: tools + timeline + transport
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xCC0F0D16)).navigationBarsPadding().padding(horizontal = 8.dp, vertical = 4.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Panel.entries.forEach { p ->
                    AssistChip(onClick = { panel = p }, label = { Text(p.label) }, modifier = Modifier.testTag("panel:${p.name}"),
                        colors = AssistChipDefaults.assistChipColors(containerColor = Ks.SurfaceHi, labelColor = Ks.Text))
                }
            }
            val max = frame.maxFrame
            val shown = scrubbing ?: frame.frame
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("%d / %d".format(shown.toInt(), max), color = Ks.TextDim, style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(96.dp))
                Slider(value = shown.coerceIn(0f, maxOf(1, max).toFloat()), onValueChange = { scrubbing = it; vm.seek(it) }, onValueChangeFinished = { scrubbing = null },
                    valueRange = 0f..maxOf(1, max).toFloat(), enabled = max > 0, modifier = Modifier.weight(1f).testTag("timeline"),
                    colors = SliderDefaults.colors(thumbColor = Ks.Pink, activeTrackColor = Ks.Pink))
                Text(time(shown), color = Ks.TextDim, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(start = 6.dp))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { vm.seek(0f) }) { Text("|◀", color = Ks.Text) }
                IconButton(onClick = { vm.step(-1) }, modifier = Modifier.testTag("stepBack")) { Icon(Icons.Filled.SkipPrevious, "Quadro anterior", tint = Ks.Text) }
                FilledIconButton(onClick = { vm.togglePlay() }, modifier = Modifier.testTag("play"), colors = IconButtonDefaults.filledIconButtonColors(containerColor = Ks.Pink)) {
                    if (frame.playing) Icon(Icons.Filled.Pause, "Pausar", tint = Color.Black) else Icon(Icons.Filled.PlayArrow, "Reproduzir", tint = Color.Black)
                }
                IconButton(onClick = { vm.step(1) }, modifier = Modifier.testTag("stepFwd")) { Icon(Icons.Filled.SkipNext, "Próximo quadro", tint = Ks.Text) }
                IconButton(onClick = { loop = !loop; vm.stage.settings.loop = loop }, modifier = Modifier.testTag("loop")) { Icon(Icons.Filled.Loop, "Repetir", tint = if (loop) Ks.Pink else Ks.TextDim) }
                TextButton(onClick = {
                    speed = when (speed) { 1f -> 2f; 2f -> 0.25f; 0.25f -> 0.5f; else -> 1f }
                    vm.setSpeed(speed)
                }, modifier = Modifier.testTag("speed")) { Text("${if (speed < 1f) speed.toString() else speed.toInt().toString()}×") }
            }
        }
        SnackbarHost(snack, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 56.dp))
    }

    panel?.let { p ->
        ModalBottomSheet(onDismissRequest = { panel = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = p == Panel.MORPHS || p == Panel.INFO), containerColor = Ks.Surface) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 24.dp).testTag("sheet:${p.name}")) {
                Text(p.label, style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                when (p) {
                    Panel.MODELS -> ModelsPanel(vm)
                    Panel.MOTION -> MotionPanel(vm)
                    Panel.PHYSICS -> PhysicsPanel(vm)
                    Panel.LIGHT -> LightPanel(vm)
                    Panel.MORPHS -> MorphPanel(vm)
                    Panel.CAMERA -> CameraPanel(vm)
                    Panel.INFO -> InfoPanel(vm)
                }
            }
        }
    }
    busy?.let { BusyDialog(it) }
}

private fun time(frame: Float): String { val s = (frame / 30f).toInt(); return "%d:%02d".format(s / 60, s % 60) }

/** 3D view: one finger orbits, two fingers pan and zoom, double tap re-frames. */
@Composable
private fun Viewport(vm: StageViewModel, modifier: Modifier) {
    val context = LocalContext.current
    val view = remember { GlView(context, vm.renderer) }
    DisposableEffect(view) { vm.attachView(view); onDispose { vm.attachView(null) } }
    Box(modifier.testTag("viewport")) {
        AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
        Box(Modifier.fillMaxSize().pointerInput(Unit) {
            val cam = vm.renderer.camera
            var lastTap = 0L
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                var moved = 0f; var multi = false
                while (true) {
                    val event = awaitPointerEvent()
                    val pressed = event.changes.filter { it.pressed }
                    if (pressed.isEmpty()) break
                    if (pressed.size >= 2) {
                        multi = true
                        val zoom = event.calculateZoom(); val pan = event.calculatePan()
                        if (zoom != 1f) cam.zoom(zoom)
                        cam.pan(pan.x, pan.y, size.height.toFloat())
                        moved += pan.getDistance() + kotlin.math.abs(zoom - 1f) * 100
                    } else if (!multi) {
                        val d = pressed[0].positionChange()
                        cam.orbit(d.x, d.y); moved += d.getDistance()
                    }
                    if (moved > 8f) vm.stage.settings.useMotionCamera = false
                    event.changes.forEach { it.consume() }
                    vm.requestRender()
                }
                if (!multi && moved < 8f) {
                    val now = down.uptimeMillis
                    if (now - lastTap < 300) { cam.reset(); vm.requestRender() }
                    lastTap = now
                }
            }
        })
    }
}
