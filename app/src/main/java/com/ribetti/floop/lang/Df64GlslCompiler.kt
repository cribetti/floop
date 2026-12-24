package com.ribetti.floop.lang

import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/**
 * Compiles a type-checked Floop AST into an emulated double-float (df64, ~48-bit mantissa)
 * OpenGL ES 3.00 (#version 300 es) fragment shader for deep zooms up to ~10^13x.
 *
 * Representation:
 * - SCALAR  -> vec2(hi, lo)
 * - COMPLEX -> vec4(re_hi, re_lo, im_hi, im_lo)
 * - BOOL    -> bool
 *
 * Uses a runtime uniform `u_one` (always 1.0) inside Knuth/Dekker error-free transformations
 * so mobile GPU shader compilers (Qualcomm Adreno, ARM Mali) cannot algebraically fold away
 * low-order rounding error terms.
 */
class Df64GlslCompiler {
    private var loopDepth = 0
    private var loopCounter = 0

    fun compileFragmentShader(checked: CheckedProgram): String {
        loopDepth = 0
        loopCounter = 0

        val sb = StringBuilder(4096)
        sb.appendLine("#version 300 es")
        sb.appendLine("precision highp float;")
        sb.appendLine("precision highp int;")
        sb.appendLine()
        sb.appendLine("uniform vec2 u_resolution;")
        sb.appendLine("uniform vec2 u_centerX;")
        sb.appendLine("uniform vec2 u_centerY;")
        sb.appendLine("uniform vec2 u_spanY_df;")
        sb.appendLine("uniform float u_time;")
        sb.appendLine("uniform float u_one;")
        sb.appendLine()
        sb.appendLine("out vec4 fragColor;")
        sb.appendLine()
        emitDf64Library(sb, checked.palette)
        sb.appendLine("void main() {")
        sb.appendLine("    float _minDim = max(min(u_resolution.x, u_resolution.y), 1.0);")
        sb.appendLine("    vec2 _minDimDf = vec2(_minDim, 0.0);")
        sb.appendLine("    vec2 _uvx = _dfDiv(_dfSub(vec2(gl_FragCoord.x, 0.0), vec2(0.5 * u_resolution.x, 0.0)), _minDimDf);")
        sb.appendLine("    vec2 _uvy = _dfDiv(_dfSub(vec2(gl_FragCoord.y, 0.0), vec2(0.5 * u_resolution.y, 0.0)), _minDimDf);")
        sb.appendLine("    vec4 p = vec4(_dfAdd(u_centerX, _dfMul(_uvx, u_spanY_df)), _dfAdd(u_centerY, _dfMul(_uvy, u_spanY_df)));")
        sb.appendLine("    vec4 z = p;")
        sb.appendLine("    vec2 s = vec2(1.0, 0.0);")
        sb.appendLine("    float _i = 0.0;")
        sb.appendLine("    float _px = max(u_spanY_df.x / _minDim, 1e-30);")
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

    private fun emitDf64Library(sb: StringBuilder, palette: PaletteKind) {
        sb.appendLine("const float _PI = 3.14159265359;")
        sb.appendLine("const float _TAU = 6.28318530718;")
        sb.appendLine("const vec2 _DF_PI = ${dfLiteral(Math.PI)};")
        sb.appendLine("const vec2 _DF_TAU = ${dfLiteral(2.0 * Math.PI)};")
        sb.appendLine()
        sb.appendLine("vec2 _quickTwoSum(float a, float b) {")
        sb.appendLine("    float s = a + b;")
        sb.appendLine("    float e = b - (s - a * u_one);")
        sb.appendLine("    return vec2(s, e);")
        sb.appendLine("}")
        sb.appendLine()
        sb.appendLine("vec2 _twoSum(float a, float b) {")
        sb.appendLine("    float s = a + b;")
        sb.appendLine("    float bb = s - a * u_one;")
        sb.appendLine("    float e = (a - (s - bb * u_one)) + (b - bb);")
        sb.appendLine("    return vec2(s, e);")
        sb.appendLine("}")
        sb.appendLine()
        sb.appendLine("vec2 _split(float a) {")
        sb.appendLine("    float c = 4097.0 * a;")
        sb.appendLine("    float big = c - a * u_one;")
        sb.appendLine("    float hi = c - big * u_one;")
        sb.appendLine("    float lo = a - hi * u_one;")
        sb.appendLine("    return vec2(hi, lo);")
        sb.appendLine("}")
        sb.appendLine()
        sb.appendLine("vec2 _twoProd(float a, float b) {")
        sb.appendLine("    float p = a * b;")
        sb.appendLine("    vec2 sa = _split(a);")
        sb.appendLine("    vec2 sb = _split(b);")
        sb.appendLine("    float err = ((sa.x * sb.x - p * u_one) + sa.x * sb.y + sa.y * sb.x) + sa.y * sb.y;")
        sb.appendLine("    return vec2(p, err);")
        sb.appendLine("}")
        sb.appendLine()
        sb.appendLine("vec2 _dfAdd(vec2 a, vec2 b) {")
        sb.appendLine("    vec2 s = _twoSum(a.x, b.x);")
        sb.appendLine("    vec2 t = _twoSum(a.y, b.y);")
        sb.appendLine("    s.y += t.x;")
        sb.appendLine("    s = _quickTwoSum(s.x, s.y);")
        sb.appendLine("    s.y += t.y;")
        sb.appendLine("    return _quickTwoSum(s.x, s.y);")
        sb.appendLine("}")
        sb.appendLine()
        sb.appendLine("vec2 _dfSub(vec2 a, vec2 b) {")
        sb.appendLine("    return _dfAdd(a, -b);")
        sb.appendLine("}")
        sb.appendLine()
        sb.appendLine("vec2 _dfMul(vec2 a, vec2 b) {")
        sb.appendLine("    vec2 p = _twoProd(a.x, b.x);")
        sb.appendLine("    p.y += a.x * b.y + a.y * b.x;")
        sb.appendLine("    return _quickTwoSum(p.x, p.y);")
        sb.appendLine("}")
        sb.appendLine()
        sb.appendLine("vec2 _dfDiv(vec2 a, vec2 b) {")
        sb.appendLine("    if (abs(b.x) < 1e-30) return vec2(0.0);")
        sb.appendLine("    float q1 = a.x / b.x;")
        sb.appendLine("    vec2 r = _dfSub(a, _dfMul(b, vec2(q1, 0.0)));")
        sb.appendLine("    float q2 = r.x / b.x;")
        sb.appendLine("    return _quickTwoSum(q1, q2);")
        sb.appendLine("}")
        sb.appendLine()
        sb.appendLine("vec2 _dfAbs(vec2 a) {")
        sb.appendLine("    return a.x < 0.0 ? -a : a;")
        sb.appendLine("}")
        sb.appendLine()
        sb.appendLine("bool _dfLt(vec2 a, vec2 b) { return (a.x < b.x) || (a.x == b.x && a.y < b.y); }")
        sb.appendLine("bool _dfLte(vec2 a, vec2 b) { return (a.x < b.x) || (a.x == b.x && a.y <= b.y); }")
        sb.appendLine("bool _dfGt(vec2 a, vec2 b) { return (a.x > b.x) || (a.x == b.x && a.y > b.y); }")
        sb.appendLine("bool _dfGte(vec2 a, vec2 b) { return (a.x > b.x) || (a.x == b.x && a.y >= b.y); }")
        sb.appendLine("bool _dfEq(vec2 a, vec2 b) { return a.x == b.x && a.y == b.y; }")
        sb.appendLine("bool _dfNeq(vec2 a, vec2 b) { return a.x != b.x || a.y != b.y; }")
        sb.appendLine("vec2 _dfMin(vec2 a, vec2 b) { return _dfLt(a, b) ? a : b; }")
        sb.appendLine("vec2 _dfMax(vec2 a, vec2 b) { return _dfGt(a, b) ? a : b; }")
        sb.appendLine("vec2 _dfClamp(vec2 x, vec2 lo, vec2 hi) { return _dfMin(_dfMax(x, lo), hi); }")
        sb.appendLine()
        sb.appendLine("vec2 _dfSqrt(vec2 a) {")
        sb.appendLine("    if (a.x <= 0.0) return vec2(0.0);")
        sb.appendLine("    float x = sqrt(a.x);")
        sb.appendLine("    vec2 r = _dfSub(a, _dfMul(vec2(x, 0.0), vec2(x, 0.0)));")
        sb.appendLine("    return _quickTwoSum(x, r.x / (2.0 * x));")
        sb.appendLine("}")
        sb.appendLine()
        sb.appendLine("vec2 _dfFloor(vec2 a) {")
        sb.appendLine("    float fi = floor(a.x);")
        sb.appendLine("    if (fi == a.x) {")
        sb.appendLine("        return _quickTwoSum(fi, floor(a.y));")
        sb.appendLine("    }")
        sb.appendLine("    return vec2(fi, 0.0);")
        sb.appendLine("}")
        sb.appendLine()
        sb.appendLine("vec2 _dfFract(vec2 a) {")
        sb.appendLine("    return _dfSub(a, _dfFloor(a));")
        sb.appendLine("}")
        sb.appendLine()
        sb.appendLine("vec4 _dfCadd(vec4 a, vec4 b) {")
        sb.appendLine("    return vec4(_dfAdd(a.xy, b.xy), _dfAdd(a.zw, b.zw));")
        sb.appendLine("}")
        sb.appendLine()
        sb.appendLine("vec4 _dfCsub(vec4 a, vec4 b) {")
        sb.appendLine("    return vec4(_dfSub(a.xy, b.xy), _dfSub(a.zw, b.zw));")
        sb.appendLine("}")
        sb.appendLine()
        sb.appendLine("vec4 _dfCscale(vec4 a, vec2 k) {")
        sb.appendLine("    return vec4(_dfMul(a.xy, k), _dfMul(a.zw, k));")
        sb.appendLine("}")
        sb.appendLine()
        sb.appendLine("vec4 _dfCsq(vec4 a) {")
        sb.appendLine("    vec2 re = _dfSub(_dfMul(a.xy, a.xy), _dfMul(a.zw, a.zw));")
        sb.appendLine("    vec2 im = _dfMul(a.xy, a.zw) * 2.0;")
        sb.appendLine("    return vec4(re, im);")
        sb.appendLine("}")
        sb.appendLine()
        sb.appendLine("vec4 _dfCmul(vec4 a, vec4 b) {")
        sb.appendLine("    vec2 re = _dfSub(_dfMul(a.xy, b.xy), _dfMul(a.zw, b.zw));")
        sb.appendLine("    vec2 im = _dfAdd(_dfMul(a.xy, b.zw), _dfMul(a.zw, b.xy));")
        sb.appendLine("    return vec4(re, im);")
        sb.appendLine("}")
        sb.appendLine()
        sb.appendLine("vec2 _dfDot(vec4 a, vec4 b) {")
        sb.appendLine("    return _dfAdd(_dfMul(a.xy, b.xy), _dfMul(a.zw, b.zw));")
        sb.appendLine("}")
        sb.appendLine()
        sb.appendLine("vec4 _dfCdiv(vec4 a, vec4 b) {")
        sb.appendLine("    vec2 d = _dfMax(_dfDot(b, b), vec2(1e-24, 0.0));")
        sb.appendLine("    vec2 re = _dfDiv(_dfAdd(_dfMul(a.xy, b.xy), _dfMul(a.zw, b.zw)), d);")
        sb.appendLine("    vec2 im = _dfDiv(_dfSub(_dfMul(a.zw, b.xy), _dfMul(a.xy, b.zw)), d);")
        sb.appendLine("    return vec4(re, im);")
        sb.appendLine("}")
        sb.appendLine()
        sb.appendLine("vec4 _dfCpow(vec4 a, vec2 k) {")
        sb.appendLine("    float r2 = a.x * a.x + a.z * a.z;")
        sb.appendLine("    if (r2 < 1e-24) return vec4(0.0);")
        sb.appendLine("    float r = pow(r2, 0.5 * k.x);")
        sb.appendLine("    float ang = atan(a.z, a.x) * k.x;")
        sb.appendLine("    return vec4(r * cos(ang), 0.0, r * sin(ang), 0.0);")
        sb.appendLine("}")
        sb.appendLine()
        sb.appendLine("vec2 _dfCmag(vec4 a) {")
        sb.appendLine("    return _dfSqrt(_dfDot(a, a));")
        sb.appendLine("}")
        sb.appendLine()
        sb.appendLine("vec4 _dfFoldNormal(vec4 v, vec2 nx, vec2 ny) {")
        sb.appendLine("    vec2 d = _dfAdd(_dfMul(v.xy, nx), _dfMul(v.zw, ny));")
        sb.appendLine("    if (d.x > 0.0 || (d.x == 0.0 && d.y > 0.0)) {")
        sb.appendLine("        vec2 d2 = d * 2.0;")
        sb.appendLine("        return vec4(_dfSub(v.xy, _dfMul(d2, nx)), _dfSub(v.zw, _dfMul(d2, ny)));")
        sb.appendLine("    }")
        sb.appendLine("    return v;")
        sb.appendLine("}")
        sb.appendLine()
        sb.appendLine("vec4 _dfFoldDeg(vec4 v, vec2 deg) {")
        sb.appendLine("    float r = radians(deg.x);")
        sb.appendLine("    return _dfFoldNormal(v, vec2(cos(r), 0.0), vec2(sin(r), 0.0));")
        sb.appendLine("}")
        sb.appendLine()
        sb.appendLine("vec4 _dfRotDeg(vec4 v, vec2 deg) {")
        sb.appendLine("    float r = radians(deg.x);")
        sb.appendLine("    vec2 c = vec2(cos(r), 0.0);")
        sb.appendLine("    vec2 sn = vec2(sin(r), 0.0);")
        sb.appendLine("    return vec4(_dfSub(_dfMul(c, v.xy), _dfMul(sn, v.zw)), _dfAdd(_dfMul(sn, v.xy), _dfMul(c, v.zw)));")
        sb.appendLine("}")
        sb.appendLine()
        sb.appendLine("vec2 _dfSdSegment(vec4 v, vec2 len) {")
        sb.appendLine("    vec2 h = len * 0.5;")
        sb.appendLine("    vec2 cx = _dfClamp(v.xy, -h, h);")
        sb.appendLine("    vec2 dx = _dfSub(v.xy, cx);")
        sb.appendLine("    return _dfSqrt(_dfAdd(_dfMul(dx, dx), _dfMul(v.zw, v.zw)));")
        sb.appendLine("}")
        sb.appendLine()
        sb.appendLine("vec2 _dfSdDisk(vec4 v, vec2 r) {")
        sb.appendLine("    return _dfSub(_dfCmag(v), r);")
        sb.appendLine("}")
        sb.appendLine()
        sb.appendLine("vec2 _dfSdBox(vec4 v, vec2 h) {")
        sb.appendLine("    vec2 qx = _dfSub(_dfAbs(v.xy), h);")
        sb.appendLine("    vec2 qy = _dfSub(_dfAbs(v.zw), h);")
        sb.appendLine("    vec2 ox = _dfMax(qx, vec2(0.0));")
        sb.appendLine("    vec2 oy = _dfMax(qy, vec2(0.0));")
        sb.appendLine("    vec2 outside = _dfSqrt(_dfAdd(_dfMul(ox, ox), _dfMul(oy, oy)));")
        sb.appendLine("    vec2 inside = _dfMin(_dfMax(qx, qy), vec2(0.0));")
        sb.appendLine("    return _dfAdd(outside, inside);")
        sb.appendLine("}")
        sb.appendLine()
        GlslCompiler.emitPaletteFunction(sb, palette)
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
                    "vec4(${emitExpr(stmt.value, checked)}, 0.0, 0.0)"
                } else {
                    emitExpr(stmt.value, checked)
                }
                if (isDecl) {
                    sb.appendLine("$pad${dfGlslType(rhsType)} $targetName = $rhsCode;")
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
                    MirrorAxis.X -> sb.appendLine("${pad}z = vec4(_dfAbs(z.xy), z.zw);")
                    MirrorAxis.Y -> sb.appendLine("${pad}z = vec4(z.xy, _dfAbs(z.zw));")
                    MirrorAxis.XY -> sb.appendLine("${pad}z = vec4(_dfAbs(z.xy), _dfAbs(z.zw));")
                }
            }
            is Stmt.Fold -> {
                val constAngle = (stmt.angleDegrees as? Expr.NumberLiteral)?.value
                if (constAngle != null) {
                    val rad = Math.toRadians(constAngle)
                    sb.appendLine("${pad}z = _dfFoldNormal(z, ${dfLiteral(cos(rad))}, ${dfLiteral(sin(rad))});")
                } else {
                    val deg = emitExpr(stmt.angleDegrees, checked)
                    sb.appendLine("${pad}z = _dfFoldDeg(z, $deg);")
                }
            }
            is Stmt.Scale -> {
                val factor = emitExpr(stmt.factor, checked)
                sb.appendLine("$pad{")
                sb.appendLine("$pad    vec2 _sc = $factor;")
                sb.appendLine("$pad    z = _dfCscale(z, _sc);")
                sb.appendLine("$pad    s = _dfMul(s, _dfAbs(_sc));")
                sb.appendLine("$pad}")
            }
            is Stmt.Rotate -> {
                val deg = emitExpr(stmt.angleDegrees, checked)
                sb.appendLine("${pad}z = _dfRotDeg(z, $deg);")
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
                sb.appendLine("${pad}_customColor = ($value).x;")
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
                sb.appendLine("$pad    float _d = _dfDiv(_dfSdSegment(z, $len), _dfMax(s, vec2(1e-30, 0.0))).x;")
                sb.appendLine("$pad    float _line = 1.0 - smoothstep(_px * 0.55, _px * 2.0, _d);")
                sb.appendLine("$pad    float _glow = exp(-_d / (_px * 13.0)) * 0.42;")
                sb.appendLine("$pad    float _tint = _hasCustomColor ? _customColor : (0.18 + 0.60 * clamp(length(vec2(p.x, p.z)) * 0.85, 0.0, 1.0));")
                sb.appendLine("$pad    vec3 _fg = _palette(_tint);")
                sb.appendLine("$pad    _drawColor = max(_drawColor, _fg * _line + _fg * _glow);")
                sb.appendLine("$pad}")
            }
            DrawKind.DISK -> {
                val radius = emitExpr(stmt.size!!, checked)
                sb.appendLine("${pad}if (!_escaped) {")
                sb.appendLine("$pad    float _d = _dfDiv(_dfSdDisk(z, $radius), _dfMax(s, vec2(1e-30, 0.0))).x;")
                sb.appendLine("$pad    float _fill = 1.0 - smoothstep(-_px * 0.5, _px * 1.25, _d);")
                sb.appendLine("$pad    float _glow = exp(-max(_d, 0.0) / (_px * 10.0)) * 0.30;")
                sb.appendLine("$pad    float _tint = _hasCustomColor ? _customColor : (0.15 + 0.70 * clamp(0.5 - p.z * 0.75 + length(vec2(p.x, p.z)) * 0.25, 0.0, 1.0));")
                sb.appendLine("$pad    vec3 _fg = _palette(_tint);")
                sb.appendLine("$pad    _drawColor = max(_drawColor, _fg * _fill + _fg * _glow);")
                sb.appendLine("$pad}")
            }
            DrawKind.BOX -> {
                val half = emitExpr(stmt.size!!, checked)
                sb.appendLine("${pad}if (!_escaped) {")
                sb.appendLine("$pad    float _d = _dfDiv(_dfSdBox(z, $half), _dfMax(s, vec2(1e-30, 0.0))).x;")
                sb.appendLine("$pad    float _fill = 1.0 - smoothstep(-_px * 0.5, _px * 1.25, _d);")
                sb.appendLine("$pad    float _glow = exp(-max(_d, 0.0) / (_px * 10.0)) * 0.28;")
                sb.appendLine("$pad    float _tint = _hasCustomColor ? _customColor : (0.20 + 0.65 * clamp(0.5 - p.z, 0.0, 1.0));")
                sb.appendLine("$pad    vec3 _fg = _palette(_tint);")
                sb.appendLine("$pad    _drawColor = max(_drawColor, _fg * _fill + _fg * _glow);")
                sb.appendLine("$pad}")
            }
            DrawKind.SOLID -> {
                val denom = formatFloat((checked.maxRepeatCount + 1).toDouble())
                sb.appendLine("$pad{")
                sb.appendLine("$pad    float _tint = _hasCustomColor ? _customColor : (0.14 + 0.72 * clamp(0.5 - p.z, 0.0, 1.0));")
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
            sb.appendLine("        float _r2 = z.x * z.x + z.z * z.z;")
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
        is Expr.NumberLiteral -> dfLiteral(expr.value)
        is Expr.BoolLiteral -> if (expr.value) "true" else "false"
        is Expr.ComplexLiteral -> "vec4(${emitExpr(expr.real, checked)}, ${emitExpr(expr.imag, checked)})"
        is Expr.Var -> mapVarName(expr.name)
        is Expr.Member -> {
            val comp = when (expr.property) {
                "x", "re" -> "xy"
                "y", "im" -> "zw"
                else -> "xy"
            }
            "(${emitExpr(expr.target, checked)}).$comp"
        }
        is Expr.Magnitude -> {
            val innerType = checked.exprTypes[expr.expr]
            val innerCode = emitExpr(expr.expr, checked)
            if (innerType == FloopType.COMPLEX) "_dfCmag($innerCode)" else "_dfAbs($innerCode)"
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
                lt == FloopType.COMPLEX && rt == FloopType.COMPLEX -> "_dfCadd($l, $r)"
                lt == FloopType.COMPLEX && rt == FloopType.SCALAR -> "_dfCadd($l, vec4($r, 0.0, 0.0))"
                lt == FloopType.SCALAR && rt == FloopType.COMPLEX -> "_dfCadd(vec4($l, 0.0, 0.0), $r)"
                else -> "_dfAdd($l, $r)"
            }
            BinaryOp.SUB -> when {
                lt == FloopType.COMPLEX && rt == FloopType.COMPLEX -> "_dfCsub($l, $r)"
                lt == FloopType.COMPLEX && rt == FloopType.SCALAR -> "_dfCsub($l, vec4($r, 0.0, 0.0))"
                lt == FloopType.SCALAR && rt == FloopType.COMPLEX -> "_dfCsub(vec4($l, 0.0, 0.0), $r)"
                else -> "_dfSub($l, $r)"
            }
            BinaryOp.MUL -> when {
                lt == FloopType.COMPLEX && rt == FloopType.COMPLEX -> "_dfCmul($l, $r)"
                lt == FloopType.COMPLEX && rt == FloopType.SCALAR -> "_dfCscale($l, $r)"
                lt == FloopType.SCALAR && rt == FloopType.COMPLEX -> "_dfCscale($r, $l)"
                else -> "_dfMul($l, $r)"
            }
            BinaryOp.DIV -> when {
                lt == FloopType.COMPLEX && rt == FloopType.COMPLEX -> "_dfCdiv($l, $r)"
                lt == FloopType.SCALAR && rt == FloopType.COMPLEX -> "_dfCdiv(vec4($l, 0.0, 0.0), $r)"
                lt == FloopType.COMPLEX && rt == FloopType.SCALAR -> "_dfCscale($l, _dfDiv(vec2(1.0, 0.0), $r))"
                else -> "_dfDiv($l, $r)"
            }
            BinaryOp.POW -> emitPow(expr.right, lt, l, r)
            BinaryOp.EQ -> if (lt == FloopType.BOOL) "(($l) == ($r))" else "_dfEq($l, $r)"
            BinaryOp.NEQ -> if (lt == FloopType.BOOL) "(($l) != ($r))" else "_dfNeq($l, $r)"
            BinaryOp.LT -> "_dfLt($l, $r)"
            BinaryOp.LTE -> "_dfLte($l, $r)"
            BinaryOp.GT -> "_dfGt($l, $r)"
            BinaryOp.GTE -> "_dfGte($l, $r)"
            BinaryOp.AND -> "(($l) && ($r))"
            BinaryOp.OR -> "(($l) || ($r))"
        }
    }

    private fun emitPow(right: Expr, leftType: FloopType, l: String, r: String): String {
        val intExp = (right as? Expr.NumberLiteral)?.value?.let { v ->
            val asInt = v.toInt()
            if (asInt.toDouble() == v && asInt in 0..4) asInt else null
        }
        if (leftType == FloopType.COMPLEX) {
            return when (intExp) {
                0 -> "vec4(1.0, 0.0, 0.0, 0.0)"
                1 -> "($l)"
                2 -> "_dfCsq($l)"
                3 -> "_dfCmul(_dfCsq($l), $l)"
                4 -> "_dfCsq(_dfCsq($l))"
                else -> "_dfCpow($l, $r)"
            }
        }
        return when (intExp) {
            0 -> "vec2(1.0, 0.0)"
            1 -> "($l)"
            2 -> "_dfMul($l, $l)"
            3 -> "_dfMul(_dfMul($l, $l), $l)"
            else -> "vec2(pow(max(abs(($l).x), 1e-12), ($r).x), 0.0)"
        }
    }

    private fun emitCall(expr: Expr.Call, checked: CheckedProgram): String {
        val args = expr.args.map { emitExpr(it, checked) }
        return when (expr.name) {
            "abs", "length" -> {
                val argType = checked.exprTypes[expr.args[0]]
                if (argType == FloopType.COMPLEX) "_dfCmag(${args[0]})" else "_dfAbs(${args[0]})"
            }
            "conj" -> "vec4((${args[0]}).xy, -(${args[0]}).zw)"
            "vec" -> "vec4(${args[0]}, ${args[1]})"
            "dot" -> "_dfDot(${args[0]}, ${args[1]})"
            "sqrt" -> "_dfSqrt(${args[0]})"
            "floor" -> "_dfFloor(${args[0]})"
            "ceil" -> "(-_dfFloor(-(${args[0]})))"
            "fract" -> "_dfFract(${args[0]})"
            "min" -> "_dfMin(${args[0]}, ${args[1]})"
            "max" -> "_dfMax(${args[0]}, ${args[1]})"
            "clamp" -> "_dfClamp(${args[0]}, ${args[1]}, ${args[2]})"
            "mod" -> "_dfSub(${args[0]}, _dfMul(${args[1]}, _dfFloor(_dfDiv(${args[0]}, ${args[1]}))))"
            "mix" -> "_dfAdd(${args[0]}, _dfMul(_dfSub(${args[1]}, ${args[0]}), ${args[2]}))"
            "sign" -> "vec2(sign((${args[0]}).x), 0.0)"
            "sin", "cos", "tan", "exp", "log" -> "vec2(${expr.name}((${args[0]}).x), 0.0)"
            "pow" -> "vec2(pow(max(abs((${args[0]}).x), 1e-12), (${args[1]}).x), 0.0)"
            "atan" -> if (args.size == 2) {
                "vec2(atan((${args[0]}).x, (${args[1]}).x), 0.0)"
            } else {
                "vec2(atan((${args[0]}).x), 0.0)"
            }
            "smoothstep" -> "vec2(smoothstep((${args[0]}).x, (${args[1]}).x, (${args[2]}).x), 0.0)"
            else -> "vec2(0.0)"
        }
    }

    private fun mapVarName(name: String): String = when (name) {
        "p" -> "p"
        "z" -> "z"
        "s" -> "s"
        "i" -> "vec2(_i, 0.0)"
        "t" -> "vec2(u_time, 0.0)"
        "pi" -> "_DF_PI"
        "tau" -> "_DF_TAU"
        else -> "v_$name"
    }

    private fun dfGlslType(type: FloopType): String = when (type) {
        FloopType.SCALAR -> "vec2"
        FloopType.COMPLEX -> "vec4"
        FloopType.BOOL -> "bool"
    }

    private fun dfLiteral(value: Double): String {
        val (hi, lo) = splitDouble(value)
        return "vec2(${formatFloat(hi.toDouble())}, ${formatFloat(lo.toDouble())})"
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
        fun splitDouble(value: Double): Pair<Float, Float> {
            val hi = value.toFloat()
            val lo = (value - hi.toDouble()).toFloat()
            return hi to lo
        }
    }
}
