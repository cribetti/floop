package com.ribetti.floop.gpu

enum class PrecisionMode(val label: String) {
    FP32("FP32"),
    DF64("DF64"),
}

/**
 * Hysteresis threshold controller for automatic FP32 <-> DF64 precision switching.
 * - Zooming IN past ENTER_DF64_SPAN switches to emulated 48-bit DF64.
 * - Zooming OUT past EXIT_DF64_SPAN switches back to fast native FP32.
 */
object PrecisionPolicy {
    const val ENTER_DF64_SPAN: Double = 1.5e-4
    const val EXIT_DF64_SPAN: Double = 2.5e-4

    fun select(current: PrecisionMode, spanY: Double): PrecisionMode = when (current) {
        PrecisionMode.FP32 -> if (spanY < ENTER_DF64_SPAN) PrecisionMode.DF64 else PrecisionMode.FP32
        PrecisionMode.DF64 -> if (spanY > EXIT_DF64_SPAN) PrecisionMode.FP32 else PrecisionMode.DF64
    }
}

enum class JuliaExplorerMode {
    PICK_MANDELBROT,
    ZOOM_JULIA,
}

data class GpuStats(
    val gpuRenderer: String = "",
    val glVersion: String = "",
    val precisionMode: PrecisionMode = PrecisionMode.FP32,
    val shaderCompileMs: Float = 0f,
    val frameTimeMs: Float = 0f,
    val centerX: Double = 0.0,
    val centerY: Double = 0.0,
    val spanY: Double = 2.6,
    val zoomMultiplier: Double = 1.0,
    val isJuliaExplorer: Boolean = false,
    val juliaExplorerMode: JuliaExplorerMode = JuliaExplorerMode.PICK_MANDELBROT,
    val juliaCX: Double = -0.7269,
    val juliaCY: Double = 0.1889,
)
