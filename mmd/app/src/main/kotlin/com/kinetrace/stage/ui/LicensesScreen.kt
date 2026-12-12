package com.kinetrace.stage.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LicensesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val text = remember { runCatching { context.assets.open("licenses.txt").bufferedReader().readText() }.getOrDefault("licenses.txt ausente") }
    Scaffold(containerColor = Ks.Bg, topBar = {
        TopAppBar(title = { Text("Licenças") }, colors = TopAppBarDefaults.topAppBarColors(containerColor = Ks.Bg),
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Voltar") } })
    }) { pad ->
        Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(pad).padding(16.dp).fillMaxSize().verticalScroll(rememberScrollState()).testTag("licenseText"))
    }
}
