package com.ribetti.floop.lang

/**
 * Built-in Floop Standard Library written in Floop itself.
 * Every function is automatically available in user programs and can be called with
 * defaults (e.g. `koch()`, `cantor()`, `julia()`, `mandelbrot()`) or custom parameters,
 * composed with transforms (`rotate`, `scale`, `mirror`, `fold`), or overridden by user `fn`.
 */
object FloopStdlib {

    const val DEFAULT_ITERATIONS: Int = 256

    val SOURCE: String = """
        # --- Complex Math Helpers ---
        fn cexp(w) = exp(w.x) * (cos(w.y), sin(w.y))
        fn csin(w) = (sin(w.x) * (exp(w.y) + exp(-w.y)) * 0.5, cos(w.x) * (exp(w.y) - exp(-w.y)) * 0.5)
        fn ccos(w) = (cos(w.x) * (exp(w.y) + exp(-w.y)) * 0.5, -sin(w.x) * (exp(w.y) - exp(-w.y)) * 0.5)
        fn cabs(w) = (abs(w.x), abs(w.y))
        fn circle_invert(w, r = 1.0) = w * (r * r / max(dot(w, w), 0.000001))

        # --- Escape-Time & Complex Dynamical Fractals ---
        fn mandelbrot(iter = $DEFAULT_ITERATIONS, bailout = 2) {
            view -0.5 0.0 2.6
            z = (0, 0)
            repeat iter {
                z = z^2 + p
                escape |z| > bailout
            }
            palette inferno
        }

        fn multibrot(power = 3, iter = $DEFAULT_ITERATIONS, bailout = 2) {
            view 0.0 0.0 2.8
            z = (0, 0)
            repeat iter {
                z = z^power + p
                escape |z| > bailout
            }
            palette plasma
        }

        fn julia(c = (-0.7269, 0.1889), iter = $DEFAULT_ITERATIONS, bailout = 2) {
            view 0.0 0.0 2.8
            repeat iter {
                z = z^2 + c
                escape |z| > bailout
            }
            palette ocean
        }

        fn burning_ship(iter = $DEFAULT_ITERATIONS, bailout = 2) {
            view -0.45 -0.5 3.2
            z = (0, 0)
            repeat iter {
                mirror xy
                z = z^2 + p
                escape |z| > bailout
            }
            palette fire
        }

        fn tricorn(iter = $DEFAULT_ITERATIONS, bailout = 2) {
            view -0.25 0.0 3.0
            z = (0, 0)
            repeat iter {
                z = conj(z)^2 + p
                escape |z| > bailout
            }
            palette plasma
        }

        fn celtic(iter = $DEFAULT_ITERATIONS, bailout = 2) {
            view -0.4 0.0 2.8
            z = (0, 0)
            repeat iter {
                w = z^2
                z = (abs(w.x), w.y) + p
                escape |z| > bailout
            }
            palette ocean
        }

        fn newton(power = 3, iter = 48) {
            view 0.0 0.0 3.0
            repeat iter {
                d = (z^power - 1) / (power * z^(power - 1))
                z = z - d
                escape |d| < 0.0005
            }
            color (atan(z.y, z.x) / tau + 0.5) - i * 0.015
            palette neon
        }

        fn phoenix(c = (0.5667, 0.0), q = (-0.5, 0.0), iter = $DEFAULT_ITERATIONS) {
            view 0.0 0.0 3.0
            z = (z.y, z.x)
            prev = (0, 0)
            repeat iter {
                next = z^2 + c + q * prev
                prev = z
                z = next
                escape |z| > 2
            }
            palette sunset
        }

        # --- "The Beauty of Fractals" Classics (Peitgen & Richter) ---
        fn douady_rabbit(iter = $DEFAULT_ITERATIONS) {
            julia((-0.122561, 0.744862), iter)
            palette gold
        }

        fn san_marco(iter = $DEFAULT_ITERATIONS) {
            julia((-0.75, 0.0), iter)
            palette ocean
        }

        fn siegel_disk(iter = 160) {
            julia((-0.390541, -0.586788), iter)
            palette sunset
        }

        fn dendrite(iter = $DEFAULT_ITERATIONS) {
            julia((0.0, 1.0), iter)
            palette ice
        }

        fn logistic(iter = $DEFAULT_ITERATIONS, bailout = 4) {
            view 1.0 0.0 6.2
            z = (0.5, 0)
            repeat iter {
                z = p * z * (1 - z)
                escape |z| > bailout
            }
            palette fire
        }

        fn newton_cubic(iter = 64) {
            view 0.0 0.0 4.2
            z = (0, 0)
            repeat iter {
                d = (z^3 + (p - 1) * z - p) / (3 * z^2 + p - 1)
                z = z - d
                if |d| < 0.0005 {
                    color (atan(z.y, z.x) / tau + 0.5) - i * 0.012
                    escape true
                }
            }
            palette neon
        }

        fn newton_relaxed(power = 3, a = (1.5, 0.25), iter = 64) {
            view 0.0 0.0 3.2
            repeat iter {
                d = a * (z^power - 1) / (power * z^(power - 1))
                z = z - d
                if |d| < 0.0005 {
                    color (atan(z.y, z.x) / tau + 0.5) - i * 0.014
                    escape true
                }
            }
            palette plasma
        }

        fn halley(power = 3, iter = 48) {
            view 0.0 0.0 3.0
            repeat iter {
                f = z^power - 1
                df = power * z^(power - 1)
                ddf = power * (power - 1) * z^(power - 2)
                d = (2 * f * df) / (2 * df^2 - f * ddf)
                z = z - d
                if |d| < 0.0005 {
                    color (atan(z.y, z.x) / tau + 0.5) - i * 0.018
                    escape true
                }
            }
            palette ocean
        }

        fn nova(power = 3, a = (1.0, 0.0), iter = 64) {
            view 0.0 0.0 3.2
            z = (1, 0)
            repeat iter {
                d = a * (z^power - 1) / (power * z^(power - 1)) - p
                z = z - d
                escape |d| < 0.0005
            }
            palette inferno
        }

        fn volterra_lotka(h = 0.9, iter = 96) {
            view 0.7 0.5 2.6
            repeat iter {
                nx = (1 + h) * z.x - h * z.x * z.x - h * z.x * z.y
                ny = (1 - h) * z.y + h * z.x * z.y
                z = (nx, ny)
                escape |z| > 4
            }
            palette ocean
        }

        fn rational_map(c = (-0.025, 0.0), power = 2, iter = 96, bailout = 4) {
            view 0.0 0.0 3.2
            repeat iter {
                escape |z| > bailout || |z| < 0.0005
                z = z^power + c / (z^power)
            }
            palette plasma
        }

        fn magnet1(iter = 96) {
            view 1.0 0.0 4.6
            z = (0, 0)
            repeat iter {
                z = ((z^2 + p - 1) / (2 * z + p - 2))^2
                if |z| > 50 {
                    color 0.08 + i * 0.022
                    escape true
                }
                if |z - 1| < 0.0005 {
                    color 0.58 + i * 0.016
                    escape true
                }
            }
            palette sunset
        }

        fn magnet2(iter = 96) {
            view 0.8 0.0 4.2
            z = (0, 0)
            q = (p - 1) * (p - 2)
            repeat iter {
                num = z^3 + 3 * (p - 1) * z + q
                den = 3 * z^2 + 3 * (p - 2) * z + q + 1
                z = (num / den)^2
                if |z| > 50 {
                    color 0.06 + i * 0.024
                    escape true
                }
                if |z - 1| < 0.0005 {
                    color 0.55 + i * 0.018
                    escape true
                }
            }
            palette gold
        }

        fn ising_julia(c = (1.5, 0.7), iter = 96) {
            view 0.0 0.0 3.6
            repeat iter {
                z = ((z^2 + c - 1) / (2 * z + c - 2))^2
                if |z| > 50 {
                    color 0.08 + i * 0.022
                    escape true
                }
                if |z - 1| < 0.0005 {
                    color 0.56 + i * 0.016
                    escape true
                }
            }
            palette gold
        }

        fn sin_julia(c = (1.0, 0.35), iter = 64) {
            view 0.0 0.0 6.5
            repeat iter {
                escape |z.y| > 12
                z = c * csin(z)
            }
            palette gold
        }

        fn cos_julia(c = (1.0, 0.45), iter = 64) {
            view 0.0 0.0 6.5
            repeat iter {
                escape |z.y| > 12
                z = c * ccos(z)
            }
            palette inferno
        }

        fn exp_julia(c = (0.42, 0.0), iter = 64) {
            view 1.5 0.0 8.0
            repeat iter {
                escape z.x > 12
                z = c * cexp(z)
            }
            palette fire
        }

        fn barnsley(c = (0.6, 1.2), iter = $DEFAULT_ITERATIONS, bailout = 4) {
            view 0.0 0.0 3.6
            repeat iter {
                if z.x >= 0 {
                    z = (z - 1) * c
                } else {
                    z = (z + 1) * c
                }
                escape |z| > bailout
            }
            palette ice
        }

        fn spider(iter = $DEFAULT_ITERATIONS, bailout = 2) {
            view -0.4 0.0 3.6
            w = p
            repeat iter {
                z = z^2 + w
                w = w * 0.5 + z
                escape |z| > bailout
            }
            palette sunset
        }

        # --- KIFS Curves & Geometric Fractals ---
        fn koch_fold(depth = 7) {
            repeat depth {
                mirror x
                z = z - (1/6, 0)
                fold 150
                z = z - (1/6, 0)
                scale 3
            }
        }

        fn koch(depth = 7) {
            view 0.0 0.12 1.25
            koch_fold(depth)
            draw segment 1.0
            palette ice
        }

        fn koch_snowflake(depth = 7) {
            view 0.0 0.0 1.5
            mirror x
            fold 300
            z = z - (0, 0.288675)
            koch_fold(depth)
            draw segment 1.0
            palette ice
        }

        fn koch_antisnowflake(depth = 7) {
            view 0.0 0.0 1.5
            mirror x
            fold 300
            z = z - (0, 0.288675)
            z = (z.x, -z.y)
            koch_fold(depth)
            draw segment 1.0
            palette neon
        }

        fn sierpinski(depth = 10) {
            view 0.0 0.08 1.5
            repeat depth {
                mirror x
                fold 300
                scale 2
                z = z - (0, 0.57735)
            }
            draw disk 0.58
            palette sunset
        }

        fn apollonian(depth = 10) {
            view 0.0 0.0 3.2
            repeat depth {
                z = z - 2.0 * (floor(z.x * 0.5 + 0.5), floor(z.y * 0.5 + 0.5))
                k = 1.05 / max(dot(z, z), 0.0001)
                scale k
            }
            draw disk 0.32
            palette gold
        }

        # --- Recursive Subdivision / Carved Sets ---
        fn cantor(rows = 7) {
            view 0.0 0.0 1.35
            escape |z.x| > 0.5 || |z.y| > 0.5
            row = floor((0.5 - z.y) * rows)
            escape fract((0.5 - z.y) * rows) > 0.72
            repeat rows {
                if i < row {
                    mirror x
                    z = (z.x * 3, z.y)
                    escape z.x < 0.5
                    z = z - (1, 0)
                }
            }
            draw solid
            palette neon
        }

        fn cantor_dust(depth = 6) {
            view 0.0 0.0 1.35
            escape |z.x| > 0.5 || |z.y| > 0.5
            repeat depth {
                mirror xy
                scale 3
                escape z.x < 0.5 || z.y < 0.5
                z = z - (1, 1)
            }
            draw solid
            palette gold
        }

        fn carpet(depth = 6) {
            view 0.0 0.0 1.35
            escape |z.x| > 0.5 || |z.y| > 0.5
            repeat depth {
                mirror xy
                scale 3
                escape z.x < 0.5 && z.y < 0.5
                if z.x > 0.5 { z = z - (1, 0) }
                if z.y > 0.5 { z = z - (0, 1) }
            }
            draw solid
            palette plasma
        }

        fn vicsek(depth = 6) {
            view 0.0 0.0 1.35
            escape |z.x| > 0.5 || |z.y| > 0.5
            repeat depth {
                mirror xy
                scale 3
                escape (z.x < 0.5 && z.y >= 0.5) || (z.x >= 0.5 && z.y < 0.5)
                if z.x >= 0.5 { z = z - (1, 1) }
            }
            draw solid
            palette ice
        }
    """.trimIndent()

    val functions: Map<String, Stmt.FnDecl> by lazy {
        val (tokens, lexErrors) = Lexer(SOURCE).tokenize()
        check(lexErrors.isEmpty()) { "Stdlib lex errors: $lexErrors" }
        val (program, parseErrors) = Parser(tokens).parse()
        check(parseErrors.isEmpty()) { "Stdlib parse errors: $parseErrors" }
        program.statements
            .filterIsInstance<Stmt.FnDecl>()
            .associateBy { it.name }
    }
}
