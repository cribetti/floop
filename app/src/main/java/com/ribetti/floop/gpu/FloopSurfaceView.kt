package com.ribetti.floop.gpu

import android.annotation.SuppressLint
import android.content.Context
import android.opengl.GLSurfaceView
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import com.ribetti.floop.lang.CompiledProgram

/**
 * Interactive OpenGL ES 3.0 viewport for Floop GPU fractals.
 * Supports smooth single-finger pan, two-finger pinch-to-zoom around the gesture focus,
 * and double-tap to reset the camera to the program's `view` coordinates.
 */
class FloopSurfaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : GLSurfaceView(context, attrs) {

    private lateinit var gpuRenderer: FloopGpuRenderer
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var isDragging = false

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (::gpuRenderer.isInitialized) {
                    gpuRenderer.zoomAtPixel(detector.focusX, detector.focusY, detector.scaleFactor)
                    requestRender()
                }
                return true
            }
        }
    )

    private var onSingleTap: (() -> Unit)? = null

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                onSingleTap?.invoke()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                resetCamera()
                return true
            }
        }
    )

    fun initialize(
        onStatsUpdated: (GpuStats) -> Unit,
        onGpuError: (String) -> Unit,
        onSingleTapCanvas: () -> Unit = {},
    ) {
        onSingleTap = onSingleTapCanvas
        setEGLContextClientVersion(3)
        preserveEGLContextOnPause = true
        gpuRenderer = FloopGpuRenderer(
            onStatsUpdated = { stats -> post { onStatsUpdated(stats) } },
            onGpuError = { err -> post { onGpuError(err) } },
        )
        setRenderer(gpuRenderer)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun executeProgram(compiled: CompiledProgram, resetCamera: Boolean = true) {
        if (!::gpuRenderer.isInitialized) return
        gpuRenderer.loadProgram(compiled, resetCamera = resetCamera)
        renderMode = if (compiled.usesTime) RENDERMODE_CONTINUOUSLY else RENDERMODE_WHEN_DIRTY
        requestRender()
    }

    fun resetCamera() {
        if (!::gpuRenderer.isInitialized) return
        gpuRenderer.resetView()
        requestRender()
    }

    fun releaseGpuResources() {
        if (::gpuRenderer.isInitialized) {
            queueEvent { gpuRenderer.release() }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastTouchX = event.x
                lastTouchY = event.y
                isDragging = true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!scaleDetector.isInProgress && isDragging && event.pointerCount == 1) {
                    val dx = event.x - lastTouchX
                    val dy = event.y - lastTouchY
                    lastTouchX = event.x
                    lastTouchY = event.y
                    if (::gpuRenderer.isInitialized) {
                        gpuRenderer.panPixels(dx, dy)
                        requestRender()
                    }
                } else {
                    lastTouchX = event.x
                    lastTouchY = event.y
                }
            }
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                isDragging = false
            }
        }
        return true
    }
}
