package com.kinetrace.mocap.data

import android.content.Context
import com.kinetrace.core.capture.CaptureData
import com.kinetrace.core.capture.CaptureIO
import com.kinetrace.core.motion.ClipIO
import com.kinetrace.core.motion.MotionClip
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Projects live in files/projects/<id>/: project.json (metadata), capture.ktcap (raw AI landmarks),
 * clip.ktclip (reconstructed + edited animation) and thumb.jpg.
 */
class ProjectRepository(context: Context) {
    private val root = File(context.filesDir, "projects").apply { mkdirs() }
    private val _projects = MutableStateFlow<List<Project>>(emptyList())
    val projects: StateFlow<List<Project>> = _projects

    init {
        refresh()
        // A project still "analysing" at process start was interrupted (process killed / crash).
        for (p in _projects.value) if (p.status == ProjectStatus.ANALYZING) save(p.copy(status = ProjectStatus.FAILED, error = "Análise interrompida"))
    }

    fun dir(id: String) = File(root, id)
    fun captureFile(id: String) = File(dir(id), "capture.ktcap")
    fun clipFile(id: String) = File(dir(id), "clip.ktclip")
    fun thumbFile(id: String) = File(dir(id), "thumb.jpg")

    @Synchronized
    fun refresh() {
        val list = root.listFiles()?.mapNotNull { d ->
            val f = File(d, "project.json")
            if (!f.exists()) null else runCatching { Project.fromJson(JSONObject(f.readText())) }.getOrNull()
        }?.sortedByDescending { it.updatedAt } ?: emptyList()
        _projects.value = list
    }

    fun get(id: String): Project? = _projects.value.firstOrNull { it.id == id }
        ?: File(dir(id), "project.json").takeIf { it.exists() }?.let { Project.fromJson(JSONObject(it.readText())) }

    fun create(name: String, video: VideoInfo, config: AnalysisConfig): Project {
        val now = System.currentTimeMillis()
        val p = Project(UUID.randomUUID().toString(), name, now, now, video, config, ProjectStatus.NEW)
        save(p)
        return p
    }

    @Synchronized
    fun save(p: Project) {
        val d = dir(p.id).apply { mkdirs() }
        val tmp = File(d, "project.json.tmp")
        tmp.writeText(p.copy(updatedAt = System.currentTimeMillis()).toJson().toString(2))
        tmp.renameTo(File(d, "project.json"))
        refresh()
    }

    fun delete(id: String) {
        dir(id).deleteRecursively()
        refresh()
    }

    fun loadClip(id: String): MotionClip? = clipFile(id).takeIf { it.exists() }?.let { ClipIO.read(it) }
    fun saveClip(id: String, clip: MotionClip) = ClipIO.write(clip, clipFile(id))
    fun loadCapture(id: String): CaptureData? = captureFile(id).takeIf { it.exists() }?.let { CaptureIO.read(it) }
}
