package com.ribetti.floop.gpu

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import com.ribetti.floop.lang.CompiledProgram
import com.ribetti.floop.lang.Df64GlslCompiler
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
 * Maintains 64-bit Double camera coordinates and caches both the native FP32 and
 * emulated 48-bit DF64 linked GPU programs so crossing the zoom threshold in either
 * direction swaps instantaneously via glUseProgram().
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
    )

    private var fp32Program: LinkedProgram? = null
    private var df64Program: LinkedProgram? = null
    private var activePrecision: PrecisionMode = PrecisionMode.FP32
    private var df64CompileFailed: Boolean = false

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
        }
    }

    fun resetView() {
        synchronized(lock) {
            centerX = defaultView.centerX
            centerY = defaultView.centerY
            spanY = defaultView.spanY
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
        synchronized(lock) {
            nextToLoad = pendingProgram
            pendingProgram = null
            cx = centerX
            cy = centerY
            span = spanY
            baseSpan = defaultView.spanY
        }

        var precisionChanged = false
        if (nextToLoad != null) {
            clearCachedPrograms()
            activeProgram = nextToLoad
            df64CompileFailed = false
            // Pick initial precision directly from the starting view span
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

        val currentCompiled = activeProgram
        val gpuProg = if (currentCompiled != null) {
            ensureProgramForPrecision(currentCompiled, activePrecision)
        } else {
            null
        }

        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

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
        if (nextToLoad != null || precisionChanged || now - lastStatsReportNs >= 65_000_000L) {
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
                )
            )
        }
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

    private fun clearCachedPrograms() {
        fp32Program?.let { GLES30.glDeleteProgram(it.handle) }
        fp32Program = null
        df64Program?.let { GLES30.glDeleteProgram(it.handle) }
        df64Program = null
    }

    fun release() {
        clearCachedPrograms()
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
    }
}
