# Floop — Minimal GPU Fractal Programming Language

**Floop** is a minimal domain-specific programming language designed for generating mathematical fractals (Mandelbrot, Julia, Cantor Set, Cantor Dust, Koch Curve, Koch Snowflake, Sierpinski Triangle, Sierpinski Carpet, Burning Ship, Tricorn, Newton, and more) in just a few commands.

Every Floop program compiles directly into an **OpenGL ES 3.00 (`#version 300 es`) GLSL fragment shader** and executes via raw **`GLES30` GPU commands** (`glCreateShader`, `glCompileShader`, `glLinkProgram`, VAO/VBO fullscreen quad buffers, live camera/time uniforms, and `glDrawArrays`) with real-time pinch-to-zoom and drag-to-pan.

---

## Language Reference

### Built-in Registers
| Register | Type | Description |
| :--- | :--- | :--- |
| `p` | `Complex` | Read-only complex coordinate `(x, y)` of the current pixel |
| `z` | `Complex` | Working complex register (initialized to `p`) |
| `s` | `Scalar` | Accumulated spatial scale factor (initialized to `1.0`, updated by `scale`) |
| `i` | `Scalar` | Current loop iteration counter (`0, 1, ...`) |
| `t` | `Scalar` | Elapsed time in seconds (GPU uniform `u_time` for live animation) |
| `pi`, `tau` | `Scalar` | Mathematical constants $\pi$ and $2\pi$ |

### Minimal Command Set
| Command | Purpose |
| :--- | :--- |
| `fn name(a, b = def) { ... }` | Define a reusable fractal generator or expression function (`fn f(w) = ...`) |
| `name(args...)` | Call any stdlib or user-defined fractal function |
| `view cx cy span` | Set default camera center `(cx, cy)` and short-axis span |
| `name = expr` | Assign or bind a `Scalar`, `Complex`, or `Bool` variable |
| `repeat N { ... }` | Bounded GPU loop (`1..2048` iterations, supports parameterized constants) |
| `if cond { ... } else { ... }` | Conditional branch |
| `mirror x \| y \| xy` | Symmetric axis fold (`abs` on `z.x`, `z.y`, or both) |
| `fold deg` | Reflect `z` across the half-plane whose normal is at `deg` degrees (KIFS) |
| `scale k` | Scale `z *= k` and track `s *= abs(k)` for exact SDF rendering |
| `rotate deg` | Rotate `z` counter-clockwise by `deg` degrees |
| `escape cond` | Bail out of a `repeat` loop (or carve a domain outside a loop) |
| `draw segment \| disk \| box <size>` | Render exact screen-space anti-aliased SDF geometry scaled by `1 / s` |
| `draw solid` | Fill surviving non-escaped pixels |
| `color expr` | Optional scalar expression overriding palette lookup |
| `palette name` | Select GPU palette (`inferno`, `ocean`, `fire`, `ice`, `neon`, `gold`, `plasma`, `sunset`, `mono`) |

### Built-in Fractal Standard Library (`FloopStdlib`)
Call any generator directly with defaults or custom parameters, or compose with transforms (`rotate`, `scale`, `mirror`, `fold`):
- **Escape-Time / Complex:** `mandelbrot(iter, bailout)`, `multibrot(power, iter, bailout)`, `julia(c, iter, bailout)`, `burning_ship(iter, bailout)`, `tricorn(iter, bailout)`, `celtic(iter, bailout)`, `newton(power, iter)`, `phoenix(c, q, iter)`
- **KIFS / Geometric SDF:** `koch_fold(depth)`, `koch(depth)`, `koch_snowflake(depth)`, `koch_antisnowflake(depth)`, `sierpinski(depth)`, `apollonian(depth)`
- **Subdivision / Carved Sets:** `cantor(rows)`, `cantor_dust(depth)`, `carpet(depth)`, `vicsek(depth)`
- **Complex Math Helpers:** `cexp(w)`, `csin(w)`, `ccos(w)`, `cabs(w)`, `circle_invert(w, r)`

### Complex & Math Expressions
- Complex literals: `(a, b)` or `vec(a, b)`
- Complex arithmetic: `+`, `-`, `*` (complex multiplication), `/` (complex division), `^` / `**` (complex power), `conj(z)`
- Modulus / magnitude: `|z|` or `abs(z)`
- Components: `z.x`, `z.y` (aliases `z.re`, `z.im`)
- Math built-ins: `sin`, `cos`, `tan`, `sqrt`, `exp`, `log`, `floor`, `ceil`, `fract`, `sign`, `min`, `max`, `clamp`, `dot`, `atan`, `mix`, `pow`, `mod`, `smoothstep`

---

## Example Programs

### Mandelbrot Set (6 lines)
```floop
view -0.5 0.0 2.6
z = (0, 0)
repeat 128 {
    z = z^2 + p
    escape |z| > 2
}
palette inferno
```

### Julia Set (6 lines)
```floop
view 0.0 0.0 2.8
z = p
repeat 128 {
    z = z^2 + (-0.7269, 0.1889)
    escape |z| > 2
}
palette ocean
```

### Classic Cantor Set (1D stacked generations)
```floop
view 0.0 0.0 1.35
escape |p.x| > 0.5 || |p.y| > 0.5
row = floor((0.5 - p.y) * 7)
escape fract((0.5 - p.y) * 7) > 0.72
repeat 7 {
    if i < row {
        mirror x
        z = (z.x * 3, z.y)
        escape z.x < 0.5
        z = z - (1, 0)
    }
}
draw solid
palette neon
```

### Koch Curve (exact GPU distance field)
```floop
view 0.0 0.12 1.25
repeat 7 {
    mirror x
    z = z - (1/6, 0)
    fold 150
    z = z - (1/6, 0)
    scale 3
}
draw segment 1.0
palette ice
```

### Koch Snowflake (3-fold symmetry + Koch curve)
```floop
view 0.0 0.0 1.5
mirror x
fold 300
z = z - (0, 0.288675)
repeat 7 {
    mirror x
    z = z - (1/6, 0)
    fold 150
    z = z - (1/6, 0)
    scale 3
}
draw segment 1.0
palette ice
```

---

## Architecture

- **`com.ribetti.floop.lang`**: `Lexer` → `Parser` → `TypeChecker` → `GlslCompiler` (`#version 300 es`) → `FloopCompiler`
- **`com.ribetti.floop.gpu`**: `FloopGpuRenderer` (raw `GLES30` shader compile/link, VAO/VBO, uniforms, `glDrawArrays`) + `FloopSurfaceView` (pinch-to-zoom, pan, double-tap reset)
- **`com.ribetti.floop.presets`**: 12 built-in Floop fractal programs
- **`com.ribetti.floop.ui`**: `MainActivity` live GPU canvas, preset switcher, monospace Floop editor, error diagnostics, and GLSL shader inspector

## Build & Test

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```
