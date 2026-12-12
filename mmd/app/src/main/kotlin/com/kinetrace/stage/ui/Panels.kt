package com.kinetrace.stage.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kinetrace.core.math.Vec3
import com.kinetrace.stage.data.ItemKind
import com.kinetrace.stage.data.LibraryItem

@Composable
private fun SwitchRow(label: String, checked: Boolean, tag: String, sub: String? = null, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label)
            sub?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Ks.TextDim) }
        }
        Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.testTag(tag))
    }
}

@Composable
private fun SliderRow(label: String, value: Float, range: ClosedFloatingPointRange<Float>, tag: String, fmt: (Float) -> String = { "%.2f".format(it) }, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row { Text(label, Modifier.weight(1f)); Text(fmt(value), color = Ks.TextDim, style = MaterialTheme.typography.labelSmall) }
        Slider(value = value, onValueChange = onChange, valueRange = range, modifier = Modifier.testTag(tag))
    }
}

@Composable
private fun PickList(items: List<LibraryItem>, empty: String, onPick: (LibraryItem) -> Unit) {
    if (items.isEmpty()) { Text(empty, color = Ks.TextDim, style = MaterialTheme.typography.bodySmall); return }
    LazyColumn(Modifier.heightIn(max = 260.dp)) {
        items(items, key = { it.file.absolutePath }) { it ->
            Column(Modifier.fillMaxWidth().clickable { onPick(it) }.padding(vertical = 8.dp).testTag("pick:${it.title}")) {
                Text(it.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(it.subtitle, color = Ks.TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun ModelsPanel(vm: StageViewModel) {
    val models by vm.models.collectAsState()
    val active by vm.active.collectAsState()
    val items by vm.items.collectAsState()
    if (models.isEmpty()) Text("Nenhum modelo no palco.", color = Ks.TextDim)
    models.forEach { m ->
        Row(Modifier.fillMaxWidth().clickable { vm.setActive(m.id) }, verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = m.id == active, onClick = { vm.setActive(m.id) })
            Column(Modifier.weight(1f)) {
                Text(m.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(m.motion?.let { "Movimento: $it" } ?: "Sem movimento", style = MaterialTheme.typography.bodySmall, color = Ks.TextDim)
            }
            TextButton(onClick = { vm.toggleVisible(m.id) }) { Text(if (m.visible) "Ocultar" else "Mostrar") }
            IconButton(onClick = { vm.removeModel(m.id) }, modifier = Modifier.testTag("removeModel")) { Icon(Icons.Filled.Delete, "Tirar do palco") }
        }
    }
    HorizontalDivider(Modifier.padding(vertical = 8.dp))
    Text("Adicionar ao palco", style = MaterialTheme.typography.titleMedium)
    PickList(items.filter { it.kind == ItemKind.MODEL }, "Importe modelos na biblioteca primeiro.") { vm.addModel(it) }
}

@Composable
fun MotionPanel(vm: StageViewModel) {
    val models by vm.models.collectAsState()
    val active by vm.active.collectAsState()
    val camera by vm.cameraName.collectAsState()
    val audio by vm.audioName.collectAsState()
    val items by vm.items.collectAsState()
    var tab by remember { mutableIntStateOf(0) }
    val m = models.firstOrNull { it.id == active }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Modelo: ${m?.name ?: "—"}", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (m?.motion != null) TextButton(onClick = { vm.clearMotion(m.id) }) { Text("Tirar ${m.motion}", maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Câmera: ${camera ?: "livre"}", Modifier.weight(1f), maxLines = 1)
        if (camera != null) IconButton(onClick = { vm.clearCamera() }) { Icon(Icons.Filled.Close, "Tirar câmera") }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Música: ${audio ?: "nenhuma"}", Modifier.weight(1f), maxLines = 1)
        if (audio != null) IconButton(onClick = { vm.clearAudio() }) { Icon(Icons.Filled.Close, "Tirar música") }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = 6.dp)) {
        listOf("Movimentos", "Poses", "Câmera", "Música").forEachIndexed { i, l -> FilterChip(selected = tab == i, onClick = { tab = i }, label = { Text(l) }) }
    }
    when (tab) {
        0 -> PickList(items.filter { it.kind == ItemKind.MOTION }, "Nenhum .vmd na biblioteca.") { vm.applyMotion(it) }
        1 -> PickList(items.filter { it.kind == ItemKind.POSE }, "Nenhum .vpd na biblioteca.") { vm.applyMotion(it) }
        2 -> PickList(items.filter { it.kind == ItemKind.CAMERA }, "Nenhuma câmera .vmd na biblioteca.") { vm.applyMotion(it) }
        else -> PickList(items.filter { it.kind == ItemKind.AUDIO }, "Nenhum áudio na biblioteca.") { vm.setAudio(it) }
    }
}

@Composable
fun PhysicsPanel(vm: StageViewModel) {
    val s = vm.stage.settings
    val models by vm.models.collectAsState()
    var enabled by remember { mutableStateOf(s.physicsEnabled) }
    var rigid by remember { mutableStateOf(s.showRigidBodies) }
    var gravity by remember { mutableFloatStateOf(s.gravity) }
    val bodies = models.sumOf { it.rigidBodies }; val joints = models.sumOf { it.joints }
    Text("$bodies corpos rígidos · $joints juntas (Bullet, 60 Hz)", color = Ks.TextDim, style = MaterialTheme.typography.bodySmall)
    SwitchRow("Física ligada", enabled, "physicsSwitch", "Cabelo, saia e acessórios simulados em tempo real") { enabled = it; s.physicsEnabled = it; vm.resetPhysics() }
    SwitchRow("Mostrar corpos rígidos", rigid, "rigidSwitch", "Verde: segue o osso · Vermelho: física · Amarelo: física + posição do osso") { rigid = it; s.showRigidBodies = it; vm.requestRender() }
    SliderRow("Gravidade", gravity, 0f..300f, "gravity", { "%.0f".format(it) }) { gravity = it; s.gravity = it }
    OutlinedButton(onClick = { vm.resetPhysics() }, modifier = Modifier.testTag("resetPhysics")) { Text("Reiniciar física") }
}

@Composable
fun LightPanel(vm: StageViewModel) {
    val s = vm.stage.settings
    val camera by vm.cameraName.collectAsState()
    var lx by remember { mutableFloatStateOf(s.lightDir.x.toFloat()) }
    var ly by remember { mutableFloatStateOf(s.lightDir.y.toFloat()) }
    var lz by remember { mutableFloatStateOf(s.lightDir.z.toFloat()) }
    var r by remember { mutableFloatStateOf(s.lightColor.x.toFloat()) }
    var g by remember { mutableFloatStateOf(s.lightColor.y.toFloat()) }
    var b by remember { mutableFloatStateOf(s.lightColor.z.toFloat()) }
    var ground by remember { mutableStateOf(s.groundShadow) }
    var self by remember { mutableStateOf(s.selfShadow) }
    var edges by remember { mutableStateOf(s.edges) }
    var edgeScale by remember { mutableFloatStateOf(s.edgeScale) }
    var floor by remember { mutableStateOf(s.showFloor) }
    var dark by remember { mutableStateOf(s.darkBackground) }
    var vmdLight by remember { mutableStateOf(s.useMotionLight) }
    fun applyDir() { s.lightDir = Vec3(lx.toDouble(), ly.toDouble(), lz.toDouble()); vm.requestRender() }
    fun applyColor() { s.lightColor = Vec3(r.toDouble(), g.toDouble(), b.toDouble()); vm.requestRender() }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        if (camera != null) SwitchRow("Luz do VMD de câmera", vmdLight, "vmdLight", "Usa as chaves de luz do movimento, quando houver") { vmdLight = it; s.useMotionLight = it }
        Text("Direção da luz (MMD)", style = MaterialTheme.typography.titleMedium)
        SliderRow("X", lx, -1f..1f, "lightX") { lx = it; applyDir() }
        SliderRow("Y", ly, -1f..1f, "lightY") { ly = it; applyDir() }
        SliderRow("Z", lz, -1f..1f, "lightZ") { lz = it; applyDir() }
        Text("Cor da luz", style = MaterialTheme.typography.titleMedium)
        SliderRow("R", r, 0f..1f, "lightR", { "%.0f".format(it * 255) }) { r = it; applyColor() }
        SliderRow("G", g, 0f..1f, "lightG", { "%.0f".format(it * 255) }) { g = it; applyColor() }
        SliderRow("B", b, 0f..1f, "lightB", { "%.0f".format(it * 255) }) { b = it; applyColor() }
        TextButton(onClick = { lx = -0.5f; ly = -1f; lz = 0.5f; r = 154 / 255f; g = r; b = r; applyDir(); applyColor() }) { Text("Luz padrão do MMD") }
        HorizontalDivider(Modifier.padding(vertical = 6.dp))
        SwitchRow("Sombra no chão", ground, "groundShadow") { ground = it; s.groundShadow = it; vm.requestRender() }
        SwitchRow("Auto-sombra", self, "selfShadow", "Sombras projetadas sobre o próprio modelo") { self = it; s.selfShadow = it; vm.requestRender() }
        SwitchRow("Contorno (edge)", edges, "edges") { edges = it; s.edges = it; vm.requestRender() }
        SliderRow("Espessura do contorno", edgeScale, 0f..3f, "edgeScale") { edgeScale = it; s.edgeScale = it; vm.requestRender() }
        SwitchRow("Chão e grade", floor, "floor") { floor = it; s.showFloor = it; vm.requestRender() }
        SwitchRow("Fundo escuro", dark, "darkBg") { dark = it; s.darkBackground = it; vm.requestRender() }
    }
}

@Composable
fun MorphPanel(vm: StageViewModel) {
    val morphs by vm.morphs.collectAsState()
    var group by remember { mutableIntStateOf(-1) }
    if (morphs.isEmpty()) { Text("O modelo selecionado não tem expressões.", color = Ks.TextDim); return }
    val names = listOf("Sobrancelha", "Olhos", "Boca", "Outros")
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(selected = group == -1, onClick = { group = -1 }, label = { Text("Todas") })
        names.forEachIndexed { i, n -> FilterChip(selected = group == i + 1, onClick = { group = i + 1 }, label = { Text(n) }) }
    }
    TextButton(onClick = { vm.resetMorphs() }) { Text("Zerar expressões") }
    val shown = morphs.filter { group == -1 || it.panel == group || (group == 4 && it.panel == 0) }
    LazyColumn(Modifier.heightIn(max = 420.dp)) {
        items(shown, key = { it.index }) { m ->
            Column(Modifier.padding(vertical = 2.dp)) {
                Row { Text(m.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis); Text(if (m.animated) "movimento" else "%.2f".format(m.value), color = Ks.TextDim, style = MaterialTheme.typography.labelSmall) }
                Slider(value = m.value, onValueChange = { vm.setMorph(m.index, it) }, enabled = !m.animated, modifier = Modifier.testTag("morph:${m.name}"))
            }
        }
    }
}

@Composable
fun CameraPanel(vm: StageViewModel) {
    val s = vm.stage.settings
    val camera by vm.cameraName.collectAsState()
    var useVmd by remember { mutableStateOf(s.useMotionCamera) }
    var fov by remember { mutableFloatStateOf(vm.renderer.camera.fovDeg) }
    if (camera != null) SwitchRow("Câmera do VMD ($camera)", useVmd, "vmdCamera", "Arrastar a tela troca para a câmera livre") { useVmd = it; s.useMotionCamera = it; vm.requestRender() }
    else Text("Câmera livre: um dedo gira, dois dedos movem e aproximam, toque duplo centraliza.", color = Ks.TextDim, style = MaterialTheme.typography.bodySmall)
    SliderRow("Campo de visão (câmera livre)", fov, 10f..90f, "fov", { "%.0f°".format(it) }) { fov = it; vm.renderer.camera.fovDeg = it; vm.requestRender() }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { vm.renderer.camera.reset(); useVmd = false; s.useMotionCamera = false; vm.requestRender() }) { Text("Frente") }
        OutlinedButton(onClick = { vm.renderer.camera.apply { reset(); yawDeg = 90f }; useVmd = false; s.useMotionCamera = false; vm.requestRender() }) { Text("Lado") }
        OutlinedButton(onClick = { vm.renderer.camera.apply { reset(); yawDeg = 180f }; useVmd = false; s.useMotionCamera = false; vm.requestRender() }) { Text("Costas") }
    }
}

@Composable
fun InfoPanel(vm: StageViewModel) {
    val models by vm.models.collectAsState()
    val active by vm.active.collectAsState()
    val m = models.firstOrNull { it.id == active } ?: run { Text("Nenhum modelo selecionado.", color = Ks.TextDim); return }
    Column(Modifier.verticalScroll(rememberScrollState()).heightIn(max = 560.dp)) {
        Text(m.name, style = MaterialTheme.typography.titleMedium)
        Text("${m.format} · ${m.vertices} vértices · ${m.faces} faces · ${m.materials} materiais · ${m.bones} ossos · ${m.morphs} expressões · ${m.rigidBodies} corpos rígidos · ${m.joints} juntas",
            color = Ks.TextDim, style = MaterialTheme.typography.bodySmall)
        if (m.missingTextures.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text("Texturas não encontradas (${m.missingTextures.size})", color = Ks.Gold)
            Text(m.missingTextures.joinToString("\n"), style = MaterialTheme.typography.bodySmall, color = Ks.TextDim)
            Text("Importe a pasta inteira do modelo ou o arquivo ZIP/RAR original para trazer as texturas.", style = MaterialTheme.typography.bodySmall)
        }
        if (m.unboundBones.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text("Ossos do movimento ausentes no modelo (${m.unboundBones.size})", color = Ks.Gold)
            Text(m.unboundBones.take(40).joinToString(", "), style = MaterialTheme.typography.bodySmall, color = Ks.TextDim)
        }
        Spacer(Modifier.height(8.dp))
        Text("Comentário / termos de uso do autor", style = MaterialTheme.typography.titleMedium)
        Text(m.comment.ifBlank { "(sem comentário)" }.replace("\r", ""), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("modelComment"))
        Spacer(Modifier.width(1.dp))
    }
}
