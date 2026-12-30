package com.ribetti.floop.lang

import com.ribetti.floop.gpu.JuliaExplorerShaders
import com.ribetti.floop.gpu.PrecisionMode
import com.ribetti.floop.gpu.PrecisionPolicy
import com.ribetti.floop.presets.FractalPresets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FloopCompilerTest {

    @Test
    fun allBuiltInPresetsCompileToValidGlsl300Es() {
        for (preset in FractalPresets.all) {
            val result = FloopCompiler.compile(preset.source)
            assertTrue(
                "Preset '${preset.id}' failed to compile: $result",
                result is CompileResult.Success,
            )
            val compiled = (result as CompileResult.Success).program
            assertTrue(
                "Preset '${preset.id}' shader must start with #version 300 es",
                compiled.fragmentShader.startsWith("#version 300 es\n"),
            )
            assertTrue(
                "Preset '${preset.id}' shader must declare fragColor output",
                compiled.fragmentShader.contains("out vec4 fragColor;"),
            )
            assertEquals(
                "Preset '${preset.id}' shader has unbalanced braces",
                compiled.fragmentShader.count { it == '{' },
                compiled.fragmentShader.count { it == '}' },
            )
            assertEquals(
                "Preset '${preset.id}' shader has unbalanced parens",
                compiled.fragmentShader.count { it == '(' },
                compiled.fragmentShader.count { it == ')' },
            )
            assertTrue(
                "Preset '${preset.id}' df64 shader must start with #version 300 es",
                compiled.fragmentShaderDf64.startsWith("#version 300 es\n"),
            )
            assertTrue(
                "Preset '${preset.id}' df64 shader must declare u_one anti-folding uniform",
                compiled.fragmentShaderDf64.contains("uniform float u_one;"),
            )
            assertEquals(
                "Preset '${preset.id}' df64 shader has unbalanced braces",
                compiled.fragmentShaderDf64.count { it == '{' },
                compiled.fragmentShaderDf64.count { it == '}' },
            )
            assertEquals(
                "Preset '${preset.id}' df64 shader has unbalanced parens",
                compiled.fragmentShaderDf64.count { it == '(' },
                compiled.fragmentShaderDf64.count { it == ')' },
            )
        }
    }

    @Test
    fun magnitudePipesAndLogicalOrParseUnambiguously() {
        val src = """
            escape |p.x| > 0.5 || |p.y| > 0.5
            draw solid
        """.trimIndent()
        val result = FloopCompiler.compile(src)
        assertTrue("Expected success, got $result", result is CompileResult.Success)
        val shader = (result as CompileResult.Success).program.fragmentShader
        assertTrue(shader.contains("(abs((p).x)) > (0.5)"))
        assertTrue(shader.contains("||"))
        assertTrue(shader.contains("(abs((p).y)) > (0.5)"))
    }

    @Test
    fun viewCommandParsesNegativeCoordinates() {
        val src = """
            view -0.45 -0.5 3.2
            z = (0, 0)
            repeat 32 {
                z = z^2 + p
                escape |z| > 2
            }
        """.trimIndent()
        val compiled = (FloopCompiler.compile(src) as CompileResult.Success).program
        assertEquals(-0.45, compiled.viewConfig.centerX, 1e-9)
        assertEquals(-0.5, compiled.viewConfig.centerY, 1e-9)
        assertEquals(3.2, compiled.viewConfig.spanY, 1e-9)
    }

    @Test
    fun liveTimeUniformDetectionWorks() {
        val staticCompiled = (FloopCompiler.compile(FractalPresets.byId("mandelbrot").source) as CompileResult.Success).program
        assertFalse(staticCompiled.usesTime)

        val liveCompiled = (FloopCompiler.compile(FractalPresets.byId("julia_live").source) as CompileResult.Success).program
        assertTrue(liveCompiled.usesTime)
        assertTrue(liveCompiled.fragmentShader.contains("u_time"))
    }

    @Test
    fun complexPowerOptimizationUsesCmul() {
        val src = """
            z = (0, 0)
            repeat 16 {
                z = z^2 + p
                escape |z| > 2
            }
        """.trimIndent()
        val shader = (FloopCompiler.compile(src) as CompileResult.Success).program.fragmentShader
        assertTrue("z^2 should compile to _cmul(z, z)", shader.contains("_cmul(z, z)"))
    }

    @Test
    fun oneLinerWithSemicolonsCompiles() {
        val src = "z = (0, 0); repeat 64 { z = z * z + p; escape |z| > 2 }; palette ocean"
        val result = FloopCompiler.compile(src)
        assertTrue(result is CompileResult.Success)
        assertEquals(PaletteKind.OCEAN, (result as CompileResult.Success).program.palette)
    }

    @Test
    fun rejectsAssignmentToReadOnlyBuiltIn() {
        val src = "p = (1, 2)"
        val result = FloopCompiler.compile(src)
        assertTrue(result is CompileResult.Failure)
        val diag = (result as CompileResult.Failure).diagnostics.first()
        assertEquals(FloopDiagnostic.Phase.TYPE_CHECK, diag.phase)
        assertTrue(diag.message.contains("read-only"))
    }

    @Test
    fun rejectsUndefinedVariableWithLineAndColumn() {
        val src = """
            z = (0, 0)
            z = z + unknownVar
        """.trimIndent()
        val result = FloopCompiler.compile(src)
        assertTrue(result is CompileResult.Failure)
        val diag = (result as CompileResult.Failure).diagnostics.first()
        assertEquals(2, diag.span.line)
        assertTrue(diag.message.contains("unknownVar"))
    }

    @Test
    fun rejectsNonBooleanEscapeCondition() {
        val src = "escape z.x + 1"
        val result = FloopCompiler.compile(src)
        assertTrue(result is CompileResult.Failure)
        val diag = (result as CompileResult.Failure).diagnostics.first()
        assertEquals(FloopDiagnostic.Phase.TYPE_CHECK, diag.phase)
    }

    @Test
    fun rejectsExcessiveRepeatCount() {
        val src = "repeat 50000 { z = z + p }"
        val result = FloopCompiler.compile(src)
        assertTrue(result is CompileResult.Failure)
        assertEquals(FloopDiagnostic.Phase.PARSER, (result as CompileResult.Failure).diagnostics.first().phase)
    }

    @Test
    fun rejectsUnknownPaletteName() {
        val src = "palette rainbow_unicorn"
        val result = FloopCompiler.compile(src)
        assertTrue(result is CompileResult.Failure)
        assertTrue((result as CompileResult.Failure).diagnostics.first().message.contains("Unknown palette"))
    }

    @Test
    fun supportsRotateIfElseAndScalarComplexPromotion() {
        val src = """
            z = p
            repeat 8 {
                if z.x > 0 {
                    rotate 45
                    z = z - 1
                } else {
                    rotate -45
                    z = 1 - z
                }
                scale 1.5
            }
            draw box 0.4
            palette mono
        """.trimIndent()
        val result = FloopCompiler.compile(src)
        assertTrue("Expected success, got $result", result is CompileResult.Success)
        val shader = (result as CompileResult.Success).program.fragmentShader
        assertTrue(shader.contains("_rot(z,"))
        assertTrue(shader.contains("_sdBox(z,"))
        assertTrue(shader.contains("else {"))
    }

    @Test
    fun promotesScalarWhenReassigningUserComplexVariable() {
        val src = """
            c = (1, 2)
            c = 0
            z = z + c
        """.trimIndent()
        val compiled = (FloopCompiler.compile(src) as CompileResult.Success).program
        assertTrue(compiled.fragmentShader.contains("vec2 v_c = vec2(1.0, 2.0);"))
        assertTrue(compiled.fragmentShader.contains("v_c = vec2(0.0, 0.0);"))
    }

    @Test
    fun parserRecoversCleanlyFromStrayClosingBrace() {
        val src = "}\nz = (0, 0)\n}"
        val result = FloopCompiler.compile(src)
        assertTrue(result is CompileResult.Failure)
        assertTrue((result as CompileResult.Failure).diagnostics.isNotEmpty())
    }

    @Test
    fun stdlibZeroArgFractalCallsCompileCleanly() {
        val calls = listOf(
            "mandelbrot()",
            "multibrot()",
            "julia()",
            "burning_ship()",
            "tricorn()",
            "celtic()",
            "newton()",
            "phoenix()",
            "koch()",
            "koch_snowflake()",
            "koch_antisnowflake()",
            "sierpinski()",
            "apollonian()",
            "cantor()",
            "cantor_dust()",
            "carpet()",
            "vicsek()",
        )
        for (call in calls) {
            val result = FloopCompiler.compile(call)
            assertTrue("Stdlib call '$call' failed: $result", result is CompileResult.Success)
        }
    }

    @Test
    fun userDefinedFunctionsWithDefaultsAndExpressionReturnWork() {
        val src = """
            fn f(w, c = (-0.4, 0.6)) = w^2 + c
            fn my_julia(iter = 64) {
                repeat iter {
                    z = f(z)
                    escape |z| > 2
                }
            }
            my_julia(48)
            palette neon
        """.trimIndent()
        val compiled = (FloopCompiler.compile(src) as CompileResult.Success).program
        assertEquals(48, compiled.maxIterations)
        assertEquals(PaletteKind.NEON, compiled.palette)
        assertTrue(compiled.fragmentShader.contains("_cmul(z, z)"))
    }

    @Test
    fun userViewAndPaletteOverrideStdlibDefaultsInEitherOrder() {
        val before = (FloopCompiler.compile("view 0.2 0.3 0.5\npalette fire\nkoch_snowflake()") as CompileResult.Success).program
        assertEquals(0.2, before.viewConfig.centerX, 1e-9)
        assertEquals(0.3, before.viewConfig.centerY, 1e-9)
        assertEquals(0.5, before.viewConfig.spanY, 1e-9)
        assertEquals(PaletteKind.FIRE, before.palette)

        val after = (FloopCompiler.compile("koch_snowflake()\nview -0.1 0.4 0.8\npalette gold") as CompileResult.Success).program
        assertEquals(-0.1, after.viewConfig.centerX, 1e-9)
        assertEquals(0.4, after.viewConfig.centerY, 1e-9)
        assertEquals(0.8, after.viewConfig.spanY, 1e-9)
        assertEquals(PaletteKind.GOLD, after.palette)
    }

    @Test
    fun detectsInfiniteFunctionRecursion() {
        val src = """
            fn a() { b() }
            fn b() { a() }
            a()
        """.trimIndent()
        val result = FloopCompiler.compile(src)
        assertTrue(result is CompileResult.Failure)
        assertTrue((result as CompileResult.Failure).diagnostics.first().message.contains("recursion"))
    }

    @Test
    fun doubleSplitPreserves48BitPrecision() {
        val target = -0.7436438870371587
        val (hi, lo) = Df64GlslCompiler.splitDouble(target)
        val reconstructed = hi.toDouble() + lo.toDouble()
        assertEquals(target, reconstructed, 1e-14)
    }

    @Test
    fun hybridPrecisionSwitchesBothInAndOutAcrossThresholdWithHysteresis() {
        // Normal zoom stays FP32
        assertEquals(PrecisionMode.FP32, PrecisionPolicy.select(PrecisionMode.FP32, 1.0))
        // Hysteresis zone stays FP32 while zooming in
        assertEquals(PrecisionMode.FP32, PrecisionPolicy.select(PrecisionMode.FP32, 2.0e-4))
        // Crossing below ENTER_DF64_SPAN switches FP32 -> DF64
        assertEquals(PrecisionMode.DF64, PrecisionPolicy.select(PrecisionMode.FP32, 1.0e-4))
        // Deep zoom stays DF64
        assertEquals(PrecisionMode.DF64, PrecisionPolicy.select(PrecisionMode.DF64, 1.0e-10))
        // Hysteresis zone stays DF64 while zooming out
        assertEquals(PrecisionMode.DF64, PrecisionPolicy.select(PrecisionMode.DF64, 2.0e-4))
        // Crossing above EXIT_DF64_SPAN switches DF64 -> FP32
        assertEquals(PrecisionMode.FP32, PrecisionPolicy.select(PrecisionMode.DF64, 3.0e-4))
    }

    @Test
    fun deepViewPreservesFull64BitDoubleCoordinates() {
        val deepSource = """
            view -0.74364388703715 0.13182590420533 0.000025
            mandelbrot(384)
            palette inferno
        """.trimIndent()
        val compiled = (FloopCompiler.compile(deepSource) as CompileResult.Success).program
        assertEquals(-0.74364388703715, compiled.viewConfig.centerX, 1e-14)
        assertEquals(0.13182590420533, compiled.viewConfig.centerY, 1e-14)
        assertEquals(0.000025, compiled.viewConfig.spanY, 1e-14)
    }

    @Test
    fun juliaExplorerShadersAreValidGlsl300Es() {
        for (palette in PaletteKind.entries) {
            val juliaShader = JuliaExplorerShaders.buildJuliaFragmentShader(palette, FloopStdlib.DEFAULT_ITERATIONS)
            assertTrue(juliaShader.startsWith("#version 300 es\n"))
            assertTrue(juliaShader.contains("uniform vec2 u_juliaC;"))
            assertTrue(juliaShader.contains("out vec4 fragColor;"))
            assertEquals(juliaShader.count { it == '{' }, juliaShader.count { it == '}' })
            assertEquals(juliaShader.count { it == '(' }, juliaShader.count { it == ')' })

            val juliaDf64Shader = JuliaExplorerShaders.buildJuliaDf64FragmentShader(palette, FloopStdlib.DEFAULT_ITERATIONS)
            assertTrue(juliaDf64Shader.startsWith("#version 300 es\n"))
            assertTrue(juliaDf64Shader.contains("uniform float u_one;"))
            assertTrue(juliaDf64Shader.contains("uniform vec2 u_juliaCX;"))
            assertTrue(juliaDf64Shader.contains("uniform vec2 u_juliaCY;"))
            assertTrue(juliaDf64Shader.contains("out vec4 fragColor;"))
            assertEquals(juliaDf64Shader.count { it == '{' }, juliaDf64Shader.count { it == '}' })
            assertEquals(juliaDf64Shader.count { it == '(' }, juliaDf64Shader.count { it == ')' })
        }

        val fp32Silhouette = JuliaExplorerShaders.buildMandelbrotSilhouetteFp32Shader()
        assertTrue(fp32Silhouette.startsWith("#version 300 es\n"))
        assertTrue(fp32Silhouette.contains("uniform vec2 u_juliaC;"))
        assertTrue(fp32Silhouette.contains("out vec4 fragColor;"))
        assertEquals(fp32Silhouette.count { it == '{' }, fp32Silhouette.count { it == '}' })
        assertEquals(fp32Silhouette.count { it == '(' }, fp32Silhouette.count { it == ')' })

        val df64Silhouette = JuliaExplorerShaders.buildMandelbrotSilhouetteDf64Shader()
        assertTrue(df64Silhouette.startsWith("#version 300 es\n"))
        assertTrue(df64Silhouette.contains("uniform float u_one;"))
        assertTrue(df64Silhouette.contains("uniform vec2 u_juliaCX;"))
        assertTrue(df64Silhouette.contains("uniform vec2 u_juliaCY;"))
        assertTrue(df64Silhouette.contains("out vec4 fragColor;"))
        assertEquals(df64Silhouette.count { it == '{' }, df64Silhouette.count { it == '}' })
        assertEquals(df64Silhouette.count { it == '(' }, df64Silhouette.count { it == ')' })
    }
}
