package com.kinetrace.mocap.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.kinetrace.mocap.KineTraceApp
import com.kinetrace.mocap.data.Project
import com.kinetrace.mocap.data.ProjectStatus
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(vm: AppViewModel, onGallery: () -> Unit, onFiles: () -> Unit, onCamera: () -> Unit) {
    val projects by vm.projects.collectAsState()
    var newSheet by remember { mutableStateOf(false) }
    var toDelete by remember { mutableStateOf<Project?>(null) }

    Column(Modifier.fillMaxSize().background(Kt.Bg).statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("KineTrace", style = MaterialTheme.typography.headlineMedium, color = Kt.Text)
                Text("Motion capture por vídeo com IA no aparelho", color = Kt.TextDim, style = MaterialTheme.typography.bodyMedium)
            }
            IconButton(onClick = { vm.navigate(Screen.Settings) }, modifier = Modifier.testTag("settings")) {
                Icon(Icons.Default.Settings, "Configurações", tint = Kt.TextDim)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ActionTile("Novo projeto", Icons.Default.Add, Kt.Teal, Modifier.weight(1f).testTag("new_project")) { newSheet = true }
            ActionTile("Importar vídeo", Icons.Default.FolderOpen, Kt.Amber, Modifier.weight(1f).testTag("import_video"), onFiles)
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ActionTile("Galeria", Icons.Default.PhotoLibrary, Kt.Green, Modifier.weight(1f).testTag("gallery"), onGallery)
            ActionTile("Capturar pela câmera", Icons.Default.Videocam, Kt.Red, Modifier.weight(1f).testTag("camera"), onCamera)
        }
        Spacer(Modifier.height(18.dp))
        Text("Projetos recentes", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        if (projects.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text("Nenhum projeto ainda.\nImporte um vídeo de uma pessoa em movimento para começar.", color = Kt.TextDim)
            }
        } else {
            LazyColumn(Modifier.weight(1f).testTag("projects"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(projects, key = { it.id }) { p -> ProjectRow(p, onClick = { vm.open(p) }, onDelete = { toDelete = p }) }
            }
        }
    }

    if (newSheet) {
        ModalBottomSheet(onDismissRequest = { newSheet = false }, containerColor = Kt.Surface) {
            Column(Modifier.padding(16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Origem do vídeo", style = MaterialTheme.typography.titleMedium)
                Text("Dica: filme o corpo inteiro, com boa iluminação e a câmera parada; roupas que contrastem com o fundo ajudam.",
                    color = Kt.TextDim, style = MaterialTheme.typography.bodySmall)
                SheetOption("Galeria de vídeos", Icons.Default.PhotoLibrary) { newSheet = false; onGallery() }
                SheetOption("Arquivos (MP4, MOV, MKV, WebM)", Icons.Default.FolderOpen) { newSheet = false; onFiles() }
                SheetOption("Gravar com a câmera", Icons.Default.Videocam) { newSheet = false; onCamera() }
            }
        }
    }
    toDelete?.let { p ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text("Excluir projeto?") },
            text = { Text("\"${p.name}\" e a captura reconstruída serão removidos. O vídeo original não é apagado.") },
            confirmButton = { TextButton(onClick = { vm.delete(p.id); toDelete = null }) { Text("Excluir", color = Kt.Red) } },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Cancelar") } }
        )
    }
}

@Composable
private fun ActionTile(label: String, icon: ImageVector, color: Color, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(Kt.Surface).clickable(onClick = onClick).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(Modifier.size(38.dp).background(color.copy(alpha = 0.16f), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = color)
        }
        Text(label, style = MaterialTheme.typography.titleSmall, color = Kt.Text)
    }
}

@Composable
private fun SheetOption(label: String, icon: ImageVector, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Kt.SurfaceHi).clickable(onClick = onClick).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Kt.Teal)
        Spacer(Modifier.width(12.dp))
        Text(label)
    }
}

@Composable
private fun ProjectRow(p: Project, onClick: () -> Unit, onDelete: () -> Unit) {
    val context = LocalContext.current
    val thumb = remember(p.id, p.updatedAt) {
        val f = (context.applicationContext as KineTraceApp).projects.thumbFile(p.id)
        if (f.exists()) BitmapFactory.decodeFile(f.absolutePath)?.asImageBitmap() else null
    }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Kt.Surface).clickable(onClick = onClick).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(64.dp).clip(RoundedCornerShape(10.dp)).background(Kt.SurfaceHi), contentAlignment = Alignment.Center) {
            if (thumb != null) Image(thumb, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Icon(Icons.Default.Videocam, null, tint = Kt.TextDim)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(p.name, style = MaterialTheme.typography.titleSmall, maxLines = 1)
            Text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(p.updatedAt)), color = Kt.TextDim, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(4.dp))
            when (p.status) {
                ProjectStatus.READY -> Pill("Pronto • ${p.frameCount} quadros • ${formatTime(p.durationSec)}", Kt.Green)
                ProjectStatus.ANALYZING -> Pill("Em análise", Kt.Amber)
                ProjectStatus.FAILED -> Pill("Falhou: ${p.error ?: ""}".take(40), Kt.Red)
                ProjectStatus.NEW -> Pill("Não processado", Kt.TextDim)
            }
        }
        IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, "Excluir", tint = Kt.TextDim) }
    }
}
