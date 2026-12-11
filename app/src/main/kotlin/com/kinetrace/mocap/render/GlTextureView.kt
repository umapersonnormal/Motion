package com.kinetrace.mocap.render

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLSurfaceView
import android.util.Log
import android.view.TextureView

/**
 * TextureView driven by a dedicated EGL (OpenGL ES 3.0) render thread. Unlike GLSurfaceView it is
 * composited like a normal view, so it behaves correctly inside Jetpack Compose layouts, clipping,
 * animations and screenshots. Renders on demand ([requestRender]).
 */
class GlTextureView(context: Context, private val renderer: GLSurfaceView.Renderer) : TextureView(context), TextureView.SurfaceTextureListener {
    private val lock = Object()
    private var thread: RenderThread? = null

    init { surfaceTextureListener = this; isOpaque = true }

    fun requestRender() = synchronized(lock) { thread?.dirty = true; lock.notifyAll() }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
        thread = RenderThread(st, w, h).also { it.start() }
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = synchronized(lock) {
        thread?.let { it.width = w; it.height = h; it.sizeChanged = true; it.dirty = true }
        lock.notifyAll()
    }

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
        val t = thread
        synchronized(lock) { t?.running = false; lock.notifyAll() }
        t?.join(2000)
        thread = null
        return true
    }

    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}

    private inner class RenderThread(val st: SurfaceTexture, @Volatile var width: Int, @Volatile var height: Int) : Thread("GlTextureView") {
        @Volatile var running = true
        @Volatile var dirty = true
        @Volatile var sizeChanged = true
        private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private var ctx: EGLContext = EGL14.EGL_NO_CONTEXT
        private var surface: EGLSurface = EGL14.EGL_NO_SURFACE

        override fun run() {
            try {
                initEgl()
                renderer.onSurfaceCreated(null, null)
                while (true) {
                    synchronized(lock) {
                        while (running && !dirty) lock.wait()
                        dirty = false
                    }
                    if (!running) break
                    if (sizeChanged) {
                        sizeChanged = false
                        recreateSurface()
                        renderer.onSurfaceChanged(null, width, height)
                    }
                    renderer.onDrawFrame(null)
                    if (!EGL14.eglSwapBuffers(display, surface)) Log.w("GlTextureView", "swap failed 0x" + Integer.toHexString(EGL14.eglGetError()))
                }
            } catch (e: Throwable) {
                Log.e("GlTextureView", "render thread error", e)
            } finally {
                releaseEgl()
            }
        }

        private fun initEgl() {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val v = IntArray(2)
            check(EGL14.eglInitialize(display, v, 0, v, 1)) { "eglInitialize failed" }
            val attribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_DEPTH_SIZE, 24, EGL14.EGL_RENDERABLE_TYPE, EGLExt.EGL_OPENGL_ES3_BIT_KHR, EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
            check(EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, n, 0) && n[0] > 0) { "no EGL config" }
            config = configs[0]
            ctx = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
            surface = EGL14.eglCreateWindowSurface(display, configs[0], st, intArrayOf(EGL14.EGL_NONE), 0)
            check(EGL14.eglMakeCurrent(display, surface, surface, ctx)) { "eglMakeCurrent failed" }
        }

        private var config: EGLConfig? = null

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
