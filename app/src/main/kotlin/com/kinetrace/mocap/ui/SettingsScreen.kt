package com.kinetrace.mocap.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.kinetrace.mocap.BuildConfig
import com.kinetrace.mocap.KineTraceApp
import com.kinetrace.mocap.data.AccelerationMode
import com.kinetrace.mocap.data.QualityMode

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(vm: AppViewModel) {
    val s by vm.settings.collectAsState()
    val app = LocalContext.current.applicationContext as KineTraceApp
    fun upd(t: (com.kinetrace.mocap.data.SettingsState) -> com.kinetrace.mocap.data.SettingsState) = app.settings.update(t)
    val d = vm.device
    Column(Modifier.fillMaxSize().background(Kt.Bg).statusBarsPadding().navigationBarsPadding()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(4.dp)) {
            IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") }
            Text("Configurações", style = MaterialTheme.typography.titleLarge)
        }
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionCard("Aparelho detectado") {
                StatRow("Modelo", "${d.manufacturer} ${d.model}")
                StatRow("Processador", d.soc.ifBlank { "?" })
                StatRow("RAM", "${d.totalRamMb} MB")
                StatRow("Núcleos", "${d.cores}")
                StatRow("Android", "API ${d.sdk}")
                StatRow("Classe", d.tier.label, Kt.Teal)
                StatRow("Modelo automático", d.poseModel(QualityMode.AUTO).removeSuffix(".task"))
                StatRow("Resolução de análise", "${d.analysisMaxSide()} px (lado maior)")
            }
            SectionCard("Inteligência artificial") {
                Text("Qualidade padrão")
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QualityMode.entries.forEach { q -> FilterChip(s.quality == q, { upd { it.copy(quality = q) } }, label = { Text(q.label) }) }
                }
                Text("Aceleração")
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AccelerationMode.entries.forEach { a -> FilterChip(s.acceleration == a, { upd { it.copy(acceleration = a) } }, label = { Text(a.label) }) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) { Text("Rastrear mãos por padrão", Modifier.weight(1f)); Switch(s.trackHands, { v -> upd { it.copy(trackHands = v) } }) }
                Row(verticalAlignment = Alignment.CenterVertically) { Text("Rastrear rosto por padrão", Modifier.weight(1f)); Switch(s.trackFace, { v -> upd { it.copy(trackFace = v) } }) }
                Text("Taxa de quadros padrão: ${s.defaultFps} fps")
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(15, 24, 30, 60).forEach { f -> FilterChip(s.defaultFps == f, { upd { it.copy(defaultFps = f) } }, label = { Text("$f") }) }
                }
            }
            SectionCard("Reconstrução") {
                Text("FOV padrão da câmera: %.0f°".format(s.fovDeg))
                Slider(s.fovDeg, { v -> upd { it.copy(fovDeg = v) } }, valueRange = 30f..120f)
                Text("Suavização padrão: %.1f".format(s.smoothing))
                Slider(s.smoothing, { v -> upd { it.copy(smoothing = v) } }, valueRange = 0f..2f)
                Row(verticalAlignment = Alignment.CenterVertically) { Text("Foot locking", Modifier.weight(1f)); Switch(s.footLocking, { v -> upd { it.copy(footLocking = v) } }) }
                Row(verticalAlignment = Alignment.CenterVertically) { Text("Root motion (deslocamento)", Modifier.weight(1f)); Switch(s.rootMotion, { v -> upd { it.copy(rootMotion = v) } }) }
            }
            SectionCard("Exportação") {
                Row(verticalAlignment = Alignment.CenterVertically) { Text("BVH em centímetros (senão metros)", Modifier.weight(1f)); Switch(s.bvhCentimeters, { v -> upd { it.copy(bvhCentimeters = v) } }) }
                Row(verticalAlignment = Alignment.CenterVertically) { Text("GLB/FBX com o manequim (malha com pele)", Modifier.weight(1f)); Switch(s.glbIncludeMesh, { v -> upd { it.copy(glbIncludeMesh = v) } }) }
            }
            SectionCard("Sobre") {
                StatRow("Versão", BuildConfig.VERSION_NAME)
                Text("Processamento 100% no aparelho. Nenhum vídeo é enviado para servidores.", color = Kt.TextDim, style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { vm.navigate(Screen.Licenses) }, modifier = Modifier.fillMaxWidth()) { Text("Licenças e créditos") }
            }
        }
    }
}
