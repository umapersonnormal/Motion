package com.kinetrace.stage.render

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.os.SystemClock
import android.util.Log
import android.view.TextureView

/** Renderer driven by [GlView] on its own GL thread. */
interface GlRenderer {
    fun onCreated()
    fun onSize(width: Int, height: Int)
    /** Draws a frame; returns true to be called again for the next frame (animation running). */
    fun onDraw(): Boolean
    fun onRelease() {}
}

/**
 * TextureView with its own EGL (OpenGL ES 3.0) thread. It is composited like a normal view (correct inside
 * Compose), renders on demand and keeps rendering at up to 60 fps while the renderer asks for it.
 */
class GlView(context: Context, private val renderer: GlRenderer) : TextureView(context), TextureView.SurfaceTextureListener {
    private val lock = Object()
    private var thread: RenderThread? = null
    private val queue = ArrayList<Runnable>()

    init { surfaceTextureListener = this; isOpaque = true }

    fun requestRender() = synchronized(lock) { thread?.dirty = true; lock.notifyAll() }

    /** Runs [r] on the GL thread before the next frame. */
    fun queueEvent(r: Runnable) = synchronized(lock) { queue.add(r); thread?.dirty = true; lock.notifyAll() }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) { thread = RenderThread(st, w, h).also { it.start() } }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = synchronized(lock) {
        thread?.let { it.width = w; it.height = h; it.sizeChanged = true; it.dirty = true }
        lock.notifyAll()
    }

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        val t = thread
        synchronized(lock) { t?.running = false; lock.notifyAll() }
        t?.join(3000)
        thread = null
        return true
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}

    private inner class RenderThread(val st: SurfaceTexture, @Volatile var width: Int, @Volatile var height: Int) : Thread("KineStageGL") {
        @Volatile var running = true
        @Volatile var dirty = true
        @Volatile var sizeChanged = true
        private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private var ctx: EGLContext = EGL14.EGL_NO_CONTEXT
        private var surface: EGLSurface = EGL14.EGL_NO_SURFACE
        private var config: EGLConfig? = null

        override fun run() {
            try {
                initEgl()
                renderer.onCreated()
                var last = 0L
                while (true) {
                    val jobs: List<Runnable>
                    synchronized(lock) {
                        while (running && !dirty && queue.isEmpty()) lock.wait()
                        dirty = false
                        jobs = ArrayList(queue); queue.clear()
                    }
                    if (!running) break
                    jobs.forEach { runCatching { it.run() }.onFailure { e -> Log.e("GlView", "GL job failed", e) } }
                    if (sizeChanged) { sizeChanged = false; recreateSurface(); renderer.onSize(width, height) }
                    val more = renderer.onDraw()
                    if (!EGL14.eglSwapBuffers(display, surface)) Log.w("GlView", "swap failed 0x" + Integer.toHexString(EGL14.eglGetError()))
                    if (more) {
                        // pace to ~60 fps (TextureView swaps are not always throttled by vsync)
                        val now = SystemClock.elapsedRealtime()
                        val wait = 16 - (now - last)
                        if (wait > 0) sleep(wait)
                        last = SystemClock.elapsedRealtime()
                        synchronized(lock) { dirty = true }
                    }
                }
            } catch (e: Throwable) {
                Log.e("GlView", "render thread error", e)
            } finally {
                runCatching { renderer.onRelease() }
                releaseEgl()
            }
        }

        private fun initEgl() {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val v = IntArray(2)
            check(EGL14.eglInitialize(display, v, 0, v, 1)) { "eglInitialize failed" }
            fun choose(samples: Int): EGLConfig? {
                val attribs = intArrayOf(
                    EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                    EGL14.EGL_DEPTH_SIZE, 24, EGL14.EGL_STENCIL_SIZE, 8,
                    EGL14.EGL_SAMPLE_BUFFERS, if (samples > 0) 1 else 0, EGL14.EGL_SAMPLES, samples,
                    EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGL14.EGL_NONE)
                val configs = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
                return if (EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, n, 0) && n[0] > 0) configs[0] else null
            }
            config = choose(4) ?: choose(0) ?: error("no EGL config")
            ctx = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
            surface = EGL14.eglCreateWindowSurface(display, config, st, intArrayOf(EGL14.EGL_NONE), 0)
            check(EGL14.eglMakeCurrent(display, surface, surface, ctx)) { "eglMakeCurrent failed" }
        }

        /** The window surface must follow the TextureView's buffer size, otherwise the image is stretched. */
        private fun recreateSurface() {
            st.setDefaultBufferSize(width, height)
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
            surface = EGL14.eglCreateWindowSurface(display, config, st, intArrayOf(EGL14.EGL_NONE), 0)
            check(EGL14.eglMakeCurrent(display, surface, surface, ctx)) { "eglMakeCurrent failed" }
        }

        private fun releaseEgl() {
            if (display == EGL14.EGL_NO_DISPLAY) return
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
            if (ctx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, ctx)
            EGL14.eglTerminate(display)
            display = EGL14.EGL_NO_DISPLAY
        }
    }
}
