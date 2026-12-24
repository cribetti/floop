package com.ribetti.floop.lang

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Expands user-defined and standard-library Floop `fn` calls via hygienic compile-time
 * specialization. This allows:
 * - Generalized fractal generators like `koch(7)`, `cantor(7)`, `julia((-0.4, 0.6))`, `mandelbrot()`
 * - Default parameter values (`fn koch(depth = 7)`)
 * - Expression helper functions (`fn cexp(w) = ...`)
 * - Zero GPU function-call overhead and GPU-unrollable constant `repeat` bounds.
 */
class FunctionExpander(
    private val stdlibFunctions: Map<String, Stmt.FnDecl>,
) {
    private val errors = mutableListOf<FloopDiagnostic>()
    private val functions = LinkedHashMap<String, Stmt.FnDecl>()
    private var uniqueCounter = 0

    fun expand(userProgram: Program): Pair<Program, List<FloopDiagnostic>> {
        functions.clear()
        functions.putAll(stdlibFunctions)
        for (stmt in userProgram.statements) {
            if (stmt is Stmt.FnDecl) {
                functions[stmt.name] = stmt
            }
        }

        val expanded = expandBlock(
            stmts = userProgram.statements.filterNot { it is Stmt.FnDecl },
            subst = emptyMap(),
            depth = 0,
            fromFunction = false,
        )
        return Program(expanded) to errors
    }

    private fun expandBlock(
        stmts: List<Stmt>,
        subst: Map<String, Expr>,
        depth: Int,
        fromFunction: Boolean,
    ): List<Stmt> {
        val out = mutableListOf<Stmt>()
        val localRenames = HashMap<String, Expr>(subst)
        for (stmt in stmts) {
            if (stmt is Stmt.FnDecl) {
                functions[stmt.name] = stmt
                continue
            }
            expandStmt(stmt, localRenames, depth, fromFunction, out)
        }
        return out
    }

    private fun expandStmt(
        stmt: Stmt,
        subst: MutableMap<String, Expr>,
        depth: Int,
        fromFunction: Boolean,
        out: MutableList<Stmt>,
    ) {
        when (stmt) {
            is Stmt.FnDecl -> Unit
            is Stmt.View -> out.add(stmt.copy(fromFunction = fromFunction || stmt.fromFunction))
            is Stmt.Palette -> out.add(stmt.copy(fromFunction = fromFunction || stmt.fromFunction))
            is Stmt.Mirror -> out.add(stmt)
            is Stmt.Assign -> {
                val rhs = expandExpr(stmt.value, subst, depth, out)
                if (fromFunction && stmt.name !in BUILTIN_REGISTERS) {
                    val existing = subst[stmt.name]
                    val targetName = if (existing is Expr.Var) {
                        existing.name
                    } else {
                        val hygienic = "${stmt.name}_${++uniqueCounter}"
                        subst[stmt.name] = Expr.Var(hygienic, stmt.span)
                        hygienic
                    }
                    out.add(Stmt.Assign(targetName, rhs, stmt.span))
                } else {
                    out.add(Stmt.Assign(stmt.name, rhs, stmt.span))
                }
            }
            is Stmt.Repeat -> {
                val resolvedCount = if (stmt.countExpr != null) {
                    val expandedCount = expandExpr(stmt.countExpr, subst, depth, out)
                    val constVal = evalConstantScalar(expandedCount)
                    if (constVal == null || constVal != constVal.toInt().toDouble() || constVal.toInt() !in 1..Parser.MAX_REPEAT_COUNT) {
                        errors.add(
                            FloopDiagnostic(
                                FloopDiagnostic.Phase.TYPE_CHECK,
                                "Repeat count must resolve to a constant integer in 1..${Parser.MAX_REPEAT_COUNT}",
                                stmt.span,
                            )
                        )
                        1
                    } else {
                        constVal.toInt()
                    }
                } else {
                    stmt.count
                }
                val bodyOut = expandBlock(stmt.body, subst, depth, fromFunction)
                out.add(Stmt.Repeat(resolvedCount, bodyOut, stmt.span, countExpr = null))
            }
            is Stmt.If -> {
                val cond = expandExpr(stmt.condition, subst, depth, out)
                val thenOut = expandBlock(stmt.thenBranch, subst, depth, fromFunction)
                val elseOut = stmt.elseBranch?.let { expandBlock(it, subst, depth, fromFunction) }
                out.add(Stmt.If(cond, thenOut, elseOut, stmt.span))
            }
            is Stmt.Fold -> out.add(Stmt.Fold(expandExpr(stmt.angleDegrees, subst, depth, out), stmt.span))
            is Stmt.Scale -> out.add(Stmt.Scale(expandExpr(stmt.factor, subst, depth, out), stmt.span))
            is Stmt.Rotate -> out.add(Stmt.Rotate(expandExpr(stmt.angleDegrees, subst, depth, out), stmt.span))
            is Stmt.Escape -> out.add(Stmt.Escape(expandExpr(stmt.condition, subst, depth, out), stmt.span))
            is Stmt.Draw -> out.add(
                Stmt.Draw(
                    stmt.kind,
                    stmt.size?.let { expandExpr(it, subst, depth, out) },
                    stmt.span,
                )
            )
            is Stmt.Color -> out.add(Stmt.Color(expandExpr(stmt.expression, subst, depth, out), stmt.span))
            is Stmt.Return -> {
                errors.add(
                    FloopDiagnostic(
                        FloopDiagnostic.Phase.TYPE_CHECK,
                        "'return' can only be used inside an expression function",
                        stmt.span,
                    )
                )
            }
            is Stmt.CallStmt -> {
                expandCallStmt(stmt, subst, depth, out)
            }
        }
    }

    private fun expandCallStmt(
        call: Stmt.CallStmt,
        subst: Map<String, Expr>,
        depth: Int,
        out: MutableList<Stmt>,
    ) {
        val fn = functions[call.name]
        if (fn == null) {
            errors.add(
                FloopDiagnostic(
                    FloopDiagnostic.Phase.TYPE_CHECK,
                    "Unknown fractal function '${call.name}()'",
                    call.span,
                )
            )
            return
        }
        if (depth >= MAX_CALL_DEPTH) {
            errors.add(
                FloopDiagnostic(
                    FloopDiagnostic.Phase.TYPE_CHECK,
                    "Function call recursion depth exceeded ($MAX_CALL_DEPTH) calling '${call.name}'",
                    call.span,
                )
            )
            return
        }

        val fnSubst = bindArguments(fn, call.args, call.span, subst, depth, out) ?: return
        val inlined = expandBlock(fn.body, fnSubst, depth + 1, fromFunction = true)
        out.addAll(inlined)
    }

    private fun expandExpr(
        expr: Expr,
        subst: Map<String, Expr>,
        depth: Int,
        hoistOut: MutableList<Stmt>,
    ): Expr = when (expr) {
        is Expr.NumberLiteral, is Expr.BoolLiteral -> expr
        is Expr.Var -> subst[expr.name] ?: expr
        is Expr.ComplexLiteral -> Expr.ComplexLiteral(
            expandExpr(expr.real, subst, depth, hoistOut),
            expandExpr(expr.imag, subst, depth, hoistOut),
            expr.span,
        )
        is Expr.Member -> Expr.Member(
            expandExpr(expr.target, subst, depth, hoistOut),
            expr.property,
            expr.span,
        )
        is Expr.Magnitude -> Expr.Magnitude(
            expandExpr(expr.expr, subst, depth, hoistOut),
            expr.span,
        )
        is Expr.Unary -> Expr.Unary(
            expr.op,
            expandExpr(expr.operand, subst, depth, hoistOut),
            expr.span,
        )
        is Expr.Binary -> Expr.Binary(
            expandExpr(expr.left, subst, depth, hoistOut),
            expr.op,
            expandExpr(expr.right, subst, depth, hoistOut),
            expr.span,
        )
        is Expr.Call -> {
            val userFn = functions[expr.name]
            if (userFn != null && expr.name !in BUILTIN_MATH_FUNCTIONS) {
                expandExprCall(userFn, expr, subst, depth, hoistOut)
            } else {
                Expr.Call(
                    expr.name,
                    expr.args.map { expandExpr(it, subst, depth, hoistOut) },
                    expr.span,
                )
            }
        }
    }

    private fun expandExprCall(
        fn: Stmt.FnDecl,
        call: Expr.Call,
        subst: Map<String, Expr>,
        depth: Int,
        hoistOut: MutableList<Stmt>,
    ): Expr {
        if (depth >= MAX_CALL_DEPTH) {
            errors.add(
                FloopDiagnostic(
                    FloopDiagnostic.Phase.TYPE_CHECK,
                    "Function recursion depth exceeded ($MAX_CALL_DEPTH) calling '${call.name}'",
                    call.span,
                )
            )
            return Expr.NumberLiteral(0.0, call.span)
        }
        val retStmt = fn.body.lastOrNull() as? Stmt.Return
        if (retStmt?.value == null) {
            errors.add(
                FloopDiagnostic(
                    FloopDiagnostic.Phase.TYPE_CHECK,
                    "Function '${fn.name}' does not return a value; call it as a statement '${fn.name}(...)'",
                    call.span,
                )
            )
            return Expr.NumberLiteral(0.0, call.span)
        }
        val isPureExprFn = fn.body.size == 1 && fn.body.first() is Stmt.Return
        val fnSubst = bindArguments(fn, call.args, call.span, subst, depth, hoistOut, allowVarInline = isPureExprFn)
            ?: return Expr.NumberLiteral(0.0, call.span)
        val localSubst = HashMap(fnSubst)
        for (idx in 0 until fn.body.size - 1) {
            expandStmt(fn.body[idx], localSubst, depth + 1, fromFunction = true, out = hoistOut)
        }
        return expandExpr(retStmt.value, localSubst, depth + 1, hoistOut)
    }

    private fun bindArguments(
        fn: Stmt.FnDecl,
        rawArgs: List<Expr>,
        callSpan: SourceSpan,
        callerSubst: Map<String, Expr>,
        depth: Int,
        hoistOut: MutableList<Stmt>,
        allowVarInline: Boolean = false,
    ): Map<String, Expr>? {
        if (rawArgs.size > fn.params.size) {
            errors.add(
                FloopDiagnostic(
                    FloopDiagnostic.Phase.TYPE_CHECK,
                    "Function '${fn.name}' accepts at most ${fn.params.size} argument(s), got ${rawArgs.size}",
                    callSpan,
                )
            )
            return null
        }

        val bound = LinkedHashMap<String, Expr>()
        for (idx in fn.params.indices) {
            val param = fn.params[idx]
            val argExpr = if (idx < rawArgs.size) {
                expandExpr(rawArgs[idx], callerSubst, depth, hoistOut)
            } else {
                val def = param.defaultValue
                if (def == null) {
                    errors.add(
                        FloopDiagnostic(
                            FloopDiagnostic.Phase.TYPE_CHECK,
                            "Missing required argument '${param.name}' for '${fn.name}(...)'",
                            callSpan,
                        )
                    )
                    return null
                }
                expandExpr(def, bound, depth + 1, hoistOut)
            }

            // Keep compile-time constants & safe variable refs inline so `repeat depth` resolves cleanly,
            // and hoist non-trivial runtime expressions once outside the inlined body for GPU efficiency.
            val canInline = isSimpleOrConst(argExpr) ||
                (argExpr is Expr.Var && (allowVarInline || (argExpr.name != "z" && argExpr.name != "s")))
            if (canInline) {
                bound[param.name] = argExpr
            } else {
                val tempName = "arg_${param.name}_${++uniqueCounter}"
                hoistOut.add(Stmt.Assign(tempName, argExpr, callSpan))
                bound[param.name] = Expr.Var(tempName, callSpan)
            }
        }
        return bound
    }

    private fun isSimpleOrConst(expr: Expr): Boolean = when (expr) {
        is Expr.NumberLiteral, is Expr.BoolLiteral -> true
        is Expr.Unary -> isSimpleOrConst(expr.operand)
        is Expr.ComplexLiteral -> isSimpleOrConst(expr.real) && isSimpleOrConst(expr.imag)
        is Expr.Binary -> isSimpleOrConst(expr.left) && isSimpleOrConst(expr.right)
        else -> false
    }

    private fun evalConstantScalar(expr: Expr): Double? = when (expr) {
        is Expr.NumberLiteral -> expr.value
        is Expr.Unary -> if (expr.op == UnaryOp.NEG) evalConstantScalar(expr.operand)?.let { -it } else null
        is Expr.Binary -> {
            val l = evalConstantScalar(expr.left) ?: return null
            val r = evalConstantScalar(expr.right) ?: return null
            when (expr.op) {
                BinaryOp.ADD -> l + r
                BinaryOp.SUB -> l - r
                BinaryOp.MUL -> l * r
                BinaryOp.DIV -> if (r == 0.0) null else l / r
                BinaryOp.POW -> l.pow(r)
                else -> null
            }
        }
        is Expr.Call -> {
            val args = expr.args.map { evalConstantScalar(it) ?: return null }
            when (expr.name) {
                "abs" -> args.singleOrNull()?.let(::abs)
                "floor" -> args.singleOrNull()?.let(::floor)
                "ceil" -> args.singleOrNull()?.let(::ceil)
                "sqrt" -> args.singleOrNull()?.let(::sqrt)
                "sin" -> args.singleOrNull()?.let(::sin)
                "cos" -> args.singleOrNull()?.let(::cos)
                "tan" -> args.singleOrNull()?.let(::tan)
                "exp" -> args.singleOrNull()?.let(::exp)
                "log" -> args.singleOrNull()?.let(::ln)
                "min" -> if (args.size == 2) min(args[0], args[1]) else null
                "max" -> if (args.size == 2) max(args[0], args[1]) else null
                else -> null
            }
        }
        else -> null
    }

    companion object {
        private const val MAX_CALL_DEPTH = 16
        private val BUILTIN_REGISTERS = setOf("p", "z", "s", "i", "t", "pi", "tau")
        private val BUILTIN_MATH_FUNCTIONS = setOf(
            "abs", "length", "conj", "vec", "dot",
            "sin", "cos", "tan", "sqrt", "exp", "log",
            "floor", "ceil", "fract", "sign",
            "min", "max", "pow", "mod", "atan",
            "clamp", "mix", "smoothstep",
        )
    }
}
