package com.ribetti.floop.lang

enum class FloopType {
    SCALAR,
    COMPLEX,
    BOOL,
}

enum class MirrorAxis {
    X,
    Y,
    XY,
}

enum class DrawKind {
    SEGMENT,
    DISK,
    BOX,
    SOLID,
}

enum class PaletteKind(val id: String, val displayName: String) {
    INFERNO("inferno", "Inferno"),
    FIRE("fire", "Fire"),
    NEON("neon", "Neon"),
    GOLD("gold", "Gold"),
    PLASMA("plasma", "Plasma"),
    SUNSET("sunset", "Sunset"),
    OCEAN("ocean", "Ocean"),
    ICE("ice", "Ice"),
    MONO("mono", "Mono");

    companion object {
        fun fromId(id: String): PaletteKind? = entries.firstOrNull { it.id.equals(id, ignoreCase = true) }
    }
}

data class ViewConfig(
    val centerX: Double = 0.0,
    val centerY: Double = 0.0,
    val spanY: Double = 2.6,
)

data class Program(
    val statements: List<Stmt>,
)

data class FnParam(
    val name: String,
    val defaultValue: Expr?,
    val span: SourceSpan,
)

sealed interface Stmt {
    val span: SourceSpan

    data class View(
        val centerX: Double,
        val centerY: Double,
        val spanY: Double,
        override val span: SourceSpan,
        val fromFunction: Boolean = false,
    ) : Stmt

    data class Assign(
        val name: String,
        val value: Expr,
        override val span: SourceSpan,
    ) : Stmt

    data class FnDecl(
        val name: String,
        val params: List<FnParam>,
        val body: List<Stmt>,
        override val span: SourceSpan,
    ) : Stmt

    data class Return(
        val value: Expr?,
        override val span: SourceSpan,
    ) : Stmt

    data class CallStmt(
        val name: String,
        val args: List<Expr>,
        override val span: SourceSpan,
    ) : Stmt

    data class Repeat(
        val count: Int,
        val body: List<Stmt>,
        override val span: SourceSpan,
        val countExpr: Expr? = null,
    ) : Stmt

    data class If(
        val condition: Expr,
        val thenBranch: List<Stmt>,
        val elseBranch: List<Stmt>?,
        override val span: SourceSpan,
    ) : Stmt

    data class Mirror(
        val axis: MirrorAxis,
        override val span: SourceSpan,
    ) : Stmt

    data class Fold(
        val angleDegrees: Expr,
        override val span: SourceSpan,
    ) : Stmt

    data class Scale(
        val factor: Expr,
        override val span: SourceSpan,
    ) : Stmt

    data class Rotate(
        val angleDegrees: Expr,
        override val span: SourceSpan,
    ) : Stmt

    data class Escape(
        val condition: Expr,
        override val span: SourceSpan,
    ) : Stmt

    data class Draw(
        val kind: DrawKind,
        val size: Expr?,
        override val span: SourceSpan,
    ) : Stmt

    data class Color(
        val expression: Expr,
        override val span: SourceSpan,
    ) : Stmt

    data class Palette(
        val palette: PaletteKind,
        override val span: SourceSpan,
        val fromFunction: Boolean = false,
    ) : Stmt
}

enum class BinaryOp(val symbol: String) {
    ADD("+"),
    SUB("-"),
    MUL("*"),
    DIV("/"),
    POW("^"),
    EQ("=="),
    NEQ("!="),
    LT("<"),
    LTE("<="),
    GT(">"),
    GTE(">="),
    AND("&&"),
    OR("||"),
}

enum class UnaryOp(val symbol: String) {
    NEG("-"),
    NOT("!"),
}

sealed interface Expr {
    val span: SourceSpan

    data class NumberLiteral(
        val value: Double,
        override val span: SourceSpan,
    ) : Expr

    data class BoolLiteral(
        val value: Boolean,
        override val span: SourceSpan,
    ) : Expr

    data class ComplexLiteral(
        val real: Expr,
        val imag: Expr,
        override val span: SourceSpan,
    ) : Expr

    data class Var(
        val name: String,
        override val span: SourceSpan,
    ) : Expr

    data class Member(
        val target: Expr,
        val property: String,
        override val span: SourceSpan,
    ) : Expr

    data class Magnitude(
        val expr: Expr,
        override val span: SourceSpan,
    ) : Expr

    data class Unary(
        val op: UnaryOp,
        val operand: Expr,
        override val span: SourceSpan,
    ) : Expr

    data class Binary(
        val left: Expr,
        val op: BinaryOp,
        val right: Expr,
        override val span: SourceSpan,
    ) : Expr

    data class Call(
        val name: String,
        val args: List<Expr>,
        override val span: SourceSpan,
    ) : Expr
}
