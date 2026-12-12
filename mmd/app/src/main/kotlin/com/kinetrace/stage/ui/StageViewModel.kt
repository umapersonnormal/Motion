package com.kinetrace.stage.ui

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kinetrace.mmd.anim.MotionBinding
import com.kinetrace.mmd.assets.PathResolver
import com.kinetrace.mmd.format.MmdLoader
import com.kinetrace.mmd.format.MmdMotion
import com.kinetrace.stage.data.ItemKind
import com.kinetrace.stage.data.Library
import com.kinetrace.stage.data.LibraryItem
import com.kinetrace.stage.engine.Stage
import com.kinetrace.stage.engine.StageAudio
import com.kinetrace.stage.engine.StageModel
import com.kinetrace.stage.render.FrameInfo
import com.kinetrace.stage.render.GlView
import com.kinetrace.stage.render.StageRenderer
import com.kinetrace.stage.render.Textures
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** What the UI shows about a model on stage. */
data class ModelUi(
    val id: Long, val name: String, val comment: String, val format: String, val motion: String?,
    val vertices: Int, val faces: Int, val materials: Int, val bones: Int, val morphs: Int, val rigidBodies: Int, val joints: Int,
    val missingTextures: List<String>, val unboundBones: List<String>, val visible: Boolean
)

data class MorphUi(val index: Int, val name: String, val panel: Int, val animated: Boolean, val value: Float)

class StageViewModel(app: Application) : AndroidViewModel(app) {
    val library = Library(app)
    val stage = Stage()
    val audio = StageAudio()

    private val _items = MutableStateFlow<List<LibraryItem>>(emptyList()); val items: StateFlow<List<LibraryItem>> = _items
    private val _busy = MutableStateFlow<String?>(null); val busy: StateFlow<String?> = _busy
    private val _message = MutableStateFlow<String?>(null); val message: StateFlow<String?> = _message
    private val _frame = MutableStateFlow(FrameInfo(0f, 0, false, 0)); val frame: StateFlow<FrameInfo> = _frame
    private val _models = MutableStateFlow<List<ModelUi>>(emptyList()); val models: StateFlow<List<ModelUi>> = _models
    private val _active = MutableStateFlow(-1L); val active: StateFlow<Long> = _active
    private val _camera = MutableStateFlow<String?>(null); val cameraName: StateFlow<String?> = _camera
    private val _audioName = MutableStateFlow<String?>(null); val audioName: StateFlow<String?> = _audioName
    private val _morphs = MutableStateFlow<List<MorphUi>>(emptyList()); val morphs: StateFlow<List<MorphUi>> = _morphs

    @Volatile private var glView: GlView? = null
    private val textureJobs = HashMap<Long, Job>()

    val renderer = StageRenderer(stage, onFrame = { _frame.value = it }, onGpuReset = { m -> startTextureUpload(m) })

    init {
        refreshLibrary()
        stage.audioClock = { audio.clockFrame() }
        audio.onComplete = {
            synchronized(stage) {
                if (stage.settings.loop) { stage.seek(0f); audio.play(0f, stage.settings.speed) } else stage.playing = false
            }
        }
    }

    fun attachView(v: GlView?) { glView = v }
    fun showMessage(m: String?) { _message.value = m }

    fun refreshLibrary() { viewModelScope.launch(Dispatchers.IO) { _items.value = runCatching { library.list() }.getOrDefault(emptyList()) } }

    // ---------------------------------------------------------------- import

    fun importUris(uris: List<Uri>) = runBusy("Importando…") {
        val results = uris.map { u -> runCatching { library.importFile(u) { _busy.value = it } }.fold({ it }, { "Erro: ${it.message}" }) }
        _items.value = library.list()
        results.joinToString("\n")
    }

    fun importTree(uri: Uri) = runBusy("Copiando pasta…") {
        val r = library.importTree(uri) { _busy.value = it }
        _items.value = library.list(); r
    }

    fun delete(item: LibraryItem) = runBusy("Removendo…") { library.delete(item); _items.value = library.list(); "Removido: ${item.title}" }

    private fun runBusy(label: String, block: suspend () -> String) {
        viewModelScope.launch(Dispatchers.IO) {
            _busy.value = label
            val msg = try { block() } catch (e: Throwable) { Log.e("KineStage", "operation failed", e); "Erro: ${e.message ?: e.javaClass.simpleName}" }
            _busy.value = null
            _message.value = msg
        }
    }

    // ---------------------------------------------------------------- stage contents

    /** Loads a model on the stage (parsing and physics setup off the UI thread). */
    fun addModel(item: LibraryItem, onDone: () -> Unit = {}) = runBusy("Carregando ${item.title}…") {
        val bytes = item.file.readBytes()
        val model = MmdLoader.loadModel(bytes)
        val resolver = PathResolver(item.packageDir)
        val base = item.file.parentFile ?: item.packageDir
        val texFiles = model.textures.map { resolver.resolve(it, base) }
        val sm = StageModel(Stage.nextId(), item.file, model, texFiles)
        synchronized(stage) {
            stage.models.add(sm)
            stage.physicsDirty = true
        }
        renderer.invalidateOverlay()
        _active.value = sm.id
        publishModels(); publishMorphs()
        glView?.requestRender()
        withContext(Dispatchers.Main) { onDone() }
        val missing = sm.missingTextures.size
        "${model.name} carregado: ${model.vertexCount} vértices, ${model.bones.size} ossos, ${model.rigidBodies.size} corpos rígidos" +
            (if (missing > 0) " · $missing textura(s) não encontrada(s)" else "")
    }

    fun removeModel(id: Long) {
        synchronized(stage) {
            val m = stage.models.firstOrNull { it.id == id } ?: return
            stage.models.remove(m)
            val gpu = m.gpu; m.gpu = null
            glView?.queueEvent { gpu?.release(); synchronized(stage) { m.release() } } ?: m.release()
        }
        textureJobs.remove(id)?.cancel()
        renderer.invalidateOverlay()
        if (_active.value == id) _active.value = stage.models.firstOrNull()?.id ?: -1
        publishModels(); publishMorphs()
    }

    fun setActive(id: Long) { _active.value = id; publishMorphs() }

    fun toggleVisible(id: Long) { synchronized(stage) { stage.models.firstOrNull { it.id == id }?.let { it.visible = !it.visible } }; publishModels() }

    /** Applies a VMD/VPD: camera motions go to the camera, the rest to the selected model. */
    fun applyMotion(item: LibraryItem) = runBusy("Carregando ${item.title}…") {
        val motion: MmdMotion = MmdLoader.loadMotion(item.file.readBytes())
        val isCamera = !motion.hasModelMotion && (motion.camera.isNotEmpty() || motion.light.isNotEmpty())
        if (isCamera) {
            synchronized(stage) { stage.cameraMotion = motion; stage.cameraMotionName = item.title; stage.settings.useMotionCamera = true }
            _camera.value = item.title
            "Câmera/luz: ${item.title} (${motion.camera.size} chaves de câmera, ${motion.light.size} de luz)"
        } else {
            val target = synchronized(stage) { stage.models.firstOrNull { it.id == _active.value } ?: stage.models.firstOrNull() }
                ?: return@runBusy "Coloque um modelo no palco antes de aplicar um movimento"
            val bind = MotionBinding(target.model, motion)
            synchronized(stage) {
                target.motion = bind; target.motionName = item.title
                if (motion.camera.isNotEmpty() && stage.cameraMotion == null) { stage.cameraMotion = motion; stage.cameraMotionName = item.title; _camera.value = item.title }
                stage.seek(0f)
            }
            publishModels(); publishMorphs()
            val miss = bind.unboundBoneNames
            "${item.title} → ${target.model.name}: ${bind.boundBones} ossos e ${bind.boundMorphs} expressões ligados" +
                (if (miss.isNotEmpty()) " · ${miss.size} osso(s) do movimento não existem no modelo" else "")
        }
    }

    fun clearMotion(id: Long) { synchronized(stage) { stage.models.firstOrNull { it.id == id }?.let { it.motion = null; it.motionName = null }; stage.physicsDirty = true }; publishModels(); publishMorphs() }
    fun clearCamera() { synchronized(stage) { stage.cameraMotion = null; stage.cameraMotionName = null }; _camera.value = null }

    fun setAudio(item: LibraryItem) = runBusy("Carregando áudio…") {
        withContext(Dispatchers.Main) { pause(); audio.load(item.file) }
        _audioName.value = audio.name
        "Áudio: ${item.title}"
    }
    fun clearAudio() { pause(); audio.release(); _audioName.value = null }

    // ---------------------------------------------------------------- transport

    fun play() {
        synchronized(stage) {
            if (stage.frame >= stage.maxFrame && stage.maxFrame > 0) stage.seek(0f)
            stage.playing = true
            audio.play(stage.frame, stage.settings.speed)
        }
        glView?.requestRender()
    }
    fun pause() { synchronized(stage) { stage.playing = false }; audio.pause(); glView?.requestRender() }
    fun togglePlay() = if (stage.playing) pause() else play()
    fun seek(frame: Float) {
        synchronized(stage) { stage.seek(frame); if (stage.playing) audio.play(stage.frame, stage.settings.speed) else audio.seek(stage.frame) }
        glView?.requestRender()
    }
    fun step(frames: Int) { pause(); seek((stage.frame.toInt() + frames).toFloat()) }
    fun setSpeed(s: Float) { stage.settings.speed = s; if (stage.playing) audio.play(stage.frame, s) }
    fun resetPhysics() { synchronized(stage) { stage.physicsDirty = true }; glView?.requestRender() }
    fun requestRender() { glView?.requestRender() }

    // ---------------------------------------------------------------- morphs

    fun publishMorphs() {
        val m = synchronized(stage) { stage.models.firstOrNull { it.id == _active.value } }
        _morphs.value = m?.model?.morphs?.mapIndexed { i, mo -> MorphUi(i, mo.name, mo.panel.ordinal, m.motion?.hasMorphTrack(i) == true, m.manualMorphs[i]) } ?: emptyList()
    }

    fun setMorph(index: Int, value: Float) {
        synchronized(stage) { stage.models.firstOrNull { it.id == _active.value }?.manualMorphs?.set(index, value) }
        _morphs.value = _morphs.value.map { if (it.index == index) it.copy(value = value) else it }
        glView?.requestRender()
    }

    fun resetMorphs() { synchronized(stage) { stage.models.firstOrNull { it.id == _active.value }?.manualMorphs?.fill(0f) }; publishMorphs() }

    private fun publishModels() {
        _models.value = synchronized(stage) {
            stage.models.map { m ->
                val md = m.model
                ModelUi(m.id, md.name, md.comment, md.format, m.motionName, md.vertexCount, md.indices.size / 3, md.materials.size, md.bones.size, md.morphs.size,
                    md.rigidBodies.size, md.joints.size, m.missingTextures, m.motion?.unboundBoneNames ?: emptyList(), m.visible)
            }
        }
    }

    // ---------------------------------------------------------------- textures (decoded one at a time, uploaded on the GL thread)

    private fun startTextureUpload(m: StageModel) {
        textureJobs.remove(m.id)?.cancel()
        val gpu = m.gpu ?: return
        textureJobs[m.id] = viewModelScope.launch(Dispatchers.IO) {
            for ((i, f) in m.textureFiles.withIndex()) {
                if (f == null) continue
                val t = Textures.decode(f) ?: continue
                val done = CompletableDeferred<Unit>()
                val view = glView
                if (view == null) { t.bitmap.recycle(); return@launch }
                view.queueEvent {
                    if (m.gpu === gpu) gpu.setTexture(i, t) else t.bitmap.recycle()
                    done.complete(Unit)
                }
                if (withTimeoutOrNull(15_000) { done.await() } == null) return@launch
            }
        }
    }

    override fun onCleared() {
        audio.release()
        synchronized(stage) { stage.models.forEach { it.release() }; stage.models.clear() }
    }

    fun itemsOf(kind: ItemKind) = _items.value.filter { it.kind == kind }
    fun libraryFile(): File = library.root
}
