package com.ribetti.floop.lang

/**
 * Location span in Floop source code (1-based line and column).
 */
data class SourceSpan(
    val line: Int,
    val column: Int,
    val length: Int = 1,
) {
    override fun toString(): String = "$line:$column"
}

/**
 * Structured compile error produced by the Floop lexer, parser, type checker, or GPU compiler.
 */
data class FloopDiagnostic(
    val phase: Phase,
    val message: String,
    val span: SourceSpan,
) {
    enum class Phase { LEXER, PARSER, TYPE_CHECK, CODEGEN, GPU }

    fun format(): String = "[${phase.name} $span] $message"
}

class FloopCompileException(
    val diagnostics: List<FloopDiagnostic>,
) : RuntimeException(diagnostics.joinToString("\n") { it.format() }) {
    constructor(diagnostic: FloopDiagnostic) : this(listOf(diagnostic))
}
