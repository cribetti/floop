package com.ribetti.floop.lang

import java.util.IdentityHashMap

data class CheckedProgram(
    val program: Program,
    val exprTypes: IdentityHashMap<Expr, FloopType>,
    val declarations: IdentityHashMap<Stmt.Assign, Boolean>,
    val assignTargetTypes: IdentityHashMap<Stmt.Assign, FloopType>,
    val viewConfig: ViewConfig,
    val palette: PaletteKind,
    val maxRepeatCount: Int,
    val hasDraw: Boolean,
    val hasColor: Boolean,
    val hasEscape: Boolean,
    val usesTime: Boolean,
)

class TypeChecker {
    private val errors = mutableListOf<FloopDiagnostic>()
    private val exprTypes = IdentityHashMap<Expr, FloopType>()
    private val declarations = IdentityHashMap<Stmt.Assign, Boolean>()
    private val assignTargetTypes = IdentityHashMap<Stmt.Assign, FloopType>()

    private var viewConfig = ViewConfig()
    private var hasExplicitView = false
    private var palette = PaletteKind.INFERNO
    private var hasExplicitPalette = false
    private var maxRepeatCount = 1
    private var hasDraw = false
    private var hasColor = false
    private var hasEscape = false
    private var usesTime = false

    private val scopes = ArrayDeque<MutableMap<String, VarInfo>>()

    private data class VarInfo(
        val type: FloopType,
        val mutable: Boolean,
        val builtIn: Boolean = false,
    )

    fun check(program: Program): Pair<CheckedProgram, List<FloopDiagnostic>> {
        scopes.clear()
        val rootScope = mutableMapOf(
            "p" to VarInfo(FloopType.COMPLEX, mutable = false, builtIn = true),
            "z" to VarInfo(FloopType.COMPLEX, mutable = true, builtIn = true),
            "s" to VarInfo(FloopType.SCALAR, mutable = true, builtIn = true),
            "i" to VarInfo(FloopType.SCALAR, mutable = false, builtIn = true),
            "t" to VarInfo(FloopType.SCALAR, mutable = false, builtIn = true),
            "pi" to VarInfo(FloopType.SCALAR, mutable = false, builtIn = true),
            "tau" to VarInfo(FloopType.SCALAR, mutable = false, builtIn = true),
        )
        scopes.addLast(rootScope)

        for (stmt in program.statements) {
            checkStmt(stmt, inLoop = false)
        }

        val checked = CheckedProgram(
            program = program,
            exprTypes = exprTypes,
            declarations = declarations,
            assignTargetTypes = assignTargetTypes,
            viewConfig = viewConfig,
            palette = palette,
            maxRepeatCount = maxRepeatCount,
            hasDraw = hasDraw,
            hasColor = hasColor,
            hasEscape = hasEscape,
            usesTime = usesTime,
        )
        return checked to errors
    }

    private fun checkStmt(stmt: Stmt, inLoop: Boolean) {
        when (stmt) {
            is Stmt.View -> {
                if (stmt.spanY <= 0.0 || !stmt.spanY.isFinite()) {
                    error(stmt.span, "View vertical span must be a positive finite number")
                } else if (!stmt.fromFunction || !hasExplicitView) {
                    viewConfig = ViewConfig(
                        centerX = stmt.centerX,
                        centerY = stmt.centerY,
                        spanY = stmt.spanY,
                    )
                    if (!stmt.fromFunction) hasExplicitView = true
                }
            }
            is Stmt.FnDecl, is Stmt.Return, is Stmt.CallStmt -> Unit
            is Stmt.Assign -> {
                val rhsType = checkExpr(stmt.value)
                val existing = lookupVar(stmt.name)
                if (existing != null) {
                    if (!existing.mutable) {
                        error(stmt.span, "Cannot assign to read-only built-in '${stmt.name}'")
                    } else if (existing.type != rhsType && !(existing.type == FloopType.COMPLEX && rhsType == FloopType.SCALAR)) {
                        error(
                            stmt.span,
                            "Cannot assign $rhsType to '${stmt.name}' of type ${existing.type}"
                        )
                    }
                    declarations[stmt] = false
                    assignTargetTypes[stmt] = existing.type
                } else {
                    scopes.last()[stmt.name] = VarInfo(rhsType, mutable = true, builtIn = false)
                    declarations[stmt] = true
                    assignTargetTypes[stmt] = rhsType
                }
            }
            is Stmt.Repeat -> {
                if (stmt.count > maxRepeatCount) {
                    maxRepeatCount = stmt.count
                }
                scopes.addLast(mutableMapOf())
                for (inner in stmt.body) {
                    checkStmt(inner, inLoop = true)
                }
                scopes.removeLast()
            }
            is Stmt.If -> {
                val condType = checkExpr(stmt.condition)
                if (condType != FloopType.BOOL) {
                    error(stmt.condition.span, "'if' condition must be a boolean expression, got $condType")
                }
                scopes.addLast(mutableMapOf())
                for (inner in stmt.thenBranch) {
                    checkStmt(inner, inLoop)
                }
                scopes.removeLast()
                if (stmt.elseBranch != null) {
                    scopes.addLast(mutableMapOf())
                    for (inner in stmt.elseBranch) {
                        checkStmt(inner, inLoop)
                    }
                    scopes.removeLast()
                }
            }
            is Stmt.Mirror -> Unit
            is Stmt.Fold -> {
                val angleType = checkExpr(stmt.angleDegrees)
                if (angleType != FloopType.SCALAR) {
                    error(stmt.angleDegrees.span, "'fold' angle must be a scalar in degrees, got $angleType")
                }
            }
            is Stmt.Scale -> {
                val factorType = checkExpr(stmt.factor)
                if (factorType != FloopType.SCALAR) {
                    error(stmt.factor.span, "'scale' factor must be a scalar, got $factorType")
                }
            }
            is Stmt.Rotate -> {
                val angleType = checkExpr(stmt.angleDegrees)
                if (angleType != FloopType.SCALAR) {
                    error(stmt.angleDegrees.span, "'rotate' angle must be a scalar in degrees, got $angleType")
                }
            }
            is Stmt.Escape -> {
                hasEscape = true
                val condType = checkExpr(stmt.condition)
                if (condType != FloopType.BOOL) {
                    error(stmt.condition.span, "'escape' condition must be a boolean expression, got $condType")
                }
            }
            is Stmt.Draw -> {
                hasDraw = true
                if (stmt.size != null) {
                    val sizeType = checkExpr(stmt.size)
                    if (sizeType != FloopType.SCALAR) {
                        error(stmt.size.span, "'draw ${stmt.kind.name.lowercase()}' size must be a scalar, got $sizeType")
                    }
                }
            }
            is Stmt.Color -> {
                hasColor = true
                val exprType = checkExpr(stmt.expression)
                if (exprType != FloopType.SCALAR) {
                    error(stmt.expression.span, "'color' expression must be a scalar palette index, got $exprType")
                }
            }
            is Stmt.Palette -> {
                if (!stmt.fromFunction || !hasExplicitPalette) {
                    palette = stmt.palette
                    if (!stmt.fromFunction) hasExplicitPalette = true
                }
            }
        }
    }

    private fun checkExpr(expr: Expr): FloopType {
        val type = when (expr) {
            is Expr.NumberLiteral -> FloopType.SCALAR
            is Expr.BoolLiteral -> FloopType.BOOL
            is Expr.ComplexLiteral -> {
                val rt = checkExpr(expr.real)
                val it = checkExpr(expr.imag)
                if (rt != FloopType.SCALAR) {
                    error(expr.real.span, "Complex real component must be SCALAR, got $rt")
                }
                if (it != FloopType.SCALAR) {
                    error(expr.imag.span, "Complex imaginary component must be SCALAR, got $it")
                }
                FloopType.COMPLEX
            }
            is Expr.Var -> {
                if (expr.name == "t") usesTime = true
                val info = lookupVar(expr.name)
                if (info == null) {
                    error(expr.span, "Undefined variable '${expr.name}'")
                    FloopType.SCALAR
                } else {
                    info.type
                }
            }
            is Expr.Member -> {
                val targetType = checkExpr(expr.target)
                if (targetType != FloopType.COMPLEX) {
                    error(expr.span, "Cannot access '.${expr.property}' on $targetType (expected COMPLEX)")
                } else if (expr.property !in VALID_COMPONENTS) {
                    error(expr.span, "Unknown component '.${expr.property}'. Expected .x, .y, .re, or .im")
                }
                FloopType.SCALAR
            }
            is Expr.Magnitude -> {
                val inner = checkExpr(expr.expr)
                if (inner == FloopType.BOOL) {
                    error(expr.span, "Cannot compute magnitude '|...|' of BOOL")
                }
                FloopType.SCALAR
            }
            is Expr.Unary -> {
                val inner = checkExpr(expr.operand)
                when (expr.op) {
                    UnaryOp.NEG -> {
                        if (inner == FloopType.BOOL) {
                            error(expr.span, "Cannot negate a BOOL expression")
                            FloopType.SCALAR
                        } else {
                            inner
                        }
                    }
                    UnaryOp.NOT -> {
                        if (inner != FloopType.BOOL) {
                            error(expr.span, "Logical '!' requires a BOOL operand, got $inner")
                        }
                        FloopType.BOOL
                    }
                }
            }
            is Expr.Binary -> checkBinary(expr)
            is Expr.Call -> checkCall(expr)
        }
        exprTypes[expr] = type
        return type
    }

    private fun checkBinary(expr: Expr.Binary): FloopType {
        val lt = checkExpr(expr.left)
        val rt = checkExpr(expr.right)
        return when (expr.op) {
            BinaryOp.ADD, BinaryOp.SUB, BinaryOp.MUL, BinaryOp.DIV -> {
                if (lt == FloopType.BOOL || rt == FloopType.BOOL) {
                    error(expr.span, "Operator '${expr.op.symbol}' cannot be applied to $lt and $rt")
                    FloopType.SCALAR
                } else if (lt == FloopType.COMPLEX || rt == FloopType.COMPLEX) {
                    FloopType.COMPLEX
                } else {
                    FloopType.SCALAR
                }
            }
            BinaryOp.POW -> {
                if (lt == FloopType.SCALAR && rt == FloopType.SCALAR) {
                    FloopType.SCALAR
                } else if (lt == FloopType.COMPLEX && rt == FloopType.SCALAR) {
                    FloopType.COMPLEX
                } else {
                    error(expr.span, "Operator '^' requires (SCALAR, SCALAR) or (COMPLEX, SCALAR), got ($lt, $rt)")
                    FloopType.SCALAR
                }
            }
            BinaryOp.LT, BinaryOp.LTE, BinaryOp.GT, BinaryOp.GTE -> {
                if (lt != FloopType.SCALAR || rt != FloopType.SCALAR) {
                    error(expr.span, "Comparison '${expr.op.symbol}' requires SCALAR operands, got ($lt, $rt)")
                }
                FloopType.BOOL
            }
            BinaryOp.EQ, BinaryOp.NEQ -> {
                if (lt != rt) {
                    error(expr.span, "Equality '${expr.op.symbol}' requires matching types, got ($lt, $rt)")
                }
                FloopType.BOOL
            }
            BinaryOp.AND, BinaryOp.OR -> {
                if (lt != FloopType.BOOL || rt != FloopType.BOOL) {
                    error(expr.span, "Logical '${expr.op.symbol}' requires BOOL operands, got ($lt, $rt)")
                }
                FloopType.BOOL
            }
        }
    }

    private fun checkCall(expr: Expr.Call): FloopType {
        val argTypes = expr.args.map { checkExpr(it) }
        return when (expr.name) {
            "abs", "length" -> {
                expectArity(expr, 1)
                if (argTypes.firstOrNull() == FloopType.BOOL) {
                    error(expr.span, "'${expr.name}' expects SCALAR or COMPLEX")
                }
                FloopType.SCALAR
            }
            "conj" -> {
                expectArity(expr, 1)
                if (argTypes.firstOrNull() != FloopType.COMPLEX) {
                    error(expr.span, "'conj' expects a COMPLEX argument")
                }
                FloopType.COMPLEX
            }
            "vec" -> {
                expectArity(expr, 2)
                expectAllScalar(expr, argTypes)
                FloopType.COMPLEX
            }
            "dot" -> {
                expectArity(expr, 2)
                if (argTypes.size == 2 && (argTypes[0] != FloopType.COMPLEX || argTypes[1] != FloopType.COMPLEX)) {
                    error(expr.span, "'dot' expects two COMPLEX arguments")
                }
                FloopType.SCALAR
            }
            "sin", "cos", "tan", "sqrt", "exp", "log", "floor", "ceil", "fract", "sign" -> {
                expectArity(expr, 1)
                expectAllScalar(expr, argTypes)
                FloopType.SCALAR
            }
            "min", "max", "pow", "mod" -> {
                expectArity(expr, 2)
                expectAllScalar(expr, argTypes)
                FloopType.SCALAR
            }
            "atan" -> {
                if (expr.args.size !in 1..2) {
                    error(expr.span, "'atan' expects 1 or 2 arguments, got ${expr.args.size}")
                }
                expectAllScalar(expr, argTypes)
                FloopType.SCALAR
            }
            "clamp", "mix", "smoothstep" -> {
                expectArity(expr, 3)
                expectAllScalar(expr, argTypes)
                FloopType.SCALAR
            }
            else -> {
                error(expr.span, "Unknown function '${expr.name}'")
                FloopType.SCALAR
            }
        }
    }

    private fun expectArity(expr: Expr.Call, expected: Int) {
        if (expr.args.size != expected) {
            error(expr.span, "Function '${expr.name}' expects $expected argument(s), got ${expr.args.size}")
        }
    }

    private fun expectAllScalar(expr: Expr.Call, argTypes: List<FloopType>) {
        if (argTypes.any { it != FloopType.SCALAR }) {
            error(expr.span, "Function '${expr.name}' expects SCALAR arguments, got $argTypes")
        }
    }

    private fun lookupVar(name: String): VarInfo? {
        for (idx in scopes.size - 1 downTo 0) {
            scopes[idx][name]?.let { return it }
        }
        return null
    }

    private fun error(span: SourceSpan, message: String) {
        errors.add(FloopDiagnostic(FloopDiagnostic.Phase.TYPE_CHECK, message, span))
    }

    companion object {
        private val VALID_COMPONENTS = setOf("x", "y", "re", "im")
    }
}
