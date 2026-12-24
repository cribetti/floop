package com.ribetti.floop.lang

import java.util.Locale

/**
 * Compiles a type-checked Floop AST directly into an OpenGL ES 3.00 (#version 300 es)
 * fragment shader for raw GPU execution.
 */
class GlslCompiler {
    private var loopDepth = 0
    private var loopCounter = 0

    fun compileFragmentShader(checked: CheckedProgram): String {
        loopDepth = 0
        loopCounter = 0

        val sb = StringBuilder(2048)
        sb.appendLine("#version 300 es")
        sb.appendLine("precision highp float;")
        sb.appendLine("precision highp int;")
        sb.appendLine()
        sb.appendLine("uniform vec2 u_resolution;")
        sb.appendLine("uniform vec2 u_center;")
        sb.appendLine("uniform float u_spanY;")
        sb.appendLine("uniform float u_time;")
        sb.appendLine()
        sb.appendLine("out vec4 fragColor;")
        sb.appendLine()
        emitHelpers(sb, checked.palette)
        sb.appendLine("void main() {")
        sb.appendLine("    float _minDim = max(min(u_resolution.x, u_resolution.y), 1.0);")
        sb.appendLine("    vec2 _uv = (gl_FragCoord.xy - 0.5 * u_resolution) / _minDim;")
        sb.appendLine("    vec2 p = u_center + _uv * u_spanY;")
        sb.appendLine("    vec2 z = p;")
        sb.appendLine("    float s = 1.0;")
        sb.appendLine("    float _i = 0.0;")
        sb.appendLine("    float _px = u_spanY / _minDim;")
        sb.appendLine("    bool _escaped = false;")
        sb.appendLine("    float _iter = -1.0;")
        sb.appendLine("    bool _hasCustomColor = false;")
        sb.appendLine("    float _customColor = 0.0;")
        if (checked.hasDraw) {
            sb.appendLine("    vec3 _drawColor = vec3(0.0);")
        }
        sb.appendLine()

        for (stmt in checked.program.statements) {
            emitStmt(sb, stmt, checked, indent = 1)
        }

        sb.appendLine()
        emitFinalShading(sb, checked)
        sb.appendLine("}")
        return sb.toString()
    }

    private fun emitHelpers(sb: StringBuilder, palette: PaletteKind) {
        sb.appendLine("const float _PI = 3.14159265359;")
        sb.appendLine("const float _TAU = 6.28318530718;")
        sb.appendLine()
        sb.appendLine("vec2 _cmul(vec2 a, vec2 b) {")
        sb.appendLine("    return vec2(a.x * b.x - a.y * b.y, a.x * b.y + a.y * b.x);")
        sb.appendLine("}")
        sb.appendLine()
        sb.appendLine("vec2 _cdiv(vec2 a, vec2 b) {")
        sb.appendLine("    float d = max(dot(b, b), 1e-12);")
        sb.appendLine("    return vec2(a.x * b.x + a.y * b.y, a.y * b.x - a.x * b.y) / d;")
        sb.appendLine("}")
        sb.appendLine()
        sb.appendLine("vec2 _cpow(vec2 a, float k) {")
        sb.appendLine("    float r2 = dot(a, a);")
        sb.appendLine("    if (r2 < 1e-18) return vec2(0.0);")
        sb.appendLine("    float r = pow(r2, 0.5 * k);")
        sb.appendLine("    float ang = atan(a.y, a.x) * k;")
        sb.appendLine("    return vec2(r * cos(ang), r * sin(ang));")
        sb.appendLine("}")
        sb.appendLine()
        sb.appendLine("vec2 _fold(vec2 v, float deg) {")
        sb.appendLine("    float r = radians(deg);")
        sb.appendLine("    vec2 n = vec2(cos(r), sin(r));")
        sb.appendLine("    return v - 2.0 * max(0.0, dot(v, n)) * n;")
        sb.appendLine("}")
        sb.appendLine()
        sb.appendLine("vec2 _rot(vec2 v, float deg) {")
        sb.appendLine("    float r = radians(deg);")
        sb.appendLine("    float c = cos(r);")
        sb.appendLine("    float sn = sin(r);")
        sb.appendLine("    return vec2(c * v.x - sn * v.y, sn * v.x + c * v.y);")
        sb.appendLine("}")
        sb.appendLine()
        sb.appendLine("float _sdSegment(vec2 v, float len) {")
        sb.appendLine("    float h = len * 0.5;")
        sb.appendLine("    return length(v - vec2(clamp(v.x, -h, h), 0.0));")
        sb.appendLine("}")
        sb.appendLine()
        sb.appendLine("float _sdDisk(vec2 v, float r) {")
        sb.appendLine("    return length(v) - r;")
        sb.appendLine("}")
        sb.appendLine()
        sb.appendLine("float _sdBox(vec2 v, float h) {")
        sb.appendLine("    vec2 q = abs(v) - vec2(h);")
        sb.appendLine("    return length(max(q, vec2(0.0))) + min(max(q.x, q.y), 0.0);")
        sb.appendLine("}")
        sb.appendLine()
        emitPaletteFunction(sb, palette)
        sb.appendLine()
    }

    private fun emitStmt(sb: StringBuilder, stmt: Stmt, checked: CheckedProgram, indent: Int) {
        val pad = "    ".repeat(indent)
        when (stmt) {
            is Stmt.View, is Stmt.Palette, is Stmt.FnDecl, is Stmt.Return, is Stmt.CallStmt -> Unit
            is Stmt.Assign -> {
                val rhsType = checked.exprTypes[stmt.value] ?: FloopType.SCALAR
                val isDecl = checked.declarations[stmt] == true
                val targetName = mapVarName(stmt.name)
                val targetType = checked.assignTargetTypes[stmt] ?: rhsType
                val rhsCode = if (targetType == FloopType.COMPLEX && rhsType == FloopType.SCALAR) {
                    "vec2(${emitExpr(stmt.value, checked)}, 0.0)"
                } else {
                    emitExpr(stmt.value, checked)
                }
                if (isDecl) {
                    sb.appendLine("$pad${glslType(rhsType)} $targetName = $rhsCode;")
                } else {
                    sb.appendLine("$pad$targetName = $rhsCode;")
                }
            }
            is Stmt.Repeat -> {
                val iterVar = "_k${loopCounter++}"
                val guardOuter = loopDepth == 0
                val innerIndent = if (guardOuter) indent + 1 else indent
                val innerPad = "    ".repeat(innerIndent)
                if (guardOuter) {
                    sb.appendLine("${pad}if (!_escaped) {")
                }
                sb.appendLine("${innerPad}for (int $iterVar = 0; $iterVar < ${stmt.count}; $iterVar++) {")
                sb.appendLine("$innerPad    _i = float($iterVar);")
                loopDepth++
                for (inner in stmt.body) {
                    emitStmt(sb, inner, checked, innerIndent + 1)
                }
                loopDepth--
                sb.appendLine("$innerPad}")
                if (guardOuter) {
                    sb.appendLine("$pad}")
                }
            }
            is Stmt.If -> {
                val cond = emitExpr(stmt.condition, checked)
                sb.appendLine("${pad}if ($cond) {")
                for (inner in stmt.thenBranch) {
                    emitStmt(sb, inner, checked, indent + 1)
                }
                if (stmt.elseBranch != null) {
                    sb.appendLine("$pad} else {")
                    for (inner in stmt.elseBranch) {
                        emitStmt(sb, inner, checked, indent + 1)
                    }
                }
                sb.appendLine("$pad}")
            }
            is Stmt.Mirror -> {
                when (stmt.axis) {
                    MirrorAxis.X -> sb.appendLine("${pad}z.x = abs(z.x);")
                    MirrorAxis.Y -> sb.appendLine("${pad}z.y = abs(z.y);")
                    MirrorAxis.XY -> sb.appendLine("${pad}z = abs(z);")
                }
            }
            is Stmt.Fold -> {
                val deg = emitExpr(stmt.angleDegrees, checked)
                sb.appendLine("${pad}z = _fold(z, $deg);")
            }
            is Stmt.Scale -> {
                val factor = emitExpr(stmt.factor, checked)
                sb.appendLine("$pad{")
                sb.appendLine("$pad    float _sc = $factor;")
                sb.appendLine("$pad    z *= _sc;")
                sb.appendLine("$pad    s *= abs(_sc);")
                sb.appendLine("$pad}")
            }
            is Stmt.Rotate -> {
                val deg = emitExpr(stmt.angleDegrees, checked)
                sb.appendLine("${pad}z = _rot(z, $deg);")
            }
            is Stmt.Escape -> {
                val cond = emitExpr(stmt.condition, checked)
                if (loopDepth > 0) {
                    sb.appendLine("${pad}if ($cond) { _escaped = true; _iter = _i; break; }")
                } else {
                    sb.appendLine("${pad}if (!_escaped && ($cond)) { _escaped = true; _iter = -1.0; }")
                }
            }
            is Stmt.Color -> {
                val value = emitExpr(stmt.expression, checked)
                sb.appendLine("${pad}_customColor = $value;")
                sb.appendLine("${pad}_hasCustomColor = true;")
            }
            is Stmt.Draw -> {
                emitDrawStmt(sb, stmt, checked, pad)
            }
        }
    }

    private fun emitDrawStmt(sb: StringBuilder, stmt: Stmt.Draw, checked: CheckedProgram, pad: String) {
        when (stmt.kind) {
            DrawKind.SEGMENT -> {
                val len = emitExpr(stmt.size!!, checked)
                sb.appendLine("${pad}if (!_escaped) {")
                sb.appendLine("$pad    float _d = _sdSegment(z, $len) / max(s, 1e-12);")
                sb.appendLine("$pad    float _line = 1.0 - smoothstep(_px * 0.55, _px * 2.0, _d);")
                sb.appendLine("$pad    float _glow = exp(-_d / (_px * 13.0)) * 0.42;")
                sb.appendLine("$pad    float _tint = _hasCustomColor ? _customColor : (0.18 + 0.60 * clamp(length(p) * 0.85, 0.0, 1.0));")
                sb.appendLine("$pad    vec3 _fg = _palette(_tint);")
                sb.appendLine("$pad    _drawColor = max(_drawColor, _fg * _line + _fg * _glow);")
                sb.appendLine("$pad}")
            }
            DrawKind.DISK -> {
                val radius = emitExpr(stmt.size!!, checked)
                sb.appendLine("${pad}if (!_escaped) {")
                sb.appendLine("$pad    float _d = _sdDisk(z, $radius) / max(s, 1e-12);")
                sb.appendLine("$pad    float _fill = 1.0 - smoothstep(-_px * 0.5, _px * 1.25, _d);")
                sb.appendLine("$pad    float _glow = exp(-max(_d, 0.0) / (_px * 10.0)) * 0.30;")
                sb.appendLine("$pad    float _tint = _hasCustomColor ? _customColor : (0.15 + 0.70 * clamp(0.5 - p.y * 0.75 + length(p) * 0.25, 0.0, 1.0));")
                sb.appendLine("$pad    vec3 _fg = _palette(_tint);")
                sb.appendLine("$pad    _drawColor = max(_drawColor, _fg * _fill + _fg * _glow);")
                sb.appendLine("$pad}")
            }
            DrawKind.BOX -> {
                val half = emitExpr(stmt.size!!, checked)
                sb.appendLine("${pad}if (!_escaped) {")
                sb.appendLine("$pad    float _d = _sdBox(z, $half) / max(s, 1e-12);")
                sb.appendLine("$pad    float _fill = 1.0 - smoothstep(-_px * 0.5, _px * 1.25, _d);")
                sb.appendLine("$pad    float _glow = exp(-max(_d, 0.0) / (_px * 10.0)) * 0.28;")
                sb.appendLine("$pad    float _tint = _hasCustomColor ? _customColor : (0.20 + 0.65 * clamp(0.5 - p.y, 0.0, 1.0));")
                sb.appendLine("$pad    vec3 _fg = _palette(_tint);")
                sb.appendLine("$pad    _drawColor = max(_drawColor, _fg * _fill + _fg * _glow);")
                sb.appendLine("$pad}")
            }
            DrawKind.SOLID -> {
                val denom = formatFloat((checked.maxRepeatCount + 1).toDouble())
                sb.appendLine("$pad{")
                sb.appendLine("$pad    float _tint = _hasCustomColor ? _customColor : (0.14 + 0.72 * clamp(0.5 - p.y, 0.0, 1.0));")
                sb.appendLine("$pad    if (!_escaped) {")
                sb.appendLine("$pad        _drawColor = max(_drawColor, _palette(_tint));")
                sb.appendLine("$pad    } else if (_iter >= 0.0) {")
                sb.appendLine("$pad        _drawColor = max(_drawColor, _palette((_iter + 1.0) / $denom) * 0.11);")
                sb.appendLine("$pad    }")
                sb.appendLine("$pad}")
            }
        }
    }

    private fun emitFinalShading(sb: StringBuilder, checked: CheckedProgram) {
        sb.appendLine("    vec3 _bg = vec3(0.035, 0.040, 0.065);")
        if (checked.hasDraw) {
            sb.appendLine("    vec3 _rgb = clamp(_bg + _drawColor, 0.0, 1.0);")
            sb.appendLine("    fragColor = vec4(_rgb, 1.0);")
        } else {
            val maxIterFloat = formatFloat(checked.maxRepeatCount.toDouble())
            sb.appendLine("    vec3 _rgb = _bg;")
            sb.appendLine("    if (_hasCustomColor) {")
            sb.appendLine("        if (_escaped && _iter < 0.0) {")
            sb.appendLine("            _rgb = _bg;")
            sb.appendLine("        } else {")
            sb.appendLine("            float _shade = _escaped ? 1.0 : 0.35;")
            sb.appendLine("            _rgb = _palette(_customColor) * _shade;")
            sb.appendLine("        }")
            sb.appendLine("    } else if (!_escaped) {")
            sb.appendLine("        _rgb = vec3(0.024, 0.026, 0.048);")
            sb.appendLine("    } else if (_iter >= 0.0) {")
            sb.appendLine("        float _r2 = dot(z, z);")
            sb.appendLine("        float _smooth = _iter;")
            sb.appendLine("        if (_r2 > 4.0) {")
            sb.appendLine("            float _logZn = log(_r2) * 0.5;")
            sb.appendLine("            float _nu = log(max(_logZn / log(2.0), 1e-6)) / log(2.0);")
            sb.appendLine("            _smooth = max(0.0, _iter + 1.0 - _nu);")
            sb.appendLine("        }")
            sb.appendLine("        float _t = _smooth / max($maxIterFloat, 1.0);")
            sb.appendLine("        float _mapped = pow(clamp(_t, 0.0, 1.0), 0.55) + _smooth * 0.012;")
            sb.appendLine("        _rgb = _palette(_mapped);")
            sb.appendLine("    }")
            sb.appendLine("    fragColor = vec4(_rgb, 1.0);")
        }
    }

    private fun emitExpr(expr: Expr, checked: CheckedProgram): String = when (expr) {
        is Expr.NumberLiteral -> formatFloat(expr.value)
        is Expr.BoolLiteral -> if (expr.value) "true" else "false"
        is Expr.ComplexLiteral -> "vec2(${emitExpr(expr.real, checked)}, ${emitExpr(expr.imag, checked)})"
        is Expr.Var -> mapVarName(expr.name)
        is Expr.Member -> {
            val comp = when (expr.property) {
                "x", "re" -> "x"
                "y", "im" -> "y"
                else -> "x"
            }
            "(${emitExpr(expr.target, checked)}).$comp"
        }
        is Expr.Magnitude -> {
            val innerType = checked.exprTypes[expr.expr]
            val innerCode = emitExpr(expr.expr, checked)
            if (innerType == FloopType.COMPLEX) "length($innerCode)" else "abs($innerCode)"
        }
        is Expr.Unary -> {
            val operand = emitExpr(expr.operand, checked)
            when (expr.op) {
                UnaryOp.NEG -> "(-($operand))"
                UnaryOp.NOT -> "(!($operand))"
            }
        }
        is Expr.Binary -> emitBinary(expr, checked)
        is Expr.Call -> emitCall(expr, checked)
    }

    private fun emitBinary(expr: Expr.Binary, checked: CheckedProgram): String {
        val lt = checked.exprTypes[expr.left] ?: FloopType.SCALAR
        val rt = checked.exprTypes[expr.right] ?: FloopType.SCALAR
        val l = emitExpr(expr.left, checked)
        val r = emitExpr(expr.right, checked)

        return when (expr.op) {
            BinaryOp.ADD -> when {
                lt == FloopType.COMPLEX && rt == FloopType.SCALAR -> "(($l) + vec2($r, 0.0))"
                lt == FloopType.SCALAR && rt == FloopType.COMPLEX -> "(vec2($l, 0.0) + ($r))"
                else -> "(($l) + ($r))"
            }
            BinaryOp.SUB -> when {
                lt == FloopType.COMPLEX && rt == FloopType.SCALAR -> "(($l) - vec2($r, 0.0))"
                lt == FloopType.SCALAR && rt == FloopType.COMPLEX -> "(vec2($l, 0.0) - ($r))"
                else -> "(($l) - ($r))"
            }
            BinaryOp.MUL -> when {
                lt == FloopType.COMPLEX && rt == FloopType.COMPLEX -> "_cmul($l, $r)"
                else -> "(($l) * ($r))"
            }
            BinaryOp.DIV -> when {
                lt == FloopType.COMPLEX && rt == FloopType.COMPLEX -> "_cdiv($l, $r)"
                lt == FloopType.SCALAR && rt == FloopType.COMPLEX -> "_cdiv(vec2($l, 0.0), $r)"
                else -> "(($l) / ($r))"
            }
            BinaryOp.POW -> emitPow(expr.right, lt, l, r)
            BinaryOp.EQ -> "(($l) == ($r))"
            BinaryOp.NEQ -> "(($l) != ($r))"
            BinaryOp.LT -> "(($l) < ($r))"
            BinaryOp.LTE -> "(($l) <= ($r))"
            BinaryOp.GT -> "(($l) > ($r))"
            BinaryOp.GTE -> "(($l) >= ($r))"
            BinaryOp.AND -> "(($l) && ($r))"
            BinaryOp.OR -> "(($l) || ($r))"
        }
    }

    private fun emitPow(
        right: Expr,
        leftType: FloopType,
        l: String,
        r: String,
    ): String {
        val intExp = (right as? Expr.NumberLiteral)?.value?.let { v ->
            val asInt = v.toInt()
            if (asInt.toDouble() == v && asInt in 0..4) asInt else null
        }
        if (leftType == FloopType.COMPLEX) {
            return when (intExp) {
                0 -> "vec2(1.0, 0.0)"
                1 -> "($l)"
                2 -> "_cmul($l, $l)"
                3 -> "_cmul(_cmul($l, $l), $l)"
                4 -> "_cmul(_cmul($l, $l), _cmul($l, $l))"
                else -> "_cpow($l, $r)"
            }
        }
        return when (intExp) {
            0 -> "1.0"
            1 -> "($l)"
            2 -> "(($l) * ($l))"
            3 -> "(($l) * ($l) * ($l))"
            else -> "pow(max(abs($l), 1e-12), $r)"
        }
    }

    private fun emitCall(expr: Expr.Call, checked: CheckedProgram): String {
        val args = expr.args.map { emitExpr(it, checked) }
        return when (expr.name) {
            "abs" -> {
                val argType = checked.exprTypes[expr.args[0]]
                if (argType == FloopType.COMPLEX) "length(${args[0]})" else "abs(${args[0]})"
            }
            "length" -> {
                val argType = checked.exprTypes[expr.args[0]]
                if (argType == FloopType.COMPLEX) "length(${args[0]})" else "abs(${args[0]})"
            }
            "conj" -> "vec2((${args[0]}).x, -(${args[0]}).y)"
            "vec" -> "vec2(${args[0]}, ${args[1]})"
            "pow" -> "pow(max(abs(${args[0]}), 1e-12), ${args[1]})"
            else -> "${expr.name}(${args.joinToString(", ")})"
        }
    }

    private fun mapVarName(name: String): String = when (name) {
        "p" -> "p"
        "z" -> "z"
        "s" -> "s"
        "i" -> "_i"
        "t" -> "u_time"
        "pi" -> "_PI"
        "tau" -> "_TAU"
        else -> "v_$name"
    }

    private fun glslType(type: FloopType): String = when (type) {
        FloopType.SCALAR -> "float"
        FloopType.COMPLEX -> "vec2"
        FloopType.BOOL -> "bool"
    }

    private fun formatFloat(value: Double): String {
        if (!value.isFinite() || value == 0.0) return "0.0"
        val raw = String.format(Locale.US, "%.8g", value)
        if (raw.contains('e') || raw.contains('E')) return raw
        if (!raw.contains('.')) return "$raw.0"
        val trimmed = raw.trimEnd('0')
        return if (trimmed.endsWith('.')) "${trimmed}0" else trimmed
    }

    companion object {
        val FULLSCREEN_VERTEX_SHADER: String = """
            #version 300 es
            precision highp float;
            layout(location = 0) in vec2 a_position;
            void main() {
                gl_Position = vec4(a_position, 0.0, 1.0);
            }
        """.trimIndent()

        fun emitPaletteFunction(sb: StringBuilder, palette: PaletteKind) {
            sb.appendLine("vec3 _palette(float t) {")
            sb.appendLine("    float x = fract(t);")
            when (palette) {
                PaletteKind.INFERNO -> {
                    sb.appendLine("    vec3 a = vec3(0.52, 0.28, 0.36);")
                    sb.appendLine("    vec3 b = vec3(0.48, 0.44, 0.38);")
                    sb.appendLine("    vec3 c = vec3(1.00, 0.90, 0.70);")
                    sb.appendLine("    vec3 d = vec3(0.05, 0.25, 0.58);")
                    sb.appendLine("    return clamp(a + b * cos(_TAU * (c * x + d)), 0.0, 1.0);")
                }
                PaletteKind.OCEAN -> {
                    sb.appendLine("    vec3 a = vec3(0.18, 0.45, 0.62);")
                    sb.appendLine("    vec3 b = vec3(0.32, 0.45, 0.38);")
                    sb.appendLine("    vec3 c = vec3(1.00, 1.00, 1.00);")
                    sb.appendLine("    vec3 d = vec3(0.55, 0.75, 0.88);")
                    sb.appendLine("    return clamp(a + b * cos(_TAU * (c * x + d)), 0.0, 1.0);")
                }
                PaletteKind.FIRE -> {
                    sb.appendLine("    vec3 c0 = vec3(0.06, 0.01, 0.02);")
                    sb.appendLine("    vec3 c1 = vec3(0.85, 0.16, 0.02);")
                    sb.appendLine("    vec3 c2 = vec3(1.00, 0.68, 0.08);")
                    sb.appendLine("    vec3 c3 = vec3(1.00, 0.98, 0.85);")
                    sb.appendLine("    if (x < 0.33) return mix(c0, c1, x / 0.33);")
                    sb.appendLine("    if (x < 0.66) return mix(c1, c2, (x - 0.33) / 0.33);")
                    sb.appendLine("    return mix(c2, c3, (x - 0.66) / 0.34);")
                }
                PaletteKind.ICE -> {
                    sb.appendLine("    vec3 a = vec3(0.45, 0.74, 0.90);")
                    sb.appendLine("    vec3 b = vec3(0.42, 0.24, 0.15);")
                    sb.appendLine("    vec3 c = vec3(1.00, 1.00, 1.00);")
                    sb.appendLine("    vec3 d = vec3(0.08, 0.16, 0.28);")
                    sb.appendLine("    return clamp(a + b * cos(_TAU * (c * x + d)), 0.0, 1.0);")
                }
                PaletteKind.NEON -> {
                    sb.appendLine("    vec3 a = vec3(0.50, 0.50, 0.55);")
                    sb.appendLine("    vec3 b = vec3(0.50, 0.50, 0.45);")
                    sb.appendLine("    vec3 c = vec3(1.00, 1.00, 1.00);")
                    sb.appendLine("    vec3 d = vec3(0.00, 0.33, 0.67);")
                    sb.appendLine("    return clamp(a + b * cos(_TAU * (c * x + d)), 0.0, 1.0);")
                }
                PaletteKind.GOLD -> {
                    sb.appendLine("    vec3 c0 = vec3(0.18, 0.11, 0.03);")
                    sb.appendLine("    vec3 c1 = vec3(0.86, 0.62, 0.14);")
                    sb.appendLine("    vec3 c2 = vec3(1.00, 0.92, 0.58);")
                    sb.appendLine("    return x < 0.5 ? mix(c0, c1, x * 2.0) : mix(c1, c2, (x - 0.5) * 2.0);")
                }
                PaletteKind.PLASMA -> {
                    sb.appendLine("    vec3 a = vec3(0.55, 0.32, 0.62);")
                    sb.appendLine("    vec3 b = vec3(0.45, 0.40, 0.36);")
                    sb.appendLine("    vec3 c = vec3(1.00, 1.00, 0.80);")
                    sb.appendLine("    vec3 d = vec3(0.80, 0.92, 0.30);")
                    sb.appendLine("    return clamp(a + b * cos(_TAU * (c * x + d)), 0.0, 1.0);")
                }
                PaletteKind.SUNSET -> {
                    sb.appendLine("    vec3 a = vec3(0.62, 0.38, 0.48);")
                    sb.appendLine("    vec3 b = vec3(0.38, 0.36, 0.36);")
                    sb.appendLine("    vec3 c = vec3(1.00, 0.85, 0.90);")
                    sb.appendLine("    vec3 d = vec3(0.00, 0.15, 0.35);")
                    sb.appendLine("    return clamp(a + b * cos(_TAU * (c * x + d)), 0.0, 1.0);")
                }
                PaletteKind.MONO -> {
                    sb.appendLine("    float v = 0.25 + 0.75 * (0.5 + 0.5 * cos(_TAU * x));")
                    sb.appendLine("    return vec3(v);")
                }
            }
            sb.appendLine("}")
        }
    }
}
