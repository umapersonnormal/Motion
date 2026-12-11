package com.kinetrace.mocap

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.core.content.FileProvider
import com.kinetrace.mocap.ui.AnimationScreen
import com.kinetrace.mocap.ui.AppViewModel
import com.kinetrace.mocap.ui.HomeScreen
import com.kinetrace.mocap.ui.Kt
import com.kinetrace.mocap.ui.KineTraceTheme
import com.kinetrace.mocap.ui.LicensesScreen
import com.kinetrace.mocap.ui.ProcessingScreen
import com.kinetrace.mocap.ui.Screen
import com.kinetrace.mocap.ui.SettingsScreen
import com.kinetrace.mocap.ui.SetupScreen
import java.io.File

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()
    private var pendingCapture: Uri? = null

    private val pickGallery = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let { vm.importVideo(it) } }
    private val pickFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { vm.importVideo(it) } }
    private val recordVideo = registerForActivityResult(ActivityResultContracts.CaptureVideo()) { ok ->
        val uri = pendingCapture
        if (ok && uri != null) vm.importVideo(uri) else if (!ok) vm.showMessage("Gravação cancelada")
    }
    private val notifPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        if (Build.VERSION.SDK_INT >= 33) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        if (savedInstanceState == null) handleIncoming(intent)
        setContent { KineTraceTheme { AppRoot() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncoming(intent)
    }

    private fun handleIncoming(intent: Intent?) {
        val uri: Uri? = when (intent?.action) {
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            Intent.ACTION_VIEW -> intent.data
            else -> null
        }
        uri?.let { vm.importVideo(it) }
    }

    fun openGallery() = pickGallery.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
    fun openFiles() = pickFile.launch(arrayOf("video/*", "video/mp4", "video/quicktime", "video/x-matroska", "video/webm", "application/octet-stream"))
    fun openCamera() {
        val dir = File(filesDir, "captures").apply { mkdirs() }
        val f = File(dir, "kinetrace_${System.currentTimeMillis()}.mp4")
        val uri = FileProvider.getUriForFile(this, "$packageName.files", f)
        pendingCapture = uri
        try { recordVideo.launch(uri) } catch (e: Exception) { vm.showMessage("Nenhum app de câmera disponível para gravar vídeo.") }
    }

    @Composable
    private fun AppRoot() {
        val stack by vm.stack.collectAsState()
        val msg by vm.message.collectAsState()
        val busy by vm.busy.collectAsState()
        val snack = remember { SnackbarHostState() }
        LaunchedEffect(msg) { msg?.let { snack.showSnackbar(it); vm.clearMessage() } }
        BackHandler(enabled = stack.size > 1) { vm.back() }
        Surface(Modifier.fillMaxSize(), color = Kt.Bg, contentColor = Kt.Text) { Box(Modifier.fillMaxSize()) {
            // No animated transition: the 3D viewport is a SurfaceView, whose surface must not be scaled/moved.
            stack.last().let { screen ->
                when (screen) {
                    Screen.Home -> HomeScreen(vm, onGallery = ::openGallery, onFiles = ::openFiles, onCamera = ::openCamera)
                    is Screen.Setup -> SetupScreen(vm, screen.projectId)
                    is Screen.Processing -> ProcessingScreen(vm, screen.projectId)
                    is Screen.Animation -> AnimationScreen(vm, screen.projectId)
                    Screen.Settings -> SettingsScreen(vm)
                    Screen.Licenses -> LicensesScreen(vm)
                }
            }
            if (busy) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            SnackbarHost(snack, Modifier.align(Alignment.BottomCenter))
        } }
    }
}
