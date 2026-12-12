package com.kinetrace.stage

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.kinetrace.stage.ui.KineStageTheme
import com.kinetrace.stage.ui.LibraryScreen
import com.kinetrace.stage.ui.LicensesScreen
import com.kinetrace.stage.ui.StageScreen
import com.kinetrace.stage.ui.StageViewModel

class MainActivity : ComponentActivity() {
    private val vm: StageViewModel by viewModels()

    private val pickFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) vm.importUris(uris) }
    private val pickTree = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let { vm.importTree(it) } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        if (savedInstanceState == null) handleIncoming(intent)
        setContent {
            KineStageTheme {
              // test tags double as resource ids so UI automation (adb / UiAutomator) can find controls
              Box(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }) {
                var screen by rememberSaveable { mutableStateOf("library") }
                BackHandler(enabled = screen != "library") { if (screen == "stage") vm.pause(); screen = "library" }
                when (screen) {
                    "stage" -> StageScreen(vm, onBack = { vm.pause(); screen = "library" })
                    "licenses" -> LicensesScreen(onBack = { screen = "library" })
                    else -> LibraryScreen(
                        vm,
                        onImportFiles = { pickFiles.launch(arrayOf("*/*")) },
                        onImportFolder = { pickTree.launch(null) },
                        onOpenStage = { screen = "stage" },
                        onLicenses = { screen = "licenses" })
                }
              }
            }
        }
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); handleIncoming(intent) }

    private fun handleIncoming(intent: Intent?) {
        if (BuildConfig.DEBUG && intent != null) {
            // test hooks (debug builds only): am start --ei debugShading N --ez selfShadow false ...
            if (intent.hasExtra("debugShading")) vm.renderer.debugShading = intent.getIntExtra("debugShading", 0)
            if (intent.hasExtra("selfShadow")) vm.stage.settings.selfShadow = intent.getBooleanExtra("selfShadow", true)
            if (intent.hasExtra("groundShadow")) vm.stage.settings.groundShadow = intent.getBooleanExtra("groundShadow", true)
            if (intent.hasExtra("edges")) vm.stage.settings.edges = intent.getBooleanExtra("edges", true)
            vm.requestRender()
        }
        val uri: Uri? = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            else -> null
        }
        uri?.let { vm.importUris(listOf(it)) }
    }
}
