package com.ribetti.floop.gpu

import android.annotation.SuppressLint
import android.content.Context
import android.opengl.GLSurfaceView
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import com.ribetti.floop.lang.CompiledProgram
import kotlin.math.hypot

/**
 * Interactive OpenGL ES 3.0 viewport for Floop GPU fractals.
 *
 * Standard mode:
 * - Single-finger drag pans, two-finger pinch zooms, single-tap toggles HUD, double-tap resets.
 *
 * Julia Explorer mode (`juliaExplorerEnabled = true`):
 * - [JuliaExplorerMode.PICK_MANDELBROT]: Single-finger touch/drag samples `c` from the
 *   Mandelbrot silhouette viewport (resetting the Julia viewport when a new `c` is picked),
 *   and two-finger pinch + drag zooms and pans the Mandelbrot silhouette overlay.
 * - [JuliaExplorerMode.ZOOM_JULIA]: Single-finger drag pans and two-finger pinch zooms
 *   directly inside the active Julia set's own viewport (without altering `c` or the
 *   Mandelbrot silhouette viewport).
 */
class FloopSurfaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : GLSurfaceView(context, attrs) {

    private lateinit var gpuRenderer: FloopGpuRenderer
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var isDragging = false

    private var juliaExplorerEnabled = false
    private var juliaExplorerMode = JuliaExplorerMode.PICK_MANDELBROT
    private var downX = 0f
    private var downY = 0f
    private var hadMultiTouch = false
    private var juliaSelectionStarted = false
    private var doubleTapJustHandled = false
    private var tapStartedInPickerMode = false
    private var prevScaleFocusX = 0f
    private var prevScaleFocusY = 0f

    private var onSingleTap: (() -> Unit)? = null
    private var onJuliaCCommitted: ((Double, Double) -> Unit)? = null

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                prevScaleFocusX = detector.focusX
                prevScaleFocusY = detector.focusY
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (!::gpuRenderer.isInitialized) return false
                if (juliaExplorerEnabled) {
                    if (juliaExplorerMode == JuliaExplorerMode.ZOOM_JULIA) {
                        gpuRenderer.zoomJuliaAtPixel(detector.focusX, detector.focusY, detector.scaleFactor)
                    } else {
                        val dx = detector.focusX - prevScaleFocusX
                        val dy = detector.focusY - prevScaleFocusY
                        prevScaleFocusX = detector.focusX
                        prevScaleFocusY = detector.focusY
                        if ((dx != 0f) || (dy != 0f)) {
                            gpuRenderer.panSilhouettePixels(dx, dy)
                        }
                        gpuRenderer.zoomSilhouetteAtPixel(detector.focusX, detector.focusY, detector.scaleFactor)
                    }
                } else {
                    gpuRenderer.zoomAtPixel(detector.focusX, detector.focusY, detector.scaleFactor)
                }
                requestRender()
                return true
            }
        },
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (!tapStartedInPickerMode) {
                    onSingleTap?.invoke()
                }
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                doubleTapJustHandled = true
                resetCamera()
                return true
            }
        },
    )

    fun initialize(
        onStatsUpdated: (GpuStats) -> Unit,
        onGpuError: (String) -> Unit,
        onSingleTapCanvas: () -> Unit = {},
        onJuliaCCommitted: (Double, Double) -> Unit = { _, _ -> },
    ) {
        onSingleTap = onSingleTapCanvas
        this.onJuliaCCommitted = onJuliaCCommitted
        setEGLContextClientVersion(3)
        preserveEGLContextOnPause = true
        gpuRenderer = FloopGpuRenderer(
            onStatsUpdated = { stats -> post { onStatsUpdated(stats) } },
            onGpuError = { err -> post { onGpuError(err) } },
        )
        setRenderer(gpuRenderer)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun setJuliaExplorer(
        enabled: Boolean,
        initialCX: Double = FloopGpuRenderer.DEFAULT_JULIA_CX,
        initialCY: Double = FloopGpuRenderer.DEFAULT_JULIA_CY,
        resetSilhouette: Boolean = true,
        resetJuliaViewport: Boolean = true,
    ) {
        juliaExplorerEnabled = enabled
        if (::gpuRenderer.isInitialized) {
            gpuRenderer.setJuliaExplorer(
                enabled = enabled,
                initialCX = initialCX,
                initialCY = initialCY,
                resetSilhouette = resetSilhouette,
                resetJuliaViewport = resetJuliaViewport,
            )
            requestRender()
        }
    }

    fun setJuliaExplorerMode(mode: JuliaExplorerMode) {
        juliaExplorerMode = mode
        if (::gpuRenderer.isInitialized) {
            gpuRenderer.setJuliaExplorerMode(mode)
            requestRender()
        }
    }

    fun executeProgram(compiled: CompiledProgram, resetCamera: Boolean = true) {
        if (!::gpuRenderer.isInitialized) return
        gpuRenderer.loadProgram(compiled, resetCamera = resetCamera)
        renderMode = if (compiled.usesTime && !juliaExplorerEnabled) {
            RENDERMODE_CONTINUOUSLY
        } else {
            RENDERMODE_WHEN_DIRTY
        }
        requestRender()
    }

    fun resetCamera() {
        if (!::gpuRenderer.isInitialized) return
        gpuRenderer.resetView()
        requestRender()
        if (juliaExplorerEnabled && juliaExplorerMode == JuliaExplorerMode.PICK_MANDELBROT) {
            val (cx, cy) = gpuRenderer.getCurrentJuliaC()
            onJuliaCCommitted?.invoke(cx, cy)
        }
    }

    fun releaseGpuResources() {
        if (::gpuRenderer.isInitialized) {
            queueEvent { gpuRenderer.release() }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            tapStartedInPickerMode =
                juliaExplorerEnabled && (juliaExplorerMode == JuliaExplorerMode.PICK_MANDELBROT)
        }
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)

        if (juliaExplorerEnabled && (juliaExplorerMode == JuliaExplorerMode.PICK_MANDELBROT)) {
            return handleJuliaPickerTouch(event)
        }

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
                        if (juliaExplorerEnabled) {
                            gpuRenderer.panJuliaPixels(dx, dy)
                        } else {
                            gpuRenderer.panPixels(dx, dy)
                        }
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

    private fun handleJuliaPickerTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                hadMultiTouch = false
                juliaSelectionStarted = false
                doubleTapJustHandled = false
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                hadMultiTouch = true
                juliaSelectionStarted = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (!hadMultiTouch && !scaleDetector.isInProgress && event.pointerCount == 1) {
                    val movedDist = hypot((event.x - downX).toDouble(), (event.y - downY).toDouble())
                    if (juliaSelectionStarted || movedDist > JULIA_DRAG_SLOP_PX) {
                        juliaSelectionStarted = true
                        if (::gpuRenderer.isInitialized) {
                            gpuRenderer.selectJuliaAtPixel(event.x, event.y)
                            requestRender()
                        }
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                if (!hadMultiTouch && !scaleDetector.isInProgress && !doubleTapJustHandled) {
                    if (::gpuRenderer.isInitialized) {
                        val (cx, cy) = gpuRenderer.selectJuliaAtPixel(event.x, event.y)
                        requestRender()
                        onJuliaCCommitted?.invoke(cx, cy)
                    }
                }
                juliaSelectionStarted = false
                doubleTapJustHandled = false
            }
            MotionEvent.ACTION_CANCEL -> {
                juliaSelectionStarted = false
                doubleTapJustHandled = false
            }
        }
        return true
    }

    companion object {
        private const val JULIA_DRAG_SLOP_PX = 6.0
    }
}
