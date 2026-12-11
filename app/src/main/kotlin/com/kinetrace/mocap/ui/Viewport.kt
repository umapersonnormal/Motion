package com.kinetrace.mocap.ui

import android.opengl.GLSurfaceView
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.viewinterop.AndroidView
import com.kinetrace.mocap.render.SkeletonRenderer

/**
 * 3D viewport: GLSurfaceView (OpenGL ES 3.0) + touch navigation.
 * One finger orbits, two fingers pinch-zoom and pan, a tap picks the nearest joint.
 */
@Composable
fun Viewport3D(renderer: SkeletonRenderer, onReady: (requestRender: () -> Unit) -> Unit, onTap: (joint: Int) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val view = remember {
        GLSurfaceView(context).apply {
            setEGLContextClientVersion(3)
            setEGLConfigChooser(8, 8, 8, 8, 24, 0)
            preserveEGLContextOnPause = true
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
        }
    }
    DisposableEffect(view) {
        view.onResume()
        onReady { view.requestRender() }
        onDispose { view.onPause() }
    }
    Box(modifier.testTag("viewport")) {
        AndroidView(factory = { view }, modifier = Modifier.matchParentSize())
        Box(Modifier.matchParentSize().pointerInput(renderer) {
            val cam = renderer.camera
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val start = down.position
                var moved = 0f
                var multi = false
                while (true) {
                    val event = awaitPointerEvent()
                    val pressed = event.changes.filter { it.pressed }
                    if (pressed.isEmpty()) break
                    if (pressed.size >= 2) {
                        multi = true
                        val zoom = event.calculateZoom()
                        val pan = event.calculatePan()
                        if (zoom != 1f) cam.zoom(zoom)
                        cam.pan(pan.x, pan.y, size.height.toFloat())
                        moved += pan.getDistance() + kotlin.math.abs(zoom - 1f) * 100
                    } else if (!multi) {
                        val d = pressed[0].positionChange()
                        cam.orbit(d.x, d.y)
                        moved += d.getDistance()
                    }
                    event.changes.forEach { it.consume() }
                    view.requestRender()
                }
                if (!multi && moved < with(density) { 10f * this.density }) {
                    val j = renderer.pick(start.x, start.y, with(density) { 28f * this.density }, size.width, size.height)
                    onTap(j)
                }
            }
        })
    }
}
