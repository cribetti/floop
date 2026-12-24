package com.ribetti.floop.lang

data class CompiledProgram(
    val source: String,
    val vertexShader: String,
    val fragmentShader: String,
    val fragmentShaderDf64: String,
    val viewConfig: ViewConfig,
    val palette: PaletteKind,
    val maxIterations: Int,
    val hasDraw: Boolean,
    val usesTime: Boolean,
    val compileTimeMicros: Long,
    val checked: CheckedProgram,
)

sealed interface CompileResult {
    data class Success(val program: CompiledProgram) : CompileResult
    data class Failure(val diagnostics: List<FloopDiagnostic>) : CompileResult
}

/**
 * End-to-end Floop compiler pipeline:
 * Source -> Lexer -> Parser -> FunctionExpander (with FloopStdlib) -> TypeChecker ->
 * Dual OpenGL ES 3.00 GLSL Codegen (native fp32 + emulated 48-bit df64).
 */
object FloopCompiler {
    fun compile(source: String): CompileResult {
        val startNs = System.nanoTime()

        val (tokens, lexErrors) = Lexer(source).tokenize()
        if (lexErrors.isNotEmpty()) {
            return CompileResult.Failure(lexErrors)
        }

        val (parsedProgram, parseErrors) = Parser(tokens).parse()
        if (parseErrors.isNotEmpty()) {
            return CompileResult.Failure(parseErrors)
        }

        val (expandedProgram, expandErrors) = FunctionExpander(FloopStdlib.functions).expand(parsedProgram)
        if (expandErrors.isNotEmpty()) {
            return CompileResult.Failure(expandErrors)
        }

        val (checked, typeErrors) = TypeChecker().check(expandedProgram)
        if (typeErrors.isNotEmpty()) {
            return CompileResult.Failure(typeErrors)
        }

        val fragmentShader = GlslCompiler().compileFragmentShader(checked)
        val fragmentShaderDf64 = Df64GlslCompiler().compileFragmentShader(checked)
        val elapsedMicros = (System.nanoTime() - startNs) / 1_000L

        return CompileResult.Success(
            CompiledProgram(
                source = source,
                vertexShader = GlslCompiler.FULLSCREEN_VERTEX_SHADER,
                fragmentShader = fragmentShader,
                fragmentShaderDf64 = fragmentShaderDf64,
                viewConfig = checked.viewConfig,
                palette = checked.palette,
                maxIterations = checked.maxRepeatCount,
                hasDraw = checked.hasDraw,
                usesTime = checked.usesTime,
                compileTimeMicros = elapsedMicros,
                checked = checked,
            )
        )
    }
}
