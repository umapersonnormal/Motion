package com.kinetrace.mocap.ui

import android.net.Uri
import com.kinetrace.core.analysis.HandAnalysis
import com.kinetrace.core.capture.CaptureFrame
import com.kinetrace.core.editor.Effector
import com.kinetrace.core.editor.MotionEditor
import com.kinetrace.core.export.ExportEngine
import com.kinetrace.core.export.ExportFormat
import com.kinetrace.core.math.Quat
import com.kinetrace.core.math.Vec3
import com.kinetrace.core.motion.MotionClip
import com.kinetrace.core.skeleton.HumanSkeleton
import com.kinetrace.core.timeline.AnimationTimeline
import com.kinetrace.core.timeline.KeyPoseExtractor
import com.kinetrace.mocap.KineTraceApp
import com.kinetrace.mocap.render.OrbitCamera
import com.kinetrace.mocap.render.RenderFrame
import com.kinetrace.mocap.render.RenderScene
import com.kinetrace.mocap.render.SkeletonRenderer
import com.kinetrace.mocap.render.ViewOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class ExportResult(val file: File, val format: ExportFormat, val bytes: Long)

/**
 * State of the animation workspace for one project. Owned by [AppViewModel] (survives rotation) and
 * recreated when the project is re-processed.
 */
class AnimationViewModel(private val kt: KineTraceApp, val projectId: String, val stamp: Long) {
    private val viewModelScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val project = kt.projects.get(projectId)

    val camera = OrbitCamera()
    val renderer = SkeletonRenderer(camera)
    var requestRender: (() -> Unit)? = null

    private val _loaded = MutableStateFlow(false); val loaded: StateFlow<Boolean> = _loaded
    private val _error = MutableStateFlow<String?>(null); val error: StateFlow<String?> = _error
    var clip: MotionClip? = null; private set
    var editor: MotionEditor? = null; private set
    var timeline: AnimationTimeline? = null; private set
    /** 2D landmarks of the source video for each clip frame (for the comparison overlay). */
    var overlay: Array<CaptureFrame?> = emptyArray(); private set
    var keyPoses: List<Int> = emptyList(); private set

    private val _frame = MutableStateFlow(0); val frame: StateFlow<Int> = _frame
    private val _playing = MutableStateFlow(false); val playing: StateFlow<Boolean> = _playing
    private val _speed = MutableStateFlow(1.0); val speed: StateFlow<Double> = _speed
    private val _loop = MutableStateFlow(true); val loop: StateFlow<Boolean> = _loop
    private val _selected = MutableStateFlow(-1); val selected: StateFlow<Int> = _selected
    private val _view = MutableStateFlow(ViewOptions()); val view: StateFlow<ViewOptions> = _view
    private val _range = MutableStateFlow(0 to 0); val range: StateFlow<Pair<Int, Int>> = _range
    /** Incremented after each edit so the UI redraws derived data. */
    private val _version = MutableStateFlow(0); val version: StateFlow<Int> = _version
    private val _saving = MutableStateFlow(false); val saving: StateFlow<Boolean> = _saving
    private val _exporting = MutableStateFlow(false); val exporting: StateFlow<Boolean> = _exporting
    private val _lastExport = MutableStateFlow<ExportResult?>(null); val lastExport: StateFlow<ExportResult?> = _lastExport
    private val _toast = MutableStateFlow<String?>(null); val toast: StateFlow<String?> = _toast
    private val _compare = MutableStateFlow(false); val compare: StateFlow<Boolean> = _compare

    private val rotBuf = Array(HumanSkeleton.count) { Quat.IDENTITY }

    init {
        viewModelScope.launch {
            try {
                val c = withContext(Dispatchers.IO) { kt.projects.loadClip(projectId) } ?: throw IllegalStateException("Animação não encontrada. Processe o vídeo novamente.")
                val cap = withContext(Dispatchers.IO) { runCatching { kt.projects.loadCapture(projectId) }.getOrNull() }
                withContext(Dispatchers.Default) {
                    if (cap != null) {
                        val byTs = HashMap<Long, CaptureFrame>(cap.size * 2)
                        cap.frames.forEach { byTs[it.timestampUs] = it }
                        overlay = Array(c.frameCount) { byTs[c.sourceTimesUs[it]] }
                    }
                    keyPoses = KeyPoseExtractor.extract(c)
                    renderer.scene = RenderScene.from(c)
                }
                clip = c
                editor = MotionEditor(c)
                timeline = AnimationTimeline(c.frameCount, c.fps)
                _range.value = 0 to c.frameCount - 1
                val hip = c.root(0)
                camera.targetX = hip.x.toFloat(); camera.targetZ = hip.z.toFloat(); camera.targetY = (hip.y * 0.95).toFloat().coerceIn(0.4f, 1.4f)
                _loaded.value = true
                refresh()
            } catch (e: Exception) {
                _error.value = e.message ?: e.toString()
            }
        }
    }

    fun clearToast() { _toast.value = null }

    // ---------------------------------------------------------------- playback
    fun refresh() {
        val c = clip ?: return
        val t = timeline ?: return
        val pos = t.framePosition
        val root = AnimationTimeline.sample(c, pos, rotBuf)
        renderer.frame = RenderFrame.from(c, root, rotBuf, t.frame, _selected.value)
        renderer.options = _view.value
        _frame.value = t.frame
        requestRender?.invoke()
    }

    fun tick(dtSeconds: Double) {
        val t = timeline ?: return
        t.advance(dtSeconds)
        _playing.value = t.playing
        refresh()
    }

    fun togglePlay() { timeline?.let { it.togglePlay(); _playing.value = it.playing }; refresh() }
    fun pause() { timeline?.let { it.playing = false }; _playing.value = false }
    fun step(d: Int) { timeline?.step(d); _playing.value = false; refresh() }
    fun seek(f: Int) { timeline?.seek(f); refresh() }
    fun seekStart() = seek(0)
    fun seekEnd() = seek((clip?.frameCount ?: 1) - 1)
    fun setSpeed(s: Double) { timeline?.speed = s; _speed.value = s }
    fun toggleLoop() { timeline?.let { it.looping = !it.looping; _loop.value = it.looping } }
    fun setCompare(on: Boolean) { _compare.value = on }

    /** Frame whose source time is closest to [timeMs] of the original video. */
    fun frameForSourceTime(timeMs: Long): Int {
        val c = clip ?: return 0
        val us = timeMs * 1000
        var lo = 0; var hi = c.frameCount - 1
        while (lo < hi) { val mid = (lo + hi) / 2; if (c.sourceTimesUs[mid] < us) lo = mid + 1 else hi = mid }
        if (lo > 0 && kotlin.math.abs(c.sourceTimesUs[lo - 1] - us) < kotlin.math.abs(c.sourceTimesUs[lo] - us)) lo--
        return lo
    }

    fun sourceTimeMs(frame: Int): Long = (clip?.sourceTimesUs?.getOrNull(frame) ?: 0L) / 1000

    // ---------------------------------------------------------------- view
    fun updateView(t: (ViewOptions) -> ViewOptions) { _view.value = t(_view.value); refresh() }
    fun select(j: Int) { _selected.value = j; refresh() }
    fun preset(yaw: Float, pitch: Float) { camera.preset(yaw, pitch); requestRender?.invoke() }
    fun originalCameraView() {
        val c = clip ?: return
        val m = c.meta
        val dir = m.cameraRotation.rotate(Vec3(0.0, 0.0, -1.0))
        val hip = c.root(_frame.value)
        val dist = (hip - m.cameraPosition).length().coerceIn(1.0, 30.0)
        val back = -dir
        camera.distance = dist.toFloat()
        camera.pitchDeg = Math.toDegrees(kotlin.math.asin(back.y.coerceIn(-1.0, 1.0))).toFloat()
        camera.yawDeg = Math.toDegrees(kotlin.math.atan2(back.x, back.z)).toFloat()
        camera.targetX = (m.cameraPosition.x + dir.x * dist).toFloat(); camera.targetY = (m.cameraPosition.y + dir.y * dist).toFloat()
        camera.targetZ = (m.cameraPosition.z + dir.z * dist).toFloat()
        camera.follow = false
        requestRender?.invoke()
    }

    // ---------------------------------------------------------------- editing
    fun setRangeStart() { val f = _frame.value; _range.value = f to maxOf(f, _range.value.second) }
    fun setRangeEnd() { val f = _frame.value; _range.value = minOf(f, _range.value.first) to f }
    fun resetRange() { _range.value = 0 to (clip?.frameCount ?: 1) - 1 }

    private var saveJob: Job? = null
    private fun edited(msg: String? = null) {
        _version.value++
        msg?.let { _toast.value = it }
        refresh()
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(800)
            save()
        }
    }

    suspend fun save() {
        val c = clip ?: return
        _saving.value = true
        withContext(Dispatchers.IO) { synchronized(c) { kt.projects.saveClip(projectId, c) } }
        _saving.value = false
    }

    fun rotateSelected(xDeg: Float, yDeg: Float, zDeg: Float, radius: Int) {
        val ed = editor ?: return
        val j = _selected.value.takeIf { it >= 0 } ?: return
        ed.rotateJoint(_frame.value, j, Quat.fromEulerZXY(zDeg.toDouble(), xDeg.toDouble(), yDeg.toDouble()), radius)
        edited()
    }

    fun effectorFor(j: Int): Effector? {
        val H = HumanSkeleton
        return when (j) {
            H.L_ARM, H.L_FOREARM, H.L_HAND -> Effector.LEFT_HAND
            H.R_ARM, H.R_FOREARM, H.R_HAND -> Effector.RIGHT_HAND
            H.L_UPLEG, H.L_LEG, H.L_FOOT, H.L_TOE -> Effector.LEFT_FOOT
            H.R_UPLEG, H.R_LEG, H.R_FOOT, H.R_TOE -> Effector.RIGHT_FOOT
            else -> null
        }
    }

    /** Moves the selected limb end (IK) or the hips by [delta] metres in world space. */
    fun nudge(delta: Vec3, radius: Int) {
        val ed = editor ?: return
        val j = _selected.value
        if (j == HumanSkeleton.HIPS) { ed.moveRoot(_frame.value, delta, radius); edited(); return }
        val eff = effectorFor(j) ?: run { _toast.value = "Selecione mão, pé ou quadril para mover por IK"; return }
        val ok = ed.moveEffector(_frame.value, eff, delta, radius)
        edited(if (ok) null else "Alvo fora do alcance: membro esticado ao máximo")
    }

    fun smooth(strength: Double) { val (s, e) = _range.value; editor?.smooth(s, e, strength, selectionJoints()); edited("Suavização aplicada") }
    fun dejitter(strength: Double) { val (s, e) = _range.value; editor?.removeJitter(s, e, strength, selectionJoints()); edited("Tremores removidos") }
    fun fixAnomalies() { val (s, e) = _range.value; val n = editor?.fixAnomalies(s, e) ?: 0; edited("$n amostra(s) inconsistente(s) corrigida(s)") }
    fun interpolate() { val (s, e) = _range.value; if (e - s < 2) { _toast.value = "Defina um trecho (início/fim) com pelo menos 3 quadros"; return }; editor?.interpolateRange(s, e, selectionJoints()); edited("Trecho interpolado") }
    fun revert() { val (s, e) = _range.value; editor?.revertRange(s, e); edited("Trecho revertido para a captura da IA") }
    fun relock() { viewModelScope.launch(Dispatchers.Default) { editor?.relockFeet(); withContext(Dispatchers.Main) { edited("Contatos recalculados e pés travados") } } }
    fun setContact(left: Boolean, on: Boolean) { val (s, e) = _range.value; editor?.setContact(s, e, left, on); edited() }
    fun undo() { if (editor?.undo() == true) edited("Desfeito") }
    fun redo() { if (editor?.redo() == true) edited("Refeito") }

    /** null = all joints; with a selected joint, edits of range tools apply to it only when [jointOnly]. */
    var jointOnly = false
    private fun selectionJoints(): Collection<Int>? = if (jointOnly && _selected.value >= 0) listOf(_selected.value) else null

    fun fingerCurls(left: Boolean): DoubleArray? {
        val c = clip ?: return null
        val (p, r) = c.pose(_frame.value)
        return HandAnalysis.fingerCurls(p, left, c.skeleton.endSites, r)
    }

    // ---------------------------------------------------------------- export
    fun export(format: ExportFormat, rangeOnly: Boolean, onDone: (ExportResult) -> Unit = {}) {
        val c = clip ?: return
        val s = kt.settings.state.value
        viewModelScope.launch {
            _exporting.value = true
            try {
                val res = withContext(Dispatchers.IO) {
                    val src = if (rangeOnly) c.subClip(_range.value.first, _range.value.second) else c
                    val dir = File(kt.cacheDir, "exports").apply { mkdirs() }
                    dir.listFiles()?.forEach { if (System.currentTimeMillis() - it.lastModified() > 86_400_000) it.delete() }
                    val base = (project?.name ?: "captura").replace(Regex("[^A-Za-z0-9_-]"), "_").take(40)
                    // Unique, timestamped name: if a file with the same name already exists in the destination
                    // folder, Android appends " (1)" AFTER the extension ("x.fbx (1)"), which other apps
                    // (e.g. Prisma 3D) then reject as an unknown file type.
                    val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())
                    val f = File(dir, "${base.trimEnd('_')}_$stamp.${format.extension}")
                    f.outputStream().buffered().use { ExportEngine.export(src, format, it, s.glbIncludeMesh, if (s.bvhCentimeters) 100.0 else 1.0) }
                    ExportResult(f, format, f.length())
                }
                _lastExport.value = res
                onDone(res)
            } catch (e: Exception) {
                _toast.value = "Falha ao exportar: ${e.message}"
            } finally {
                _exporting.value = false
            }
        }
    }

    fun copyTo(result: ExportResult, target: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                kt.contentResolver.openOutputStream(target)?.use { out -> result.file.inputStream().use { it.copyTo(out) } }
                _toast.value = "Arquivo salvo"
            } catch (e: Exception) { _toast.value = "Falha ao salvar: ${e.message}" }
        }
    }

    /** Persists pending edits and stops background work. */
    fun dispose() {
        saveJob?.cancel()
        if ((_version.value) > 0) clip?.let { c -> runCatching { synchronized(c) { kt.projects.saveClip(projectId, c) } } }
        viewModelScope.cancel()
    }
}
