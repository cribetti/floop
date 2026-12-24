package com.ribetti.floop.lang

import com.ribetti.floop.presets.FractalPresets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Reference AST interpreter used in unit tests to mathematically verify every
 * built-in Floop fractal program (Mandelbrot, Julia, Cantor Set, Cantor Dust,
 * Koch Curve, Koch Snowflake, Sierpinski Triangle, Sierpinski Carpet, Burning Ship,
 * Tricorn, and Newton) at key coordinates.
 */
class FractalMathVerificationTest {

    private data class Complex(val x: Double, val y: Double)

    private data class EvalResult(
        val escaped: Boolean,
        val iter: Double,
        val z: Complex,
        val s: Double,
        val distance: Double?,
    )

    private fun evalPreset(presetId: String, px: Double, py: Double): EvalResult {
        val compiled = (FloopCompiler.compile(FractalPresets.byId(presetId).source) as CompileResult.Success).program
        return evalProgram(compiled.checked.program, px, py)
    }

    private fun evalSource(source: String, px: Double, py: Double): EvalResult {
        val compiled = (FloopCompiler.compile(source) as CompileResult.Success).program
        return evalProgram(compiled.checked.program, px, py)
    }

    private fun evalProgram(program: Program, px: Double, py: Double): EvalResult {
        val p = Complex(px, py)
        var z = p
        var s = 1.0
        var i = 0.0
        var escaped = false
        var escapeIter = -1.0
        var distance: Double? = null

        val env = mutableMapOf<String, Any>()

        fun evalExpr(expr: Expr): Any = when (expr) {
            is Expr.NumberLiteral -> expr.value
            is Expr.BoolLiteral -> expr.value
            is Expr.ComplexLiteral -> Complex(evalExpr(expr.real) as Double, evalExpr(expr.imag) as Double)
            is Expr.Var -> when (expr.name) {
                "p" -> p
                "z" -> z
                "s" -> s
                "i" -> i
                "t" -> 0.0
                "pi" -> PI
                "tau" -> 2.0 * PI
                else -> env[expr.name] ?: error("Missing var ${expr.name}")
            }
            is Expr.Member -> {
                val c = evalExpr(expr.target) as Complex
                when (expr.property) {
                    "x", "re" -> c.x
                    "y", "im" -> c.y
                    else -> error("Bad component ${expr.property}")
                }
            }
            is Expr.Magnitude -> when (val v = evalExpr(expr.expr)) {
                is Complex -> hypot(v.x, v.y)
                is Double -> abs(v)
                else -> error("Bad magnitude")
            }
            is Expr.Unary -> when (expr.op) {
                UnaryOp.NEG -> when (val v = evalExpr(expr.operand)) {
                    is Complex -> Complex(-v.x, -v.y)
                    is Double -> -v
                    else -> error("Bad neg")
                }
                UnaryOp.NOT -> !(evalExpr(expr.operand) as Boolean)
            }
            is Expr.Binary -> {
                when (expr.op) {
                    BinaryOp.AND -> (evalExpr(expr.left) as Boolean) && (evalExpr(expr.right) as Boolean)
                    BinaryOp.OR -> (evalExpr(expr.left) as Boolean) || (evalExpr(expr.right) as Boolean)
                    else -> {
                        val l = evalExpr(expr.left)
                        val r = evalExpr(expr.right)
                        when (expr.op) {
                            BinaryOp.ADD -> add(l, r)
                            BinaryOp.SUB -> sub(l, r)
                            BinaryOp.MUL -> mul(l, r)
                            BinaryOp.DIV -> div(l, r)
                            BinaryOp.POW -> powVal(l, r as Double)
                            BinaryOp.EQ -> l == r
                            BinaryOp.NEQ -> l != r
                            BinaryOp.LT -> (l as Double) < (r as Double)
                            BinaryOp.LTE -> (l as Double) <= (r as Double)
                            BinaryOp.GT -> (l as Double) > (r as Double)
                            BinaryOp.GTE -> (l as Double) >= (r as Double)
                            else -> error("Unreachable")
                        }
                    }
                }
            }
            is Expr.Call -> {
                val args = expr.args.map { evalExpr(it) }
                when (expr.name) {
                    "abs", "length" -> when (val v = args[0]) {
                        is Complex -> hypot(v.x, v.y)
                        is Double -> abs(v)
                        else -> error("Bad abs")
                    }
                    "conj" -> (args[0] as Complex).let { Complex(it.x, -it.y) }
                    "vec" -> Complex(args[0] as Double, args[1] as Double)
                    "dot" -> {
                        val a = args[0] as Complex
                        val b = args[1] as Complex
                        a.x * b.x + a.y * b.y
                    }
                    "sin" -> sin(args[0] as Double)
                    "cos" -> cos(args[0] as Double)
                    "tan" -> tan(args[0] as Double)
                    "sqrt" -> sqrt(args[0] as Double)
                    "exp" -> exp(args[0] as Double)
                    "log" -> ln(args[0] as Double)
                    "floor" -> floor(args[0] as Double)
                    "ceil" -> ceil(args[0] as Double)
                    "fract" -> (args[0] as Double).let { it - floor(it) }
                    "sign" -> sign(args[0] as Double)
                    "min" -> min(args[0] as Double, args[1] as Double)
                    "max" -> max(args[0] as Double, args[1] as Double)
                    "pow" -> (args[0] as Double).pow(args[1] as Double)
                    "atan" -> if (args.size == 2) atan2(args[0] as Double, args[1] as Double) else kotlin.math.atan(args[0] as Double)
                    "clamp" -> (args[0] as Double).coerceIn(args[1] as Double, args[2] as Double)
                    else -> error("Unsupported call ${expr.name}")
                }
            }
        }

        fun execBlock(stmts: List<Stmt>, inLoop: Boolean): Boolean {
            for (stmt in stmts) {
                when (stmt) {
                    is Stmt.View, is Stmt.Palette, is Stmt.Color,
                    is Stmt.FnDecl, is Stmt.Return, is Stmt.CallStmt -> Unit
                    is Stmt.Assign -> {
                        val v = evalExpr(stmt.value)
                        when (stmt.name) {
                            "z" -> z = if (v is Double) Complex(v, 0.0) else v as Complex
                            "s" -> s = v as Double
                            else -> env[stmt.name] = v
                        }
                    }
                    is Stmt.Repeat -> {
                        if (inLoop || !escaped) {
                            for (k in 0 until stmt.count) {
                                i = k.toDouble()
                                val broke = execBlock(stmt.body, inLoop = true)
                                if (broke) break
                            }
                        }
                    }
                    is Stmt.If -> {
                        val cond = evalExpr(stmt.condition) as Boolean
                        val branch = if (cond) stmt.thenBranch else stmt.elseBranch
                        if (branch != null) {
                            if (execBlock(branch, inLoop)) return true
                        }
                    }
                    is Stmt.Mirror -> {
                        z = when (stmt.axis) {
                            MirrorAxis.X -> Complex(abs(z.x), z.y)
                            MirrorAxis.Y -> Complex(z.x, abs(z.y))
                            MirrorAxis.XY -> Complex(abs(z.x), abs(z.y))
                        }
                    }
                    is Stmt.Fold -> {
                        val deg = evalExpr(stmt.angleDegrees) as Double
                        val rad = Math.toRadians(deg)
                        val nx = cos(rad)
                        val ny = sin(rad)
                        val d = max(0.0, z.x * nx + z.y * ny)
                        z = Complex(z.x - 2.0 * d * nx, z.y - 2.0 * d * ny)
                    }
                    is Stmt.Scale -> {
                        val f = evalExpr(stmt.factor) as Double
                        z = Complex(z.x * f, z.y * f)
                        s *= abs(f)
                    }
                    is Stmt.Rotate -> {
                        val rad = Math.toRadians(evalExpr(stmt.angleDegrees) as Double)
                        val c = cos(rad)
                        val sn = sin(rad)
                        z = Complex(c * z.x - sn * z.y, sn * z.x + c * z.y)
                    }
                    is Stmt.Escape -> {
                        val cond = evalExpr(stmt.condition) as Boolean
                        if (inLoop) {
                            if (cond) {
                                escaped = true
                                escapeIter = i
                                return true
                            }
                        } else if (!escaped && cond) {
                            escaped = true
                            escapeIter = -1.0
                        }
                    }
                    is Stmt.Draw -> {
                        if (!escaped) {
                            distance = when (stmt.kind) {
                                DrawKind.SEGMENT -> {
                                    val h = (evalExpr(stmt.size!!) as Double) * 0.5
                                    hypot(z.x - z.x.coerceIn(-h, h), z.y) / s
                                }
                                DrawKind.DISK -> {
                                    val r = evalExpr(stmt.size!!) as Double
                                    (hypot(z.x, z.y) - r) / s
                                }
                                DrawKind.BOX -> {
                                    val h = evalExpr(stmt.size!!) as Double
                                    val qx = abs(z.x) - h
                                    val qy = abs(z.y) - h
                                    (hypot(max(qx, 0.0), max(qy, 0.0)) + min(max(qx, qy), 0.0)) / s
                                }
                                DrawKind.SOLID -> 0.0
                            }
                        }
                    }
                }
            }
            return false
        }

        execBlock(program.statements, inLoop = false)
        return EvalResult(escaped, escapeIter, z, s, distance)
    }

    private fun toComplex(v: Any): Complex = when (v) {
        is Complex -> v
        is Double -> Complex(v, 0.0)
        else -> error("Not numeric")
    }

    private fun add(a: Any, b: Any): Any = if (a is Double && b is Double) a + b else {
        val ca = toComplex(a)
        val cb = toComplex(b)
        Complex(ca.x + cb.x, ca.y + cb.y)
    }

    private fun sub(a: Any, b: Any): Any = if (a is Double && b is Double) a - b else {
        val ca = toComplex(a)
        val cb = toComplex(b)
        Complex(ca.x - cb.x, ca.y - cb.y)
    }

    private fun mul(a: Any, b: Any): Any = when {
        a is Double && b is Double -> a * b
        a is Complex && b is Complex -> Complex(a.x * b.x - a.y * b.y, a.x * b.y + a.y * b.x)
        a is Complex && b is Double -> Complex(a.x * b, a.y * b)
        a is Double && b is Complex -> Complex(a * b.x, a * b.y)
        else -> error("Bad mul")
    }

    private fun div(a: Any, b: Any): Any = when {
        a is Double && b is Double -> a / b
        a is Complex && b is Double -> Complex(a.x / b, a.y / b)
        else -> {
            val ca = toComplex(a)
            val cb = toComplex(b)
            val d = max(cb.x * cb.x + cb.y * cb.y, 1e-12)
            Complex((ca.x * cb.x + ca.y * cb.y) / d, (ca.y * cb.x - ca.x * cb.y) / d)
        }
    }

    private fun powVal(a: Any, k: Double): Any = when (a) {
        is Double -> a.pow(k)
        is Complex -> {
            val r2 = a.x * a.x + a.y * a.y
            if (r2 < 1e-18) Complex(0.0, 0.0) else {
                val r = r2.pow(0.5 * k)
                val ang = atan2(a.y, a.x) * k
                Complex(r * cos(ang), r * sin(ang))
            }
        }
        else -> error("Bad pow")
    }

    @Test
    fun verifyMandelbrotSet() {
        assertFalse("Origin (0, 0) is inside Mandelbrot", evalPreset("mandelbrot", 0.0, 0.0).escaped)
        assertFalse("Period-2 bulb (-1, 0) is inside Mandelbrot", evalPreset("mandelbrot", -1.0, 0.0).escaped)
        assertTrue("(2, 0) escapes immediately", evalPreset("mandelbrot", 2.0, 0.0).escaped)
        assertTrue("(0.5, 0) escapes", evalPreset("mandelbrot", 0.5, 0.0).escaped)
    }

    @Test
    fun verifyJuliaSet() {
        assertTrue("(2, 2) escapes quickly in Julia", evalPreset("julia", 2.0, 2.0).escaped)
        val nearOrigin = evalPreset("julia", 0.0, 0.0)
        assertTrue("Origin stays bounded or escapes slowly for c=(-0.7269, 0.1889)", !nearOrigin.escaped || nearOrigin.iter > 10)
    }

    @Test
    fun verifyCantorSetClassicGenerations() {
        // Row 0 (top bar, y = 0.46 -> (0.5 - y)*7 = 0.28 -> row 0, fract 0.28 <= 0.72): unbroken bar across [-0.5, 0.5]
        assertFalse("Row 0 center survives", evalPreset("cantor_set", 0.0, 0.46).escaped)
        assertFalse("Row 0 outer survives", evalPreset("cantor_set", 0.45, 0.46).escaped)

        // Row 1 (y = 0.32 -> (0.5 - y)*7 = 1.26 -> row 1, fract 0.26 <= 0.72): middle third removed
        assertTrue("Row 1 center (0) removed", evalPreset("cantor_set", 0.0, 0.32).escaped)
        assertFalse("Row 1 left third (-0.35) survives", evalPreset("cantor_set", -0.35, 0.32).escaped)
        assertFalse("Row 1 right third (+0.35) survives", evalPreset("cantor_set", 0.35, 0.32).escaped)

        // Row 2 (y = 0.18 -> (0.5 - y)*7 = 2.24 -> row 2): middle of right third (x = 1/3) removed!
        assertTrue("Row 2 x=1/3 removed", evalPreset("cantor_set", 1.0 / 3.0, 0.18).escaped)
        assertFalse("Row 2 x=0.48 survives", evalPreset("cantor_set", 0.48, 0.18).escaped)
    }

    @Test
    fun verifyCantorDust2D() {
        assertTrue("Center (0,0) carved out", evalPreset("cantor_dust", 0.0, 0.0).escaped)
        assertTrue("Horizontal middle third (0.4, 0) carved out", evalPreset("cantor_dust", 0.4, 0.0).escaped)
        assertTrue("Vertical middle third (0, 0.4) carved out", evalPreset("cantor_dust", 0.0, 0.4).escaped)
        assertFalse("Corner dust (0.499, 0.499) survives", evalPreset("cantor_dust", 0.499, 0.499).escaped)
        assertFalse("Opposite corner (-0.499, -0.499) survives", evalPreset("cantor_dust", -0.499, -0.499).escaped)
    }

    @Test
    fun verifyKochCurveExactDistance() {
        // Test 1st-iteration Koch curve exact Euclidean distance
        val koch1 = """
            repeat 1 {
                mirror x
                z = z - (1/6, 0)
                fold 150
                z = z - (1/6, 0)
                scale 3
            }
            draw segment 1.0
        """.trimIndent()
        val peakY = sqrt(3.0) / 6.0
        assertEquals(0.0, evalSource(koch1, -0.5, 0.0).distance!!, 1e-6)
        assertEquals(0.0, evalSource(koch1, 0.5, 0.0).distance!!, 1e-6)
        assertEquals(0.0, evalSource(koch1, 1.0 / 6.0, 0.0).distance!!, 1e-6)
        assertEquals(0.0, evalSource(koch1, 0.0, peakY).distance!!, 1e-6)
        // Exact altitude from (0, 0) to sloped side is sqrt(3)/12
        assertEquals(sqrt(3.0) / 12.0, evalSource(koch1, 0.0, 0.0).distance!!, 1e-6)

        // Full 7-iteration Koch preset: endpoints and peak stay on the curve
        assertEquals(0.0, evalPreset("koch_curve", 0.5, 0.0).distance!!, 1e-5)
        assertEquals(0.0, evalPreset("koch_curve", -0.5, 0.0).distance!!, 1e-5)
        assertEquals(0.0, evalPreset("koch_curve", 0.0, peakY).distance!!, 1e-5)
    }

    @Test
    fun verifyKochSnowflakeSymmetry() {
        val r = sqrt(3.0) / 6.0
        // All 3 original triangle vertices lie on the Koch snowflake boundary
        assertEquals(0.0, evalPreset("koch_snowflake", 0.5, r).distance!!, 1e-4)
        assertEquals(0.0, evalPreset("koch_snowflake", -0.5, r).distance!!, 1e-4)
        assertEquals(0.0, evalPreset("koch_snowflake", 0.0, -2.0 * r).distance!!, 1e-4)
        // Center of snowflake is clearly away from the boundary
        assertTrue(evalPreset("koch_snowflake", 0.0, 0.0).distance!! > 0.25)
    }

    @Test
    fun verifySierpinskiTriangle() {
        val topDist = evalPreset("sierpinski_triangle", 0.0, 0.57735).distance!!
        val rightDist = evalPreset("sierpinski_triangle", 0.5, -0.288675).distance!!
        val leftDist = evalPreset("sierpinski_triangle", -0.5, -0.288675).distance!!
        val holeDist = evalPreset("sierpinski_triangle", 0.0, 0.0).distance!!

        assertTrue("Top vertex inside gasket (dist=$topDist)", topDist <= 0.001)
        assertTrue("Right vertex inside gasket (dist=$rightDist)", rightDist <= 0.001)
        assertTrue("Left vertex inside gasket (dist=$leftDist)", leftDist <= 0.001)
        assertTrue("Center hole outside gasket (dist=$holeDist)", holeDist > 0.05)
    }

    @Test
    fun verifySierpinskiCarpet() {
        assertTrue("Center (0, 0) carved out", evalPreset("sierpinski_carpet", 0.0, 0.0).escaped)
        assertTrue("Sub-square center (1/3, 0) carved out", evalPreset("sierpinski_carpet", 1.0 / 3.0, 0.0).escaped)
        assertFalse("Outer corner (0.499, 0.499) survives", evalPreset("sierpinski_carpet", 0.499, 0.499).escaped)
    }

    @Test
    fun verifyNewtonFractalRoots() {
        val res = evalSource("newton(3, 48)", 1.1, 0.1)
        assertTrue("Converges near root 1+0i", res.escaped)
        assertEquals(1.0, res.z.x, 1e-3)
        assertEquals(0.0, res.z.y, 1e-3)

        val res2 = evalSource("newton(3, 48)", -0.6, 0.9)
        assertTrue("Converges near root -0.5 + i*sqrt(3)/2", res2.escaped)
        assertEquals(-0.5, res2.z.x, 1e-3)
        assertEquals(sqrt(3.0) / 2.0, res2.z.y, 1e-3)

        val res5 = evalPreset("newton", 1.05, 0.05)
        assertTrue("5th-degree Newton converges near 1+0i", res5.escaped)
        assertEquals(1.0, res5.z.x, 1e-3)
    }

    @Test
    fun verifyVicsekAndComplexExpStdlib() {
        // Vicsek keeps center and 4 corners, carves 4 side middles
        assertFalse("Center (0, 0) survives in Vicsek", evalSource("vicsek(5)", 0.0, 0.0).escaped)
        assertFalse("Corner (0.49, 0.49) survives in Vicsek", evalSource("vicsek(5)", 0.49, 0.49).escaped)
        assertTrue("Side middle (0.4, 0.0) carved out in Vicsek", evalSource("vicsek(5)", 0.4, 0.0).escaped)
        assertTrue("Top middle (0.0, 0.4) carved out in Vicsek", evalSource("vicsek(5)", 0.0, 0.4).escaped)

        // Euler's identity via stdlib cexp((0, pi)) == (-1, 0)
        val euler = evalSource("z = cexp((0, pi))", 0.0, 0.0)
        assertEquals(-1.0, euler.z.x, 1e-6)
        assertEquals(0.0, euler.z.y, 1e-6)
    }

    @Test
    fun verifyBurningShipAndTricorn() {
        assertFalse("Origin stays inside Burning Ship", evalPreset("burning_ship", 0.0, 0.0).escaped)
        assertTrue("(2, 2) escapes Burning Ship", evalPreset("burning_ship", 2.0, 2.0).escaped)
        assertFalse("Origin stays inside Tricorn", evalPreset("tricorn", 0.0, 0.0).escaped)
        assertTrue("(2, 2) escapes Tricorn", evalPreset("tricorn", 2.0, 2.0).escaped)
    }
}
