package com.ribetti.floop.ui

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.ribetti.floop.R
import com.ribetti.floop.gpu.FloopGpuRenderer
import com.ribetti.floop.gpu.FloopSurfaceView
import com.ribetti.floop.gpu.GpuStats
import com.ribetti.floop.gpu.JuliaExplorerMode
import com.ribetti.floop.gpu.JuliaExplorerShaders
import com.ribetti.floop.lang.CompileResult
import com.ribetti.floop.lang.CompiledProgram
import com.ribetti.floop.lang.FloopCompiler
import com.ribetti.floop.lang.FloopStdlib
import com.ribetti.floop.lang.PaletteKind
import com.ribetti.floop.presets.FractalPreset
import com.ribetti.floop.presets.FractalPresets
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var surfaceView: FloopSurfaceView
    private lateinit var topHudBar: View
    private lateinit var bottomPresetBar: View
    private lateinit var gpuHudText: TextView
    private lateinit var errorBanner: TextView
    private lateinit var codeEditor: EditText
    private lateinit var editorPanel: View
    private lateinit var presetChipGroup: ChipGroup
    private lateinit var paletteChipGroup: ChipGroup
    private lateinit var paletteScrollView: HorizontalScrollView
    private lateinit var juliaModeBar: View
    private lateinit var juliaModeChipGroup: ChipGroup
    private val paletteChips = mutableMapOf<PaletteKind, Chip>()
    private val juliaModeChips = mutableMapOf<JuliaExplorerMode, Chip>()

    private var lastCompiled: CompiledProgram? = null
    private var editorVisible = false
    private var hudVisible = true
    private var isJuliaExplorerActive = false
    private var currentJuliaExplorerMode = JuliaExplorerMode.PICK_MANDELBROT
    private var lastMandelSpanY = FloopGpuRenderer.MANDEL_DEFAULT_SPAN_Y

    private val juliaCallRegex = Regex(
        """^([ \t]*julia\s*\(\s*\(\s*)([-+]?\d+(?:\.\d+)?(?:[eE][-+]?\d+)?)\s*,\s*([-+]?\d+(?:\.\d+)?(?:[eE][-+]?\d+)?)(\s*\).*)$"""
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // True edge-to-edge full-screen rendering behind system bars & display cutout
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)
        enableImmersiveSystemBars()

        surfaceView = findViewById(R.id.floopSurfaceView)
        topHudBar = findViewById(R.id.topHudBar)
        bottomPresetBar = findViewById(R.id.bottomPresetBar)
        gpuHudText = findViewById(R.id.gpuHudText)
        errorBanner = findViewById(R.id.errorBanner)
        codeEditor = findViewById(R.id.codeEditor)
        editorPanel = findViewById(R.id.editorPanel)
        presetChipGroup = findViewById(R.id.presetChipGroup)
        paletteChipGroup = findViewById(R.id.paletteChipGroup)
        paletteScrollView = findViewById(R.id.paletteScrollView)
        juliaModeBar = findViewById(R.id.juliaModeBar)
        juliaModeChipGroup = findViewById(R.id.juliaModeChipGroup)

        applyFloatingOverlayInsets()

        surfaceView.initialize(
            onStatsUpdated = ::updateHud,
            onGpuError = ::showError,
            onSingleTapCanvas = ::handleCanvasSingleTap,
            onJuliaCCommitted = ::syncJuliaCoordinateToEditor,
        )

        findViewById<MaterialButton>(R.id.runGpuButton).setOnClickListener {
            compileAndRun(
                source = codeEditor.text.toString(),
                resetCamera = false,
                syncJuliaCFromSource = true,
            )
        }
        findViewById<MaterialButton>(R.id.resetViewButton).setOnClickListener {
            surfaceView.resetCamera()
        }
        findViewById<MaterialButton>(R.id.inspectGlslButton).setOnClickListener {
            showGlslInspector()
        }
        findViewById<MaterialButton>(R.id.helpButton).setOnClickListener {
            showLanguageDocs()
        }
        findViewById<MaterialButton>(R.id.toggleEditorButton).setOnClickListener {
            setEditorVisible(!editorVisible)
        }
        findViewById<MaterialButton>(R.id.closeEditorButton).setOnClickListener {
            setEditorVisible(false)
        }

        populateJuliaModeChips()
        populatePaletteChips()
        populatePresetChips()
        selectPreset(FractalPresets.byId("mandelbrot"))
    }

    private fun enableImmersiveSystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    private fun hideKeyboard() {
        codeEditor.clearFocus()
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.ime())
    }

    private fun applyFloatingOverlayInsets() {
        val root = findViewById<View>(R.id.rootContainer)
        val baseTopPad = topHudBar.paddingTop
        val baseBottomPad = bottomPresetBar.paddingBottom
        val density = resources.displayMetrics.density
        val defaultEditorHeightPx = (290f * density).toInt()
        val minEditorHeightPx = (160f * density).toInt()
        val topReservePx = (72f * density).toInt()

        ViewCompat.setOnApplyWindowInsetsListener(root) { container, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.systemBars()
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())

            val desiredTopPad = baseTopPad + bars.top
            if (topHudBar.paddingTop != desiredTopPad) {
                topHudBar.setPadding(
                    topHudBar.paddingLeft,
                    desiredTopPad,
                    topHudBar.paddingRight,
                    topHudBar.paddingBottom,
                )
            }

            val desiredPresetBottomPad = baseBottomPad + bars.bottom
            if (bottomPresetBar.paddingBottom != desiredPresetBottomPad) {
                bottomPresetBar.setPadding(
                    bottomPresetBar.paddingLeft,
                    bottomPresetBar.paddingTop,
                    bottomPresetBar.paddingRight,
                    desiredPresetBottomPad,
                )
            }

            // Shift the entire editor panel UP above the soft keyboard via bottomMargin
            // (never paddingBottom, which would crush the EditText inside its fixed height).
            val targetBottomMargin = maxOf(bars.bottom, ime.bottom)
            val containerHeight = container.height
            val targetHeight = if (containerHeight > 0) {
                val maxAvailable = (containerHeight - bars.top - topReservePx - targetBottomMargin)
                    .coerceAtLeast(minEditorHeightPx)
                minOf(defaultEditorHeightPx, maxAvailable)
            } else {
                defaultEditorHeightPx
            }

            val params = editorPanel.layoutParams as ViewGroup.MarginLayoutParams
            if (params.bottomMargin != targetBottomMargin || params.height != targetHeight) {
                params.bottomMargin = targetBottomMargin
                params.height = targetHeight
                editorPanel.layoutParams = params
            }
            insets
        }
    }

    override fun onResume() {
        super.onResume()
        if (!editorVisible) {
            enableImmersiveSystemBars()
        }
        surfaceView.onResume()
    }

    override fun onPause() {
        surfaceView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        surfaceView.releaseGpuResources()
        super.onDestroy()
    }

    private fun handleCanvasSingleTap() {
        if (editorVisible) {
            setEditorVisible(false)
            return
        }
        if (isJuliaExplorerActive && currentJuliaExplorerMode == JuliaExplorerMode.PICK_MANDELBROT) {
            return
        }
        toggleHudVisibility()
    }

    private fun toggleHudVisibility() {
        if (editorVisible) {
            setEditorVisible(false)
            return
        }
        hudVisible = !hudVisible
        val vis = if (hudVisible) View.VISIBLE else View.GONE
        topHudBar.visibility = vis
        bottomPresetBar.visibility = vis
    }

    private fun setEditorVisible(visible: Boolean) {
        editorVisible = visible
        editorPanel.visibility = if (visible) View.VISIBLE else View.GONE
        bottomPresetBar.visibility = if (!visible && hudVisible) View.VISIBLE else View.GONE
        if (visible) {
            hudVisible = true
            topHudBar.visibility = View.VISIBLE
            ViewCompat.requestApplyInsets(findViewById(R.id.rootContainer))
        } else {
            hideKeyboard()
            enableImmersiveSystemBars()
        }
    }

    private fun populatePaletteChips() {
        val chipBg = ContextCompat.getColor(this, R.color.floop_chip_bg)
        val chipSelected = ContextCompat.getColor(this, R.color.floop_chip_selected)
        val textPrimary = ContextCompat.getColor(this, R.color.floop_text_primary)
        val density = resources.displayMetrics.density
        val swatchSizePx = (10f * density).toInt()

        val bgStateList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(chipSelected, chipBg),
        )

        PaletteKind.entries.forEach { palette ->
            val swatch = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setSize(swatchSizePx, swatchSizePx)
                setColor(paletteSwatchColor(palette))
            }
            val chip = Chip(this).apply {
                id = View.generateViewId()
                text = palette.displayName
                isCheckable = true
                isChecked = palette == PaletteKind.INFERNO
                isCheckedIconVisible = false
                isChipIconVisible = true
                chipIcon = swatch
                chipIconSize = 10f * density
                chipBackgroundColor = bgStateList
                setTextColor(textPrimary)
                setOnClickListener { selectPalette(palette) }
            }
            paletteChips[palette] = chip
            paletteChipGroup.addView(chip)
        }
    }

    private fun paletteSwatchColor(palette: PaletteKind): Int = when (palette) {
        PaletteKind.INFERNO -> Color.rgb(245, 118, 42)
        PaletteKind.OCEAN -> Color.rgb(42, 186, 232)
        PaletteKind.FIRE -> Color.rgb(235, 68, 38)
        PaletteKind.ICE -> Color.rgb(138, 218, 255)
        PaletteKind.NEON -> Color.rgb(232, 62, 240)
        PaletteKind.GOLD -> Color.rgb(242, 194, 62)
        PaletteKind.PLASMA -> Color.rgb(168, 72, 245)
        PaletteKind.SUNSET -> Color.rgb(245, 98, 128)
        PaletteKind.MONO -> Color.rgb(212, 218, 228)
    }

    private fun syncPaletteSelection(palette: PaletteKind) {
        val chip = paletteChips[palette] ?: return
        if (!chip.isChecked) {
            paletteChipGroup.check(chip.id)
        }
        paletteScrollView.post {
            val targetX = (chip.left - (paletteScrollView.width - chip.width) / 2).coerceAtLeast(0)
            paletteScrollView.smoothScrollTo(targetX, 0)
        }
    }

    private fun selectPalette(palette: PaletteKind) {
        val updatedSource = applyPaletteToSource(codeEditor.text.toString(), palette)
        codeEditor.setText(updatedSource)
        compileAndRun(
            source = updatedSource,
            resetCamera = false,
            resetJuliaSilhouette = false,
            syncJuliaCFromSource = false,
        )
    }

    private fun applyPaletteToSource(source: String, palette: PaletteKind): String {
        val lines = source.lines().toMutableList()
        var braceDepth = 0
        var lastTopLevelPaletteLine = -1
        val paletteRegex = Regex("""^([ \t]*palette[ \t]+)[A-Za-z_][A-Za-z0-9_]*(.*)$""")

        for (idx in lines.indices) {
            val line = lines[idx]
            val codePart = line.substringBefore('#')
            if (braceDepth == 0 && paletteRegex.matches(codePart)) {
                lastTopLevelPaletteLine = idx
            }
            for (ch in codePart) {
                when (ch) {
                    '{' -> braceDepth++
                    '}' -> if (braceDepth > 0) braceDepth--
                }
            }
        }

        if (lastTopLevelPaletteLine >= 0) {
            val line = lines[lastTopLevelPaletteLine]
            val hashIdx = line.indexOf('#')
            val codePart = if (hashIdx >= 0) line.substring(0, hashIdx) else line
            val commentPart = if (hashIdx >= 0) line.substring(hashIdx) else ""
            val updatedCode = paletteRegex.replace(codePart, "$1${palette.id}$2")
            lines[lastTopLevelPaletteLine] = updatedCode + commentPart
            return lines.joinToString("\n")
        }

        val trimmedEnd = source.trimEnd()
        return if (trimmedEnd.isEmpty()) {
            "palette ${palette.id}"
        } else {
            "$trimmedEnd\npalette ${palette.id}"
        }
    }

    private fun populateJuliaModeChips() {
        val chipBg = ContextCompat.getColor(this, R.color.floop_chip_bg)
        val chipSelected = ContextCompat.getColor(this, R.color.floop_chip_selected)
        val textPrimary = ContextCompat.getColor(this, R.color.floop_text_primary)

        val bgStateList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(chipSelected, chipBg),
        )

        val items = listOf(
            JuliaExplorerMode.PICK_MANDELBROT to "Pick c (Silhouette)",
            JuliaExplorerMode.ZOOM_JULIA to "Zoom Julia",
        )
        items.forEach { (mode, label) ->
            val chip = Chip(this).apply {
                id = View.generateViewId()
                text = label
                isCheckable = true
                isChecked = (mode == JuliaExplorerMode.PICK_MANDELBROT)
                chipBackgroundColor = bgStateList
                setTextColor(textPrimary)
                setOnClickListener { switchJuliaExplorerMode(mode) }
            }
            juliaModeChips[mode] = chip
            juliaModeChipGroup.addView(chip)
        }
    }

    private fun switchJuliaExplorerMode(mode: JuliaExplorerMode) {
        currentJuliaExplorerMode = mode
        syncJuliaModeSelection(mode)
        surfaceView.setJuliaExplorerMode(mode)
    }

    private fun syncJuliaModeSelection(mode: JuliaExplorerMode) {
        val chip = juliaModeChips[mode] ?: return
        if (!chip.isChecked) {
            juliaModeChipGroup.check(chip.id)
        }
    }

    private fun populatePresetChips() {
        val chipBg = ContextCompat.getColor(this, R.color.floop_chip_bg)
        val chipSelected = ContextCompat.getColor(this, R.color.floop_chip_selected)
        val textPrimary = ContextCompat.getColor(this, R.color.floop_text_primary)

        val bgStateList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(chipSelected, chipBg),
        )

        FractalPresets.all.forEachIndexed { index, preset ->
            val chip = Chip(this).apply {
                id = View.generateViewId()
                text = preset.title
                isCheckable = true
                isChecked = index == 0
                chipBackgroundColor = bgStateList
                setTextColor(textPrimary)
                setOnClickListener { selectPreset(preset) }
            }
            presetChipGroup.addView(chip)
        }
    }

    private fun selectPreset(preset: FractalPreset) {
        isJuliaExplorerActive = (preset.id == "julia")
        if (isJuliaExplorerActive) {
            currentJuliaExplorerMode = JuliaExplorerMode.PICK_MANDELBROT
            syncJuliaModeSelection(JuliaExplorerMode.PICK_MANDELBROT)
        }
        juliaModeBar.visibility = if (isJuliaExplorerActive) View.VISIBLE else View.GONE
        codeEditor.setText(preset.source)
        compileAndRun(
            source = preset.source,
            resetCamera = true,
            resetJuliaSilhouette = true,
            syncJuliaCFromSource = true,
        )
    }

    private fun compileAndRun(
        source: String,
        resetCamera: Boolean,
        resetJuliaSilhouette: Boolean = false,
        syncJuliaCFromSource: Boolean = false,
    ) {
        when (val result = FloopCompiler.compile(source)) {
            is CompileResult.Success -> {
                hideError()
                lastCompiled = result.program
                syncPaletteSelection(result.program.palette)
                val parsedC = parseJuliaCallC(source)
                if (isJuliaExplorerActive && parsedC == null) {
                    isJuliaExplorerActive = false
                }
                juliaModeBar.visibility = if (isJuliaExplorerActive) View.VISIBLE else View.GONE
                if (isJuliaExplorerActive && parsedC != null) {
                    if (resetJuliaSilhouette || syncJuliaCFromSource) {
                        surfaceView.setJuliaExplorer(
                            enabled = true,
                            initialCX = parsedC.first,
                            initialCY = parsedC.second,
                            resetSilhouette = resetJuliaSilhouette,
                            resetJuliaViewport = resetJuliaSilhouette,
                        )
                    }
                    surfaceView.setJuliaExplorerMode(currentJuliaExplorerMode)
                } else {
                    surfaceView.setJuliaExplorer(enabled = false)
                }
                surfaceView.executeProgram(result.program, resetCamera = resetCamera)
            }
            is CompileResult.Failure -> {
                setEditorVisible(true)
                showError(result.diagnostics.joinToString("\n") { it.format() })
            }
        }
    }

    private fun parseJuliaCallC(source: String): Pair<Double, Double>? {
        for (line in source.lines()) {
            val codePart = line.substringBefore('#')
            val match = juliaCallRegex.matchEntire(codePart) ?: continue
            val x = match.groupValues[2].toDoubleOrNull() ?: continue
            val y = match.groupValues[3].toDoubleOrNull() ?: continue
            return x to y
        }
        return null
    }

    private fun syncJuliaCoordinateToEditor(cx: Double, cy: Double) {
        val current = codeEditor.text.toString()
        val decimals = when {
            lastMandelSpanY < 1e-7 -> 9
            lastMandelSpanY < 1e-4 -> 7
            else -> 4
        }
        val cxStr = String.format(Locale.US, "%.${decimals}f", cx)
        val cyStr = String.format(Locale.US, "%.${decimals}f", cy)
        val lines = current.lines().toMutableList()
        var changed = false
        for (idx in lines.indices) {
            val line = lines[idx]
            val hashIdx = line.indexOf('#')
            val codePart = if (hashIdx >= 0) line.substring(0, hashIdx) else line
            val commentPart = if (hashIdx >= 0) line.substring(hashIdx) else ""
            if (juliaCallRegex.matches(codePart)) {
                lines[idx] = juliaCallRegex.replace(codePart, "$1$cxStr, $cyStr$4") + commentPart
                changed = true
                break
            }
        }
        if (changed) {
            codeEditor.setText(lines.joinToString("\n"))
        }
    }

    private var activePrecisionLabel: String = "FP32"

    private fun updateHud(stats: GpuStats) {
        activePrecisionLabel = stats.precisionMode.label
        if (stats.isJuliaExplorer) {
            if (stats.juliaExplorerMode == JuliaExplorerMode.PICK_MANDELBROT) {
                lastMandelSpanY = stats.spanY
            }
            val decimals = when {
                lastMandelSpanY < 1e-7 -> 8
                lastMandelSpanY < 1e-4 -> 6
                else -> 4
            }
            val cFmt = "%.${decimals}f"
            val cxStr = String.format(Locale.US, cFmt, stats.juliaCX)
            val cyStr = String.format(Locale.US, cFmt, stats.juliaCY)
            val tag = if (stats.juliaExplorerMode == JuliaExplorerMode.ZOOM_JULIA) "Julia" else "Pick"
            val line2 = if (decimals <= 4) {
                String.format(Locale.US, "%s c=(%s, %s) • %.1fms/f", tag, cxStr, cyStr, stats.frameTimeMs)
            } else {
                "$tag c=($cxStr, $cyStr)"
            }
            gpuHudText.text = String.format(
                Locale.US,
                "%s • %s • %s\n%s",
                stats.gpuRenderer.take(18),
                stats.precisionMode.label,
                formatZoom(stats.zoomMultiplier),
                line2,
            )
            return
        }
        val flCompileMs = (lastCompiled?.compileTimeMicros ?: 0L) / 1000f
        gpuHudText.text = String.format(
            Locale.US,
            "%s • %s\nFloop %.1fms • %.1fms/f • %s",
            stats.gpuRenderer.take(24),
            stats.precisionMode.label,
            flCompileMs,
            stats.frameTimeMs,
            formatZoom(stats.zoomMultiplier),
        )
    }

    private fun formatZoom(zoom: Double): String {
        val z = zoom.coerceAtLeast(0.0)
        return when {
            z >= 1e12 -> "${(z / 1e12).toLong()}T×"
            z >= 1e9 -> "${(z / 1e9).toLong()}B×"
            z >= 1e6 -> "${(z / 1e6).toLong()}M×"
            z >= 1e3 -> "${(z / 1e3).toLong()}K×"
            else -> "${z.toLong()}×"
        }
    }

    private fun showError(message: String) {
        errorBanner.text = message
        errorBanner.visibility = View.VISIBLE
    }

    private fun hideError() {
        errorBanner.text = ""
        errorBanner.visibility = View.GONE
    }

    private fun showGlslInspector() {
        val compiled = lastCompiled
        val shader = when {
            compiled == null -> "// Compile a Floop program first."
            isJuliaExplorerActive -> {
                val pass1 = if (currentJuliaExplorerMode == JuliaExplorerMode.ZOOM_JULIA && activePrecisionLabel == "DF64") {
                    JuliaExplorerShaders.buildJuliaDf64FragmentShader(
                        compiled.palette,
                        compiled.maxIterations,
                    )
                } else {
                    JuliaExplorerShaders.buildJuliaFragmentShader(
                        compiled.palette,
                        compiled.maxIterations,
                    )
                }
                val pass2 = if (activePrecisionLabel == "DF64" && currentJuliaExplorerMode == JuliaExplorerMode.PICK_MANDELBROT) {
                    JuliaExplorerShaders.buildMandelbrotSilhouetteDf64Shader()
                } else {
                    JuliaExplorerShaders.buildMandelbrotSilhouetteFp32Shader()
                }
                "// === PASS 1: Julia Set ($activePrecisionLabel) ===\n$pass1\n// === PASS 2: Mandelbrot Silhouette ===\n$pass2"
            }
            activePrecisionLabel == "DF64" -> compiled.fragmentShaderDf64
            else -> compiled.fragmentShader
        }
        showMonospaceDialog("Compiled OpenGL ES 3.00 GPU Shader ($activePrecisionLabel)", shader)
    }

    private fun showLanguageDocs() {
        val stdlibNames = FloopStdlib.functions.values.joinToString("\n") { fn ->
            val params = fn.params.joinToString(", ") { p ->
                if (p.defaultValue != null) "${p.name}=…" else p.name
            }
            "  ${fn.name}($params)"
        }
        val docs = """
            FLOOP — Generalized GPU Fractal Language

            BUILT-IN FRACTAL STDLIB FUNCTIONS:
            $stdlibNames

            DEFINE YOUR OWN FUNCTIONS:
              fn my_fractal(depth = 6) {
                  rotate t * 10
                  mirror xy
                  koch_fold(depth)
                  draw segment 1.0
              }
              fn poly(w, c) = w^3 + c

            CORE COMMANDS:
              view cx cy span     Camera center & vertical span
              repeat N { ... }    Bounded GPU loop (1..2048)
              if cond { ... }     Conditional branch
              mirror x|y|xy       Axis symmetry fold
              fold deg            Half-plane reflection (KIFS)
              scale k             Scale z & track SDF scale s
              rotate deg          2D rotation
              escape cond         Bailout / domain carve
              draw segment|disk|box <size>  Anti-aliased SDF
              draw solid          Fill surviving set
              color expr          Custom scalar palette lookup
              palette name        inferno, ocean, fire, ice, neon,
                                  gold, plasma, sunset, mono

            GESTURES:
              Tap: hide/show HUD • Drag: pan • Pinch: zoom
              Julia preset: touch/drag c • pinch: zoom silhouette
              Double-tap: reset camera
        """.trimIndent()
        showMonospaceDialog("Floop Language & Stdlib", docs)
    }

    private fun showMonospaceDialog(title: String, body: String) {
        val tv = TextView(this).apply {
            text = body
            typeface = Typeface.MONOSPACE
            textSize = 11.5f
            setTextIsSelectable(true)
            setPadding(36, 28, 36, 28)
            setTextColor(ContextCompat.getColor(context, R.color.floop_text_primary))
            setBackgroundColor(ContextCompat.getColor(context, R.color.floop_editor_bg))
        }
        val scroll = ScrollView(this).apply { addView(tv) }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(scroll)
            .setPositiveButton("Close", null)
            .show()
    }
}
