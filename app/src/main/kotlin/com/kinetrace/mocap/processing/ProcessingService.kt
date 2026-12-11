package com.kinetrace.mocap.processing

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.kinetrace.core.reconstruction.NoBodyDetectedException
import com.kinetrace.mocap.KineTraceApp
import com.kinetrace.mocap.MainActivity
import com.kinetrace.mocap.R
import com.kinetrace.mocap.data.ProjectStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Foreground service so analysis of long videos continues with the screen off or the app in the
 * background. Holds a partial wake lock only while working.
 */
class ProcessingService : LifecycleService() {
    private var job: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent): IBinder? = super.onBind(intent)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_CANCEL -> { job?.cancel(); return START_NOT_STICKY }
        }
        val id = intent?.getStringExtra(EXTRA_PROJECT) ?: return START_NOT_STICKY
        val reanalyze = intent.getBooleanExtra(EXTRA_ANALYZE, true)
        startAsForeground()
        if (job?.isActive == true) return START_NOT_STICKY
        val app = application as KineTraceApp
        val project = app.projects.get(id) ?: run { stopSelf(); return START_NOT_STICKY }
        wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "KineTrace:processing").apply { acquire(6 * 60 * 60 * 1000L) }
        job = lifecycleScope.launch(Dispatchers.Default) {
            try {
                MocapPipeline(this@ProcessingService, app.projects).run(project, reanalyze)
            } catch (e: CancellationException) {
                app.projects.get(id)?.let { app.projects.save(it.copy(status = ProjectStatus.FAILED, error = "Cancelado pelo usuário")) }
                ProcessingState.status.value = ProcessingState.status.value.copy(stage = Stage.CANCELLED, error = "Cancelado")
            } catch (e: NoBodyDetectedException) {
                fail(app, id, e.message ?: "Nenhum corpo detectado")
            } catch (e: OutOfMemoryError) {
                fail(app, id, "Memória insuficiente: reduza o trecho ou a taxa de quadros.")
            } catch (e: Exception) {
                fail(app, id, e.message ?: e.javaClass.simpleName)
            } finally {
                wakeLock?.let { if (it.isHeld) it.release() }
                ServiceCompat.stopForeground(this@ProcessingService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        lifecycleScope.launch {
            ProcessingState.flow.collectLatest { s -> if (s.running) updateNotification(s) }
        }
        return START_NOT_STICKY
    }

    private fun fail(app: KineTraceApp, id: String, msg: String) {
        app.projects.get(id)?.let { app.projects.save(it.copy(status = ProjectStatus.FAILED, error = msg)) }
        ProcessingState.status.value = ProcessingState.status.value.copy(stage = Stage.FAILED, error = msg)
    }

    private fun channel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.notif_channel_processing), NotificationManager.IMPORTANCE_LOW))
        }
    }

    private fun notification(s: ProcessingStatus?): Notification {
        channel()
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val cancel = PendingIntent.getService(this, 1, Intent(this, ProcessingService::class.java).setAction(ACTION_CANCEL), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(getString(R.string.notif_processing_title))
            .setContentText(s?.let { "${it.stage.label} — ${(it.progress * 100).toInt()}%" } ?: "Preparando…")
            .setProgress(100, ((s?.progress ?: 0f) * 100).toInt(), s == null)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, "Cancelar", cancel)
            .build()
    }

    private fun startAsForeground() {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        ServiceCompat.startForeground(this, NOTIF_ID, notification(null), type)
    }

    private fun updateNotification(s: ProcessingStatus) {
        runCatching { getSystemService(NotificationManager::class.java).notify(NOTIF_ID, notification(s)) }
    }

    companion object {
        private const val CHANNEL = "processing"
        private const val NOTIF_ID = 42
        const val EXTRA_PROJECT = "project"
        const val EXTRA_ANALYZE = "analyze"
        const val ACTION_CANCEL = "cancel"

        fun start(context: Context, projectId: String, analyzeVideo: Boolean = true) {
            ProcessingState.status.value = ProcessingStatus(projectId = projectId, stage = Stage.LOADING_MODELS)
            val i = Intent(context, ProcessingService::class.java).putExtra(EXTRA_PROJECT, projectId).putExtra(EXTRA_ANALYZE, analyzeVideo)
            context.startForegroundService(i)
        }

        fun cancel(context: Context) {
            context.startService(Intent(context, ProcessingService::class.java).setAction(ACTION_CANCEL))
        }
    }
}
