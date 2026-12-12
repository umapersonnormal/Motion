package com.kinetrace.stage.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kinetrace.stage.data.ItemKind
import com.kinetrace.stage.data.LibraryItem
import com.kinetrace.stage.ui.icons.FolderOpen

private val tabs = listOf(
    "Modelos" to setOf(ItemKind.MODEL),
    "Movimentos" to setOf(ItemKind.MOTION, ItemKind.POSE),
    "Câmera" to setOf(ItemKind.CAMERA),
    "Áudio" to setOf(ItemKind.AUDIO))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(vm: StageViewModel, onImportFiles: () -> Unit, onImportFolder: () -> Unit, onOpenStage: () -> Unit, onLicenses: () -> Unit) {
    val items by vm.items.collectAsState()
    val busy by vm.busy.collectAsState()
    val message by vm.message.collectAsState()
    val models by vm.models.collectAsState()
    val snack = remember { SnackbarHostState() }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf<LibraryItem?>(null) }

    LaunchedEffect(message) { message?.let { snack.showSnackbar(it); vm.showMessage(null) } }

    Scaffold(
        containerColor = Ks.Bg,
        snackbarHost = { SnackbarHost(snack) },
        topBar = {
            TopAppBar(
                title = { Column { Text("KineStage"); Text("Biblioteca", style = MaterialTheme.typography.labelSmall, color = Ks.TextDim) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Ks.Bg),
                actions = {
                    IconButton(onClick = onLicenses, modifier = Modifier.testTag("licenses")) { Icon(Icons.Filled.Info, "Licenças") }
                    TextButton(onClick = onOpenStage, modifier = Modifier.testTag("openStage")) {
                        Icon(Icons.Filled.PlayArrow, null); Spacer(Modifier.width(4.dp)); Text(if (models.isEmpty()) "Palco" else "Palco (${models.size})")
                    }
                })
        },
        floatingActionButton = {
            Box {
                ExtendedFloatingActionButton(onClick = { menu = true }, icon = { Icon(Icons.Filled.Add, null) }, text = { Text("Importar") }, modifier = Modifier.testTag("import"))
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Column { Text("Arquivos"); Text("PMX, PMD, VMD, VPD, ZIP, RAR, áudio", style = MaterialTheme.typography.labelSmall, color = Ks.TextDim) } },
                        leadingIcon = { Icon(Icons.Filled.Add, null) }, onClick = { menu = false; onImportFiles() }, modifier = Modifier.testTag("importFiles"))
                    DropdownMenuItem(text = { Column { Text("Pasta do modelo"); Text("modelo + texturas", style = MaterialTheme.typography.labelSmall, color = Ks.TextDim) } },
                        leadingIcon = { Icon(Icons.Filled.FolderOpen, null) }, onClick = { menu = false; onImportFolder() }, modifier = Modifier.testTag("importFolder"))
                }
            }
        }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            PrimaryTabRow(selectedTabIndex = tab, containerColor = Ks.Bg) {
                tabs.forEachIndexed { i, (label, kinds) ->
                    val n = items.count { it.kind in kinds }
                    Tab(selected = tab == i, onClick = { tab = i }, text = { Text(if (n > 0) "$label ($n)" else label, maxLines = 1) }, modifier = Modifier.testTag("tab$i"))
                }
            }
            val kinds = tabs[tab].second
            val list = items.filter { it.kind in kinds }
            if (list.isEmpty()) EmptyHint(tab)
            else LazyColumn(contentPadding = PaddingValues(12.dp, 12.dp, 12.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.testTag("libraryList")) {
                items(list, key = { it.file.absolutePath }) { item ->
                    ItemCard(item,
                        onOpen = {
                            when (item.kind) {
                                ItemKind.MODEL -> vm.addModel(item) { onOpenStage() }
                                ItemKind.AUDIO -> { vm.setAudio(item); onOpenStage() }
                                else -> { vm.applyMotion(item); onOpenStage() }
                            }
                        },
                        onDelete = { confirmDelete = item })
                }
            }
        }
    }

    confirmDelete?.let { item ->
        val n = vm.library.packageItems(item, items)
        AlertDialog(onDismissRequest = { confirmDelete = null },
            title = { Text("Remover da biblioteca?") },
            text = { Text(if (n > 1) "\"${item.title}\" veio de um pacote com $n itens; o pacote inteiro (e suas texturas) será removido." else "\"${item.title}\" será removido do aplicativo.") },
            confirmButton = { TextButton(onClick = { vm.delete(item); confirmDelete = null }) { Text("Remover") } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancelar") } })
    }

    busy?.let { BusyDialog(it) }
}

@Composable
private fun ItemCard(item: LibraryItem, onOpen: () -> Unit, onDelete: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = Ks.Surface), modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen).testTag("item:${item.title}")) {
        Row(Modifier.padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(item.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(item.subtitle, style = MaterialTheme.typography.bodySmall, color = Ks.TextDim, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val action = when (item.kind) {
                    ItemKind.MODEL -> "Toque para colocar no palco"
                    ItemKind.MOTION -> "Toque para aplicar ao modelo selecionado"
                    ItemKind.POSE -> "Pose · toque para aplicar ao modelo selecionado"
                    ItemKind.CAMERA -> "Toque para usar como câmera"
                    ItemKind.AUDIO -> "Toque para usar como música"
                }
                Text(action, style = MaterialTheme.typography.labelSmall, color = Ks.Pink)
            }
            IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, "Remover", tint = Ks.TextDim) }
        }
    }
}

@Composable
private fun EmptyHint(tab: Int) {
    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(when (tab) { 0 -> "Nenhum modelo"; 1 -> "Nenhum movimento"; 2 -> "Nenhuma câmera"; else -> "Nenhum áudio" }, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        Text(when (tab) {
            0 -> "Importe um modelo .pmx ou .pmd. Para trazer as texturas junto, escolha \"Pasta do modelo\" ou importe o .zip/.rar em que ele veio."
            1 -> "Importe arquivos .vmd (movimento) ou .vpd (pose)."
            2 -> "Movimentos de câmera são arquivos .vmd com chaves de câmera/luz."
            else -> "Importe uma música (mp3, wav, ogg, m4a) para tocar junto com a dança."
        }, color = Ks.TextDim, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun BusyDialog(text: String) {
    Dialog(onDismissRequest = {}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)) {
        Card(colors = CardDefaults.cardColors(containerColor = Ks.SurfaceHi)) {
            Row(Modifier.padding(20.dp).testTag("busy"), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(28.dp))
                Spacer(Modifier.width(16.dp))
                Text(text, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
