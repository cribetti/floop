package com.ribetti.floop.gpu

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import com.ribetti.floop.lang.CompiledProgram
import com.ribetti.floop.lang.Df64GlslCompiler
import com.ribetti.floop.lang.GlslCompiler
import com.ribetti.floop.lang.PaletteKind
import com.ribetti.floop.lang.ViewConfig
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.max

/**
 * Raw OpenGL ES 3.0 GPU execution engine for compiled Floop programs with
 * Auto Hybrid FP32 <-> DF64 precision switching.
 *
 * Also supports Dual-Viewport Interactive Julia Explorer mode:
 * - [JuliaExplorerMode.PICK_MANDELBROT]: Pass 1 renders the Julia set at its current viewport
 *   (resetting to `(0, 0)` / `spanY = 2.8` whenever a new `c` is picked), while Pass 2
 *   alpha-blends a zoomable Mandelbrot set silhouette (`FP32` or `DF64`) + `c` reticle.
 * - [JuliaExplorerMode.ZOOM_JULIA]: Hides the Mandelbrot silhouette and lets the user pan and
 *   zoom (`FP32` <-> `DF64`) directly inside the active Julia set's own viewport.
 */
class FloopGpuRenderer(
    private val onStatsUpdated: (GpuStats) -> Unit,
    private val onGpuError: (String) -> Unit,
) : GLSurfaceView.Renderer {

    private class LinkedProgram(
        val handle: Int,
        val uResolution: Int,
        val uCenter: Int,
        val uSpanY: Int,
        val uCenterX: Int,
        val uCenterY: Int,
        val uSpanYDf: Int,
        val uTime: Int,
        val uOne: Int,
        val uJuliaC: Int,
        val uJuliaCX: Int,
        val uJuliaCY: Int,
    )

    private var fp32Program: LinkedProgram? = null
    private var df64Program: LinkedProgram? = null
    private var activePrecision: PrecisionMode = PrecisionMode.FP32
    private var df64CompileFailed: Boolean = false

    // Cached Julia Explorer programs (FP32 & DF64 for both Julia pass and Silhouette pass)
    private var juliaExplorerProgram: LinkedProgram? = null
    private var juliaExplorerDf64Program: LinkedProgram? = null
    private var juliaExplorerDf64Failed: Boolean = false
    private var juliaExplorerPalette: PaletteKind? = null
    private var juliaExplorerIter: Int = -1
    private var silhouetteFp32Program: LinkedProgram? = null
    private var silhouetteDf64Program: LinkedProgram? = null
    private var silhouetteDf64Failed: Boolean = false

    private var juliaPrecision: PrecisionMode = PrecisionMode.FP32
    private var silhouettePrecision: PrecisionMode = PrecisionMode.FP32

    private var vaoHandle: Int = 0
    private var vboHandle: Int = 0

    private var surfaceWidth: Int = 1
    private var surfaceHeight: Int = 1

    private var gpuRendererName: String = "OpenGL ES 3.0"
    private var glVersionString: String = "3.0"
    private var lastShaderCompileMs: Float = 0f
    private var startTimeNs: Long = System.nanoTime()

    private val lock = Any()
    private var pendingProgram: CompiledProgram? = null
    private var activeProgram: CompiledProgram? = null
    private var defaultView: ViewConfig = ViewConfig()
    private var centerX: Double = 0.0
    private var centerY: Double = 0.0
    private var spanY: Double = 2.6

    // Julia Explorer state (two independent viewports: Mandelbrot silhouette & Julia set)
    private var juliaExplorerEnabled: Boolean = false
    private var juliaExplorerMode: JuliaExplorerMode = JuliaExplorerMode.PICK_MANDELBROT
    private var juliaCX: Double = DEFAULT_JULIA_CX
    private var juliaCY: Double = DEFAULT_JULIA_CY
    private var juliaCenterX: Double = JULIA_DEFAULT_CENTER_X
    private var juliaCenterY: Double = JULIA_DEFAULT_CENTER_Y
    private var juliaSpanY: Double = JULIA_RESET_SPAN_Y_DOUBLE
    private var mandelCenterX: Double = MANDEL_DEFAULT_CENTER_X
    private var mandelCenterY: Double = MANDEL_DEFAULT_CENTER_Y
    private var mandelSpanY: Double = MANDEL_DEFAULT_SPAN_Y
    private var statsDirty: Boolean = false

    private var lastStatsReportNs: Long = 0L

    fun loadProgram(compiled: CompiledProgram, resetCamera: Boolean = true) {
        synchronized(lock) {
            pendingProgram = compiled
            defaultView = compiled.viewConfig
            if (resetCamera) {
                centerX = compiled.viewConfig.centerX
                centerY = compiled.viewConfig.centerY
                spanY = compiled.viewConfig.spanY
            }
            statsDirty = true
        }
    }

    fun setJuliaExplorer(
        enabled: Boolean,
        initialCX: Double = DEFAULT_JULIA_CX,
        initialCY: Double = DEFAULT_JULIA_CY,
        resetSilhouette: Boolean = true,
        resetJuliaViewport: Boolean = true,
    ) {
        synchronized(lock) {
            juliaExplorerEnabled = enabled
            if (enabled) {
                juliaCX = initialCX
                juliaCY = initialCY
                if (resetSilhouette) {
                    mandelCenterX = MANDEL_DEFAULT_CENTER_X
                    mandelCenterY = MANDEL_DEFAULT_CENTER_Y
                    mandelSpanY = MANDEL_DEFAULT_SPAN_Y
                    silhouettePrecision = PrecisionMode.FP32
                }
                if (resetJuliaViewport) {
                    juliaCenterX = JULIA_DEFAULT_CENTER_X
                    juliaCenterY = JULIA_DEFAULT_CENTER_Y
                    juliaSpanY = JULIA_RESET_SPAN_Y_DOUBLE
                    juliaPrecision = PrecisionMode.FP32
                }
            }
            statsDirty = true
        }
    }

    fun setJuliaExplorerMode(mode: JuliaExplorerMode) {
        synchronized(lock) {
            if (juliaExplorerMode != mode) {
                juliaExplorerMode = mode
                statsDirty = true
            }
        }
    }

    fun getCurrentJuliaC(): Pair<Double, Double> = synchronized(lock) {
        juliaCX to juliaCY
    }

    fun selectJuliaAtPixel(touchX: Float, touchY: Float): Pair<Double, Double> {
        synchronized(lock) {
            val w = max(surfaceWidth, 1).toDouble()
            val h = max(surfaceHeight, 1).toDouble()
            val minDim = minOf(w, h)
            val glY = h - touchY.toDouble()
            val uvX = (touchX.toDouble() - 0.5 * w) / minDim
            val uvY = (glY - 0.5 * h) / minDim

            juliaCX = mandelCenterX + uvX * mandelSpanY
            juliaCY = mandelCenterY + uvY * mandelSpanY

            // Switching to pick another Julia set resets the Julia viewport to its default view
            juliaCenterX = JULIA_DEFAULT_CENTER_X
            juliaCenterY = JULIA_DEFAULT_CENTER_Y
            juliaSpanY = JULIA_RESET_SPAN_Y_DOUBLE
            juliaPrecision = PrecisionMode.FP32

            statsDirty = true
            return juliaCX to juliaCY
        }
    }

    fun panSilhouettePixels(dx: Float, dy: Float) {
        synchronized(lock) {
            val minDim = max(minOf(surfaceWidth, surfaceHeight), 1).toDouble()
            val worldPerPixel = mandelSpanY / minDim
            mandelCenterX -= dx.toDouble() * worldPerPixel
            mandelCenterY += dy.toDouble() * worldPerPixel
            statsDirty = true
        }
    }

    fun zoomSilhouetteAtPixel(focusX: Float, focusY: Float, scaleFactor: Float) {
        if (scaleFactor <= 0f || !scaleFactor.isFinite()) return
        synchronized(lock) {
            val w = max(surfaceWidth, 1).toDouble()
            val h = max(surfaceHeight, 1).toDouble()
            val minDim = minOf(w, h)
            val glY = h - focusY.toDouble()
            val uvX = (focusX.toDouble() - 0.5 * w) / minDim
            val uvY = (glY - 0.5 * h) / minDim

            val worldBeforeX = mandelCenterX + uvX * mandelSpanY
            val worldBeforeY = mandelCenterY + uvY * mandelSpanY

            val nextSpanY = (mandelSpanY / scaleFactor.toDouble()).coerceIn(MIN_SPAN_Y, MAX_SPAN_Y)
            mandelCenterX = worldBeforeX - uvX * nextSpanY
            mandelCenterY = worldBeforeY - uvY * nextSpanY
            mandelSpanY = nextSpanY
            statsDirty = true
        }
    }

    fun panJuliaPixels(dx: Float, dy: Float) {
        synchronized(lock) {
            if (!juliaExplorerEnabled || juliaExplorerMode != JuliaExplorerMode.ZOOM_JULIA) return
            val minDim = max(minOf(surfaceWidth, surfaceHeight), 1).toDouble()
            val worldPerPixel = juliaSpanY / minDim
            juliaCenterX -= dx.toDouble() * worldPerPixel
            juliaCenterY += dy.toDouble() * worldPerPixel
            statsDirty = true
        }
    }

    fun zoomJuliaAtPixel(focusX: Float, focusY: Float, scaleFactor: Float) {
        if (scaleFactor <= 0f || !scaleFactor.isFinite()) return
        synchronized(lock) {
            if (!juliaExplorerEnabled || juliaExplorerMode != JuliaExplorerMode.ZOOM_JULIA) return
            val w = max(surfaceWidth, 1).toDouble()
            val h = max(surfaceHeight, 1).toDouble()
            val minDim = minOf(w, h)
            val glY = h - focusY.toDouble()
            val uvX = (focusX.toDouble() - 0.5 * w) / minDim
            val uvY = (glY - 0.5 * h) / minDim

            val worldBeforeX = juliaCenterX + uvX * juliaSpanY
            val worldBeforeY = juliaCenterY + uvY * juliaSpanY

            val nextSpanY = (juliaSpanY / scaleFactor.toDouble()).coerceIn(MIN_SPAN_Y, MAX_SPAN_Y)
            juliaCenterX = worldBeforeX - uvX * nextSpanY
            juliaCenterY = worldBeforeY - uvY * nextSpanY
            juliaSpanY = nextSpanY
            statsDirty = true
        }
    }

    fun resetView() {
        synchronized(lock) {
            if (juliaExplorerEnabled) {
                if (juliaExplorerMode == JuliaExplorerMode.ZOOM_JULIA) {
                    juliaCenterX = JULIA_DEFAULT_CENTER_X
                    juliaCenterY = JULIA_DEFAULT_CENTER_Y
                    juliaSpanY = JULIA_RESET_SPAN_Y_DOUBLE
                    juliaPrecision = PrecisionMode.FP32
                } else {
                    mandelCenterX = MANDEL_DEFAULT_CENTER_X
                    mandelCenterY = MANDEL_DEFAULT_CENTER_Y
                    mandelSpanY = MANDEL_DEFAULT_SPAN_Y
                    silhouettePrecision = PrecisionMode.FP32
                    juliaCX = DEFAULT_JULIA_CX
                    juliaCY = DEFAULT_JULIA_CY
                    juliaCenterX = JULIA_DEFAULT_CENTER_X
                    juliaCenterY = JULIA_DEFAULT_CENTER_Y
                    juliaSpanY = JULIA_RESET_SPAN_Y_DOUBLE
                    juliaPrecision = PrecisionMode.FP32
                }
            }
            centerX = defaultView.centerX
            centerY = defaultView.centerY
            spanY = defaultView.spanY
            statsDirty = true
        }
    }

    fun panPixels(dx: Float, dy: Float) {
        synchronized(lock) {
            val minDim = max(minOf(surfaceWidth, surfaceHeight), 1).toDouble()
            val worldPerPixel = spanY / minDim
            centerX -= dx.toDouble() * worldPerPixel
            centerY += dy.toDouble() * worldPerPixel
        }
    }

    fun zoomAtPixel(focusX: Float, focusY: Float, scaleFactor: Float) {
        if (scaleFactor <= 0f || !scaleFactor.isFinite()) return
        synchronized(lock) {
            val w = max(surfaceWidth, 1).toDouble()
            val h = max(surfaceHeight, 1).toDouble()
            val minDim = minOf(w, h)
            // Convert screen touch (top-left origin) to GL frag coord (bottom-left origin)
            val glY = h - focusY.toDouble()
            val uvX = (focusX.toDouble() - 0.5 * w) / minDim
            val uvY = (glY - 0.5 * h) / minDim

            val worldBeforeX = centerX + uvX * spanY
            val worldBeforeY = centerY + uvY * spanY

            val nextSpanY = (spanY / scaleFactor.toDouble()).coerceIn(MIN_SPAN_Y, MAX_SPAN_Y)
            centerX = worldBeforeX - uvX * nextSpanY
            centerY = worldBeforeY - uvY * nextSpanY
            spanY = nextSpanY
        }
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0.035f, 0.04f, 0.065f, 1.0f)
        gpuRendererName = GLES30.glGetString(GLES30.GL_RENDERER) ?: "GPU"
        glVersionString = GLES30.glGetString(GLES30.GL_VERSION) ?: "OpenGL ES 3.0"
        startTimeNs = System.nanoTime()

        // Any previous EGL context's handles are invalidated on surface recreation
        fp32Program = null
        df64Program = null
        juliaExplorerProgram = null
        juliaExplorerDf64Program = null
        juliaExplorerDf64Failed = false
        juliaExplorerPalette = null
        juliaExplorerIter = -1
        silhouetteFp32Program = null
        silhouetteDf64Program = null
        silhouetteDf64Failed = false

        initFullscreenQuad()

        synchronized(lock) {
            if (pendingProgram == null && activeProgram != null) {
                pendingProgram = activeProgram
            }
        }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        surfaceWidth = max(width, 1)
        surfaceHeight = max(height, 1)
        GLES30.glViewport(0, 0, surfaceWidth, surfaceHeight)
    }

    override fun onDrawFrame(gl: GL10?) {
        val frameStartNs = System.nanoTime()

        val nextToLoad: CompiledProgram?
        val cx: Double
        val cy: Double
        val span: Double
        val baseSpan: Double
        val isJuliaMode: Boolean
        val explorerMode: JuliaExplorerMode
        val cReal: Double
        val cImag: Double
        val jvx: Double
        val jvy: Double
        val jvSpan: Double
        val mcx: Double
        val mcy: Double
        val mSpan: Double
        val forceStats: Boolean
        synchronized(lock) {
            nextToLoad = pendingProgram
            pendingProgram = null
            cx = centerX
            cy = centerY
            span = spanY
            baseSpan = defaultView.spanY
            isJuliaMode = juliaExplorerEnabled
            explorerMode = juliaExplorerMode
            cReal = juliaCX
            cImag = juliaCY
            jvx = juliaCenterX
            jvy = juliaCenterY
            jvSpan = juliaSpanY
            mcx = mandelCenterX
            mcy = mandelCenterY
            mSpan = mandelSpanY
            forceStats = statsDirty
            statsDirty = false
        }

        if (nextToLoad != null) {
            clearCachedStandardPrograms()
            activeProgram = nextToLoad
            df64CompileFailed = false
        }

        val currentCompiled = activeProgram
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

        if (isJuliaMode && currentCompiled != null && vaoHandle != 0) {
            drawJuliaExplorerFrame(
                frameStartNs = frameStartNs,
                compiled = currentCompiled,
                forceStats = nextToLoad != null || forceStats,
                mode = explorerMode,
                cReal = cReal,
                cImag = cImag,
                jvx = jvx,
                jvy = jvy,
                jvSpan = jvSpan,
                mcx = mcx,
                mcy = mcy,
                mSpan = mSpan,
            )
            return
        }

        var precisionChanged = false
        if (nextToLoad != null) {
            activePrecision = if (span < PrecisionPolicy.ENTER_DF64_SPAN) {
                PrecisionMode.DF64
            } else {
                PrecisionMode.FP32
            }
            precisionChanged = true
        } else {
            val desired = PrecisionPolicy.select(activePrecision, span)
            if (desired != activePrecision) {
                activePrecision = desired
                precisionChanged = true
            }
        }

        val gpuProg = currentCompiled?.let { ensureProgramForPrecision(it, activePrecision) }

        if (gpuProg != null && vaoHandle != 0) {
            GLES30.glUseProgram(gpuProg.handle)
            if (gpuProg.uResolution >= 0) {
                GLES30.glUniform2f(gpuProg.uResolution, surfaceWidth.toFloat(), surfaceHeight.toFloat())
            }
            if (gpuProg.uTime >= 0) {
                val elapsedSec = (System.nanoTime() - startTimeNs) / 1_000_000_000f
                GLES30.glUniform1f(gpuProg.uTime, elapsedSec)
            }

            if (activePrecision == PrecisionMode.DF64 && gpuProg === df64Program) {
                val (cxHi, cxLo) = Df64GlslCompiler.splitDouble(cx)
                val (cyHi, cyLo) = Df64GlslCompiler.splitDouble(cy)
                val (spHi, spLo) = Df64GlslCompiler.splitDouble(span)
                if (gpuProg.uCenterX >= 0) GLES30.glUniform2f(gpuProg.uCenterX, cxHi, cxLo)
                if (gpuProg.uCenterY >= 0) GLES30.glUniform2f(gpuProg.uCenterY, cyHi, cyLo)
                if (gpuProg.uSpanYDf >= 0) GLES30.glUniform2f(gpuProg.uSpanYDf, spHi, spLo)
                if (gpuProg.uOne >= 0) GLES30.glUniform1f(gpuProg.uOne, 1.0f)
            } else {
                if (gpuProg.uCenter >= 0) {
                    GLES30.glUniform2f(gpuProg.uCenter, cx.toFloat(), cy.toFloat())
                }
                if (gpuProg.uSpanY >= 0) {
                    GLES30.glUniform1f(gpuProg.uSpanY, span.toFloat())
                }
            }

            GLES30.glBindVertexArray(vaoHandle)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
            GLES30.glBindVertexArray(0)
        }

        val frameMs = (System.nanoTime() - frameStartNs) / 1_000_000f
        val now = System.nanoTime()
        if (nextToLoad != null || precisionChanged || forceStats || now - lastStatsReportNs >= 65_000_000L) {
            lastStatsReportNs = now
            val reportedMode = if (gpuProg === df64Program) PrecisionMode.DF64 else PrecisionMode.FP32
            val refSpan = if (baseSpan < 0.01) 2.6 else baseSpan
            onStatsUpdated(
                GpuStats(
                    gpuRenderer = gpuRendererName,
                    glVersion = glVersionString,
                    precisionMode = reportedMode,
                    shaderCompileMs = lastShaderCompileMs,
                    frameTimeMs = frameMs,
                    centerX = cx,
                    centerY = cy,
                    spanY = span,
                    zoomMultiplier = refSpan / max(span, MIN_SPAN_Y),
                    isJuliaExplorer = false,
                ),
            )
        }
    }

    private fun drawJuliaExplorerFrame(
        frameStartNs: Long,
        compiled: CompiledProgram,
        forceStats: Boolean,
        mode: JuliaExplorerMode,
        cReal: Double,
        cImag: Double,
        jvx: Double,
        jvy: Double,
        jvSpan: Double,
        mcx: Double,
        mcy: Double,
        mSpan: Double,
    ) {
        val desiredJuliaPrec = PrecisionPolicy.select(juliaPrecision, jvSpan)
        val juliaPrecChanged = desiredJuliaPrec != juliaPrecision
        juliaPrecision = desiredJuliaPrec

        val desiredSilPrec = PrecisionPolicy.select(silhouettePrecision, mSpan)
        val silPrecChanged = desiredSilPrec != silhouettePrecision
        silhouettePrecision = desiredSilPrec

        val pass1Prog = ensureJuliaExplorerProgram(compiled, juliaPrecision)
        val pass2Prog = if (mode == JuliaExplorerMode.PICK_MANDELBROT) {
            ensureSilhouetteProgram(silhouettePrecision)
        } else {
            null
        }

        // Pass 1: Julia set at its own independent viewport (FP32 or DF64)
        if (pass1Prog != null) {
            GLES30.glUseProgram(pass1Prog.handle)
            if (pass1Prog.uResolution >= 0) {
                GLES30.glUniform2f(pass1Prog.uResolution, surfaceWidth.toFloat(), surfaceHeight.toFloat())
            }
            if (pass1Prog === juliaExplorerDf64Program) {
                val (cxHi, cxLo) = Df64GlslCompiler.splitDouble(jvx)
                val (cyHi, cyLo) = Df64GlslCompiler.splitDouble(jvy)
                val (spHi, spLo) = Df64GlslCompiler.splitDouble(jvSpan)
                val (jxHi, jxLo) = Df64GlslCompiler.splitDouble(cReal)
                val (jyHi, jyLo) = Df64GlslCompiler.splitDouble(cImag)
                if (pass1Prog.uCenterX >= 0) GLES30.glUniform2f(pass1Prog.uCenterX, cxHi, cxLo)
                if (pass1Prog.uCenterY >= 0) GLES30.glUniform2f(pass1Prog.uCenterY, cyHi, cyLo)
                if (pass1Prog.uSpanYDf >= 0) GLES30.glUniform2f(pass1Prog.uSpanYDf, spHi, spLo)
                if (pass1Prog.uJuliaCX >= 0) GLES30.glUniform2f(pass1Prog.uJuliaCX, jxHi, jxLo)
                if (pass1Prog.uJuliaCY >= 0) GLES30.glUniform2f(pass1Prog.uJuliaCY, jyHi, jyLo)
                if (pass1Prog.uOne >= 0) GLES30.glUniform1f(pass1Prog.uOne, 1.0f)
            } else {
                if (pass1Prog.uCenter >= 0) {
                    GLES30.glUniform2f(pass1Prog.uCenter, jvx.toFloat(), jvy.toFloat())
                }
                if (pass1Prog.uSpanY >= 0) {
                    GLES30.glUniform1f(pass1Prog.uSpanY, jvSpan.toFloat())
                }
                if (pass1Prog.uJuliaC >= 0) {
                    GLES30.glUniform2f(pass1Prog.uJuliaC, cReal.toFloat(), cImag.toFloat())
                }
            }

            GLES30.glBindVertexArray(vaoHandle)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
            GLES30.glBindVertexArray(0)
        }

        // Pass 2: Zoomable Mandelbrot silhouette + active `c` reticle overlay (only in PICK_MANDELBROT)
        if (pass2Prog != null) {
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)

            GLES30.glUseProgram(pass2Prog.handle)
            if (pass2Prog.uResolution >= 0) {
                GLES30.glUniform2f(pass2Prog.uResolution, surfaceWidth.toFloat(), surfaceHeight.toFloat())
            }
            if (pass2Prog === silhouetteDf64Program) {
                val (cxHi, cxLo) = Df64GlslCompiler.splitDouble(mcx)
                val (cyHi, cyLo) = Df64GlslCompiler.splitDouble(mcy)
                val (spHi, spLo) = Df64GlslCompiler.splitDouble(mSpan)
                val (jxHi, jxLo) = Df64GlslCompiler.splitDouble(cReal)
                val (jyHi, jyLo) = Df64GlslCompiler.splitDouble(cImag)
                if (pass2Prog.uCenterX >= 0) GLES30.glUniform2f(pass2Prog.uCenterX, cxHi, cxLo)
                if (pass2Prog.uCenterY >= 0) GLES30.glUniform2f(pass2Prog.uCenterY, cyHi, cyLo)
                if (pass2Prog.uSpanYDf >= 0) GLES30.glUniform2f(pass2Prog.uSpanYDf, spHi, spLo)
                if (pass2Prog.uJuliaCX >= 0) GLES30.glUniform2f(pass2Prog.uJuliaCX, jxHi, jxLo)
                if (pass2Prog.uJuliaCY >= 0) GLES30.glUniform2f(pass2Prog.uJuliaCY, jyHi, jyLo)
                if (pass2Prog.uOne >= 0) GLES30.glUniform1f(pass2Prog.uOne, 1.0f)
            } else {
                if (pass2Prog.uCenter >= 0) {
                    GLES30.glUniform2f(pass2Prog.uCenter, mcx.toFloat(), mcy.toFloat())
                }
                if (pass2Prog.uSpanY >= 0) {
                    GLES30.glUniform1f(pass2Prog.uSpanY, mSpan.toFloat())
                }
                if (pass2Prog.uJuliaC >= 0) {
                    GLES30.glUniform2f(pass2Prog.uJuliaC, cReal.toFloat(), cImag.toFloat())
                }
            }

            GLES30.glBindVertexArray(vaoHandle)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
            GLES30.glBindVertexArray(0)
            GLES30.glDisable(GLES30.GL_BLEND)
        }

        val frameMs = (System.nanoTime() - frameStartNs) / 1_000_000f
        val now = System.nanoTime()
        if (forceStats || juliaPrecChanged || silPrecChanged || now - lastStatsReportNs >= 50_000_000L) {
            lastStatsReportNs = now
            val activeIsZoomJulia = (mode == JuliaExplorerMode.ZOOM_JULIA)
            val reportedMode = if (activeIsZoomJulia) {
                if (pass1Prog === juliaExplorerDf64Program) PrecisionMode.DF64 else PrecisionMode.FP32
            } else {
                if (pass2Prog === silhouetteDf64Program) PrecisionMode.DF64 else PrecisionMode.FP32
            }
            val reportedCenterX = if (activeIsZoomJulia) jvx else mcx
            val reportedCenterY = if (activeIsZoomJulia) jvy else mcy
            val reportedSpanY = if (activeIsZoomJulia) jvSpan else mSpan
            val reportedBaseSpan = if (activeIsZoomJulia) JULIA_RESET_SPAN_Y_DOUBLE else MANDEL_DEFAULT_SPAN_Y

            onStatsUpdated(
                GpuStats(
                    gpuRenderer = gpuRendererName,
                    glVersion = glVersionString,
                    precisionMode = reportedMode,
                    shaderCompileMs = lastShaderCompileMs,
                    frameTimeMs = frameMs,
                    centerX = reportedCenterX,
                    centerY = reportedCenterY,
                    spanY = reportedSpanY,
                    zoomMultiplier = reportedBaseSpan / max(reportedSpanY, MIN_SPAN_Y),
                    isJuliaExplorer = true,
                    juliaExplorerMode = mode,
                    juliaCX = cReal,
                    juliaCY = cImag,
                ),
            )
        }
    }

    private fun ensureJuliaExplorerProgram(
        compiled: CompiledProgram,
        mode: PrecisionMode,
    ): LinkedProgram? {
        val targetPalette = compiled.palette
        val targetIter = compiled.maxIterations.coerceIn(16, 1024)
        if (juliaExplorerPalette != targetPalette || juliaExplorerIter != targetIter) {
            juliaExplorerProgram?.let { GLES30.glDeleteProgram(it.handle) }
            juliaExplorerProgram = null
            juliaExplorerDf64Program?.let { GLES30.glDeleteProgram(it.handle) }
            juliaExplorerDf64Program = null
            juliaExplorerDf64Failed = false
            juliaExplorerPalette = targetPalette
            juliaExplorerIter = targetIter
        }

        if (mode == PrecisionMode.DF64 && !juliaExplorerDf64Failed) {
            juliaExplorerDf64Program?.let { return it }
            val frag = JuliaExplorerShaders.buildJuliaDf64FragmentShader(targetPalette, targetIter)
            val linked = compileAndLink(GlslCompiler.FULLSCREEN_VERTEX_SHADER, frag, "JuliaExplorerDF64")
            if (linked != null) {
                juliaExplorerDf64Program = linked
                return linked
            }
            juliaExplorerDf64Failed = true
            juliaPrecision = PrecisionMode.FP32
        }

        juliaExplorerProgram?.let { return it }
        val frag = JuliaExplorerShaders.buildJuliaFragmentShader(targetPalette, targetIter)
        val linked = compileAndLink(GlslCompiler.FULLSCREEN_VERTEX_SHADER, frag, "JuliaExplorer")
        if (linked != null) {
            juliaExplorerProgram = linked
        }
        return linked
    }

    private fun ensureSilhouetteProgram(mode: PrecisionMode): LinkedProgram? {
        if (mode == PrecisionMode.DF64 && !silhouetteDf64Failed) {
            silhouetteDf64Program?.let { return it }
            val frag = JuliaExplorerShaders.buildMandelbrotSilhouetteDf64Shader()
            val linked = compileAndLink(GlslCompiler.FULLSCREEN_VERTEX_SHADER, frag, "SilhouetteDF64")
            if (linked != null) {
                silhouetteDf64Program = linked
                return linked
            }
            silhouetteDf64Failed = true
            silhouettePrecision = PrecisionMode.FP32
        }
        silhouetteFp32Program?.let { return it }
        val frag = JuliaExplorerShaders.buildMandelbrotSilhouetteFp32Shader()
        val linked = compileAndLink(GlslCompiler.FULLSCREEN_VERTEX_SHADER, frag, "SilhouetteFP32")
        silhouetteFp32Program = linked
        return linked
    }

    private fun ensureProgramForPrecision(
        compiled: CompiledProgram,
        mode: PrecisionMode,
    ): LinkedProgram? {
        if (mode == PrecisionMode.DF64 && !df64CompileFailed) {
            df64Program?.let { return it }
            val linked = compileAndLink(compiled.vertexShader, compiled.fragmentShaderDf64, "DF64")
            if (linked != null) {
                df64Program = linked
                return linked
            }
            df64CompileFailed = true
            activePrecision = PrecisionMode.FP32
        }
        fp32Program?.let { return it }
        val linked = compileAndLink(compiled.vertexShader, compiled.fragmentShader, "FP32")
        fp32Program = linked
        return linked
    }

    private fun initFullscreenQuad() {
        val vertices = floatArrayOf(
            -1f, -1f,
             1f, -1f,
            -1f,  1f,
             1f,  1f,
        )
        val buffer: FloatBuffer = ByteBuffer
            .allocateDirect(vertices.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(vertices)
                position(0)
            }

        val vaos = IntArray(1)
        val vbos = IntArray(1)
        GLES30.glGenVertexArrays(1, vaos, 0)
        GLES30.glGenBuffers(1, vbos, 0)
        vaoHandle = vaos[0]
        vboHandle = vbos[0]

        GLES30.glBindVertexArray(vaoHandle)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vboHandle)
        GLES30.glBufferData(
            GLES30.GL_ARRAY_BUFFER,
            vertices.size * 4,
            buffer,
            GLES30.GL_STATIC_DRAW,
        )
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 2 * 4, 0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindVertexArray(0)
    }

    private fun compileAndLink(vertSrc: String, fragSrc: String, label: String): LinkedProgram? {
        val t0 = System.nanoTime()
        val vertShader = compileShader(GLES30.GL_VERTEX_SHADER, vertSrc, label)
        if (vertShader == 0) return null

        val fragShader = compileShader(GLES30.GL_FRAGMENT_SHADER, fragSrc, label)
        if (fragShader == 0) {
            GLES30.glDeleteShader(vertShader)
            return null
        }

        val handle = GLES30.glCreateProgram()
        GLES30.glAttachShader(handle, vertShader)
        GLES30.glAttachShader(handle, fragShader)
        GLES30.glLinkProgram(handle)

        GLES30.glDeleteShader(vertShader)
        GLES30.glDeleteShader(fragShader)

        val linkStatus = IntArray(1)
        GLES30.glGetProgramiv(handle, GLES30.GL_LINK_STATUS, linkStatus, 0)
        if (linkStatus[0] == 0) {
            val log = GLES30.glGetProgramInfoLog(handle)
            GLES30.glDeleteProgram(handle)
            onGpuError("GPU $label link error: $log")
            return null
        }

        lastShaderCompileMs = (System.nanoTime() - t0) / 1_000_000f
        return LinkedProgram(
            handle = handle,
            uResolution = GLES30.glGetUniformLocation(handle, "u_resolution"),
            uCenter = GLES30.glGetUniformLocation(handle, "u_center"),
            uSpanY = GLES30.glGetUniformLocation(handle, "u_spanY"),
            uCenterX = GLES30.glGetUniformLocation(handle, "u_centerX"),
            uCenterY = GLES30.glGetUniformLocation(handle, "u_centerY"),
            uSpanYDf = GLES30.glGetUniformLocation(handle, "u_spanY_df"),
            uTime = GLES30.glGetUniformLocation(handle, "u_time"),
            uOne = GLES30.glGetUniformLocation(handle, "u_one"),
            uJuliaC = GLES30.glGetUniformLocation(handle, "u_juliaC"),
            uJuliaCX = GLES30.glGetUniformLocation(handle, "u_juliaCX"),
            uJuliaCY = GLES30.glGetUniformLocation(handle, "u_juliaCY"),
        )
    }

    private fun compileShader(type: Int, source: String, label: String): Int {
        val shader = GLES30.glCreateShader(type)
        if (shader == 0) {
            onGpuError("Failed to allocate GPU shader handle")
            return 0
        }
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)

        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES30.glGetShaderInfoLog(shader)
            GLES30.glDeleteShader(shader)
            val kind = if (type == GLES30.GL_VERTEX_SHADER) "Vertex" else "$label Fragment"
            onGpuError("GPU $kind shader compile error:\n$log")
            return 0
        }
        return shader
    }

    private fun clearCachedStandardPrograms() {
        fp32Program?.let { GLES30.glDeleteProgram(it.handle) }
        fp32Program = null
        df64Program?.let { GLES30.glDeleteProgram(it.handle) }
        df64Program = null
    }

    private fun clearCachedJuliaExplorerPrograms() {
        juliaExplorerProgram?.let { GLES30.glDeleteProgram(it.handle) }
        juliaExplorerProgram = null
        juliaExplorerDf64Program?.let { GLES30.glDeleteProgram(it.handle) }
        juliaExplorerDf64Program = null
        juliaExplorerDf64Failed = false
        juliaExplorerPalette = null
        juliaExplorerIter = -1
        silhouetteFp32Program?.let { GLES30.glDeleteProgram(it.handle) }
        silhouetteFp32Program = null
        silhouetteDf64Program?.let { GLES30.glDeleteProgram(it.handle) }
        silhouetteDf64Program = null
    }

    fun release() {
        clearCachedStandardPrograms()
        clearCachedJuliaExplorerPrograms()
        if (vboHandle != 0) {
            GLES30.glDeleteBuffers(1, intArrayOf(vboHandle), 0)
            vboHandle = 0
        }
        if (vaoHandle != 0) {
            GLES30.glDeleteVertexArrays(1, intArrayOf(vaoHandle), 0)
            vaoHandle = 0
        }
    }

    companion object {
        const val MIN_SPAN_Y: Double = 1e-13
        const val MAX_SPAN_Y: Double = 200.0
        const val DEFAULT_JULIA_CX: Double = -0.7269
        const val DEFAULT_JULIA_CY: Double = 0.1889
        const val JULIA_DEFAULT_CENTER_X: Double = 0.0
        const val JULIA_DEFAULT_CENTER_Y: Double = 0.0
        const val JULIA_RESET_SPAN_Y_DOUBLE: Double = 2.8
        const val MANDEL_DEFAULT_CENTER_X: Double = -0.5
        const val MANDEL_DEFAULT_CENTER_Y: Double = 0.0
        const val MANDEL_DEFAULT_SPAN_Y: Double = 2.6
    }
}
