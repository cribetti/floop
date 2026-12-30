package com.ribetti.floop.presets

data class FractalPreset(
    val id: String,
    val title: String,
    val subtitle: String,
    val source: String,
)

object FractalPresets {
    val all: List<FractalPreset> = listOf(
        FractalPreset(
            id = "mandelbrot",
            title = "Mandelbrot",
            subtitle = "mandelbrot(128)",
            source = """
                # Mandelbrot Set — built-in stdlib call
                mandelbrot(128)
                palette inferno
            """.trimIndent(),
        ),
        FractalPreset(
            id = "mandelbrot_deep",
            title = "Deep Zoom",
            subtitle = "DF64 @ 100,000x",
            source = """
                # Seahorse Valley @ ~100,000x (Auto DF64 — pinch out to switch back to FP32!)
                view -0.74364388703715 0.13182590420533 0.000025
                mandelbrot(384)
                palette inferno
            """.trimIndent(),
        ),
        FractalPreset(
            id = "julia",
            title = "Julia",
            subtitle = "touch Mandelbrot silhouette",
            source = """
                # Julia Explorer — touch or drag on the Mandelbrot silhouette to pick c; pinch to zoom silhouette
                julia((-0.7269, 0.1889), 128)
                palette ocean
            """.trimIndent(),
        ),
        FractalPreset(
            id = "julia_live",
            title = "Julia Live",
            subtitle = "animated GPU orbit",
            source = """
                # Real-time animated Julia orbit using GPU time `t`
                c = (0.7885 * cos(t * 0.45), 0.7885 * sin(t * 0.45))
                julia(c, 100)
                palette inferno
            """.trimIndent(),
        ),
        FractalPreset(
            id = "douady_rabbit",
            title = "Douady Rabbit",
            subtitle = "douady_rabbit()",
            source = """
                # Douady's Rabbit (The Beauty of Fractals, Map 34)
                douady_rabbit(128)
                palette gold
            """.trimIndent(),
        ),
        FractalPreset(
            id = "san_marco",
            title = "San Marco",
            subtitle = "san_marco()",
            source = """
                # San Marco Basilica Julia Set (The Beauty of Fractals, Map 32)
                san_marco(128)
                palette ocean
            """.trimIndent(),
        ),
        FractalPreset(
            id = "siegel_disk",
            title = "Siegel Disk",
            subtitle = "siegel_disk()",
            source = """
                # Golden-Mean Siegel Disk (The Beauty of Fractals, Map 41)
                siegel_disk(160)
                palette sunset
            """.trimIndent(),
        ),
        FractalPreset(
            id = "dendrite",
            title = "Dendrite",
            subtitle = "dendrite()",
            source = """
                # Misiurewicz Dendrite c = i (The Beauty of Fractals, Map 35)
                dendrite(128)
                palette ice
            """.trimIndent(),
        ),
        FractalPreset(
            id = "logistic",
            title = "Verhulst",
            subtitle = "logistic(128)",
            source = """
                # Complex Verhulst / Logistic Map (The Beauty of Fractals, Ch. 2)
                logistic(128)
                palette fire
            """.trimIndent(),
        ),
        FractalPreset(
            id = "newton_cubic",
            title = "Newton Cubic",
            subtitle = "newton_cubic(64)",
            source = """
                # Cubic Newton Parameter Space — hidden Mandelbrot islands (Ch. 6)
                newton_cubic(64)
                palette neon
            """.trimIndent(),
        ),
        FractalPreset(
            id = "newton_relaxed",
            title = "Relaxed Newton",
            subtitle = "newton_relaxed()",
            source = """
                # Complex-Relaxed Newton's Method (The Beauty of Fractals, Ch. 6)
                newton_relaxed(3, (1.5, 0.25), 64)
                palette plasma
            """.trimIndent(),
        ),
        FractalPreset(
            id = "halley",
            title = "Halley",
            subtitle = "halley(3, 48)",
            source = """
                # Halley's Third-Order Root-Finding Fractal
                halley(3, 48)
                palette ocean
            """.trimIndent(),
        ),
        FractalPreset(
            id = "nova",
            title = "Nova",
            subtitle = "nova(3)",
            source = """
                # Nova Fractal (Newton-Mandelbrot Hybrid)
                nova(3, (1.0, 0.0), 64)
                palette inferno
            """.trimIndent(),
        ),
        FractalPreset(
            id = "magnet1",
            title = "Magnet I",
            subtitle = "magnet1(96)",
            source = """
                # Ising Model Renormalization Group — Diamond Lattice (Ch. 8)
                magnet1(96)
                palette sunset
            """.trimIndent(),
        ),
        FractalPreset(
            id = "magnet2",
            title = "Magnet II",
            subtitle = "magnet2(96)",
            source = """
                # Ising Model Type II — 3-Branch Hierarchical Lattice (Ch. 8)
                magnet2(96)
                palette gold
            """.trimIndent(),
        ),
        FractalPreset(
            id = "ising_julia",
            title = "Ising Zeros",
            subtitle = "ising_julia()",
            source = """
                # Yang-Lee Zeros Julia Set (The Beauty of Fractals, Ch. 8)
                ising_julia((1.5, 0.7), 96)
                palette gold
            """.trimIndent(),
        ),
        FractalPreset(
            id = "volterra_lotka",
            title = "Volterra-Lotka",
            subtitle = "volterra_lotka(0.9)",
            source = """
                # Discrete Volterra-Lotka Predator-Prey Basin (Ch. 7)
                volterra_lotka(0.9, 96)
                palette ocean
            """.trimIndent(),
        ),
        FractalPreset(
            id = "rational_map",
            title = "Rational Map",
            subtitle = "rational_map()",
            source = """
                # McMullen Rational Map z^2 + c/z^2 (The Beauty of Fractals, Ch. 7)
                rational_map((-0.025, 0.0), 2, 96)
                palette plasma
            """.trimIndent(),
        ),
        FractalPreset(
            id = "sin_julia",
            title = "Complex Sin",
            subtitle = "sin_julia()",
            source = """
                # Transcendental Complex Sine c * sin(z) (Ch. 9, Maps 92-97)
                sin_julia((1.0, 0.35), 64)
                palette gold
            """.trimIndent(),
        ),
        FractalPreset(
            id = "cos_julia",
            title = "Complex Cos",
            subtitle = "cos_julia()",
            source = """
                # Transcendental Complex Cosine c * cos(z) (Ch. 9, Maps 98-101)
                cos_julia((1.0, 0.45), 64)
                palette inferno
            """.trimIndent(),
        ),
        FractalPreset(
            id = "exp_julia",
            title = "Exp Bouquet",
            subtitle = "exp_julia()",
            source = """
                # Complex Exponential Cantor Bouquet c * exp(z) (Ch. 9)
                exp_julia((0.42, 0.0), 64)
                palette fire
            """.trimIndent(),
        ),
        FractalPreset(
            id = "barnsley",
            title = "Barnsley",
            subtitle = "barnsley()",
            source = """
                # Barnsley Piecewise Complex Map
                barnsley((0.6, 1.2), 128)
                palette ice
            """.trimIndent(),
        ),
        FractalPreset(
            id = "spider",
            title = "Spider",
            subtitle = "spider(128)",
            source = """
                # Spider Coupled Complex Iteration
                spider(128)
                palette sunset
            """.trimIndent(),
        ),
        FractalPreset(
            id = "koch_snowflake",
            title = "Koch Snowflake",
            subtitle = "koch_snowflake(7)",
            source = """
                # Koch Snowflake (exact GPU distance field)
                koch_snowflake(7)
                palette ice
            """.trimIndent(),
        ),
        FractalPreset(
            id = "koch_curve",
            title = "Koch Curve",
            subtitle = "koch(7)",
            source = """
                # Koch Curve
                koch(7)
                palette ice
            """.trimIndent(),
        ),
        FractalPreset(
            id = "koch_antisnowflake",
            title = "Anti-Snowflake",
            subtitle = "koch_antisnowflake(7)",
            source = """
                # Inward Koch Anti-Snowflake
                koch_antisnowflake(7)
                palette neon
            """.trimIndent(),
        ),
        FractalPreset(
            id = "cantor_set",
            title = "Cantor Set",
            subtitle = "cantor(7)",
            source = """
                # Classic Cantor Set (7 generations)
                cantor(7)
                palette neon
            """.trimIndent(),
        ),
        FractalPreset(
            id = "cantor_dust",
            title = "Cantor Dust",
            subtitle = "cantor_dust(6)",
            source = """
                # 2D Cantor Dust
                cantor_dust(6)
                palette gold
            """.trimIndent(),
        ),
        FractalPreset(
            id = "sierpinski_triangle",
            title = "Sierpinski",
            subtitle = "sierpinski(10)",
            source = """
                # Sierpinski Triangle Gasket
                sierpinski(10)
                palette sunset
            """.trimIndent(),
        ),
        FractalPreset(
            id = "sierpinski_carpet",
            title = "Carpet",
            subtitle = "carpet(6)",
            source = """
                # Sierpinski Carpet
                carpet(6)
                palette plasma
            """.trimIndent(),
        ),
        FractalPreset(
            id = "vicsek",
            title = "Vicsek",
            subtitle = "vicsek(6)",
            source = """
                # Vicsek Box Fractal
                vicsek(6)
                palette ice
            """.trimIndent(),
        ),
        FractalPreset(
            id = "apollonian",
            title = "Apollonian",
            subtitle = "apollonian(10)",
            source = """
                # Apollonian Circle Inversion Gasket
                apollonian(10)
                palette gold
            """.trimIndent(),
        ),
        FractalPreset(
            id = "burning_ship",
            title = "Burning Ship",
            subtitle = "burning_ship(128)",
            source = """
                # Burning Ship Fractal
                burning_ship(128)
                palette fire
            """.trimIndent(),
        ),
        FractalPreset(
            id = "tricorn",
            title = "Tricorn",
            subtitle = "tricorn(128)",
            source = """
                # Tricorn (Mandelbar)
                tricorn(128)
                palette plasma
            """.trimIndent(),
        ),
        FractalPreset(
            id = "celtic",
            title = "Celtic",
            subtitle = "celtic(128)",
            source = """
                # Celtic Fractal
                celtic(128)
                palette ocean
            """.trimIndent(),
        ),
        FractalPreset(
            id = "phoenix",
            title = "Phoenix",
            subtitle = "phoenix()",
            source = """
                # Phoenix Fractal
                phoenix((0.5667, 0.0), (-0.5, 0.0), 128)
                palette sunset
            """.trimIndent(),
        ),
        FractalPreset(
            id = "newton",
            title = "Newton z^5-1",
            subtitle = "newton(5, 48)",
            source = """
                # Generalized Newton Fractal (5th roots of unity)
                newton(5, 48)
                palette neon
            """.trimIndent(),
        ),
        FractalPreset(
            id = "multibrot",
            title = "Multibrot z^4",
            subtitle = "multibrot(4, 128)",
            source = """
                # Generalized Multibrot (z = z^4 + p)
                multibrot(4, 128)
                palette plasma
            """.trimIndent(),
        ),
        FractalPreset(
            id = "custom_fn",
            title = "Custom fn",
            subtitle = "composed star_koch()",
            source = """
                # Compose your own fractal with `fn` + stdlib!
                fn star_koch(depth = 6) {
                    view 0.0 0.0 1.6
                    rotate t * 10
                    mirror xy
                    fold 225
                    z = z - (0, 0.25)
                    koch_fold(depth)
                    draw segment 1.0
                }

                star_koch(6)
                palette neon
            """.trimIndent(),
        ),
    )

    fun byId(id: String): FractalPreset = all.firstOrNull { it.id == id } ?: all.first()
}
