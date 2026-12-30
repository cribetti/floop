package com.ribetti.floop.gpu

import com.ribetti.floop.lang.GlslCompiler
import com.ribetti.floop.lang.PaletteKind

/**
 * Generates OpenGL ES 3.00 (#version 300 es) shaders for interactive Julia Explorer mode:
 * - Pass 1 (FP32 & DF64): Uniform-driven Julia set rendered at its own independent viewport
 *   (`(juliaCenterX, juliaCenterY, juliaSpanY)`), updating `u_juliaC` at 120 FPS with zero recompilation.
 * - Pass 2 (FP32 & DF64): Zoomable Mandelbrot set silhouette overlay with analytical
 *   distance-estimated boundary contours and an active `c` reticle marker.
 */
object JuliaExplorerShaders {

    fun buildJuliaFragmentShader(palette: PaletteKind, maxIter: Int): String {
        val clampedIter = maxIter.coerceIn(16, 1024)
        val sb = StringBuilder(2048)
        sb.appendLine("#version 300 es")
        sb.appendLine("precision highp float;")
        sb.appendLine("precision highp int;")
        sb.appendLine()
        sb.appendLine("uniform vec2 u_resolution;")
        sb.appendLine("uniform vec2 u_center;")
        sb.appendLine("uniform float u_spanY;")
        sb.appendLine("uniform vec2 u_juliaC;")
        sb.appendLine()
        sb.appendLine("out vec4 fragColor;")
        sb.appendLine()
        sb.appendLine("const float _TAU = 6.28318530718;")
        GlslCompiler.emitPaletteFunction(sb, palette)
        sb.appendLine()
        sb.appendLine("void main() {")
        sb.appendLine("    float _minDim = max(min(u_resolution.x, u_resolution.y), 1.0);")
        sb.appendLine("    vec2 _uv = (gl_FragCoord.xy - 0.5 * u_resolution) / _minDim;")
        sb.appendLine("    vec2 z = u_center + _uv * u_spanY;")
        sb.appendLine("    bool _escaped = false;")
        sb.appendLine("    float _iter = -1.0;")
        sb.appendLine("    for (int _k = 0; _k < $clampedIter; _k++) {")
        sb.appendLine("        z = vec2(z.x * z.x - z.y * z.y, 2.0 * z.x * z.y) + u_juliaC;")
        sb.appendLine("        if (dot(z, z) > 4.0) { _escaped = true; _iter = float(_k); break; }")
        sb.appendLine("    }")
        sb.appendLine("    vec3 _rgb = vec3(0.024, 0.026, 0.048);")
        sb.appendLine("    if (_escaped && _iter >= 0.0) {")
        sb.appendLine("        float _r2 = dot(z, z);")
        sb.appendLine("        float _smooth = _iter;")
        sb.appendLine("        if (_r2 > 4.0) {")
        sb.appendLine("            float _logZn = log(_r2) * 0.5;")
        sb.appendLine("            float _nu = log(max(_logZn / log(2.0), 1e-6)) / log(2.0);")
        sb.appendLine("            _smooth = max(0.0, _iter + 1.0 - _nu);")
        sb.appendLine("        }")
        sb.appendLine("        float _t = _smooth / float($clampedIter);")
        sb.appendLine("        float _mapped = pow(clamp(_t, 0.0, 1.0), 0.55) + _smooth * 0.012;")
        sb.appendLine("        _rgb = _palette(_mapped);")
        sb.appendLine("    }")
        sb.appendLine("    fragColor = vec4(_rgb, 1.0);")
        sb.appendLine("}")
        return sb.toString()
    }

    fun buildJuliaDf64FragmentShader(palette: PaletteKind, maxIter: Int): String {
        val clampedIter = maxIter.coerceIn(16, 1024)
        val sb = StringBuilder(4096)
        sb.appendLine("#version 300 es")
        sb.appendLine("precision highp float;")
        sb.appendLine("precision highp int;")
        sb.appendLine()
        sb.appendLine("uniform vec2 u_resolution;")
        sb.appendLine("uniform vec2 u_centerX;")
        sb.appendLine("uniform vec2 u_centerY;")
        sb.appendLine("uniform vec2 u_spanY_df;")
        sb.appendLine("uniform vec2 u_juliaCX;")
        sb.appendLine("uniform vec2 u_juliaCY;")
        sb.appendLine("uniform float u_one;")
        sb.appendLine()
        sb.appendLine("out vec4 fragColor;")
        sb.appendLine()
        sb.appendLine("const float _TAU = 6.28318530718;")
        GlslCompiler.emitPaletteFunction(sb, palette)
        sb.appendLine()
        sb.append(DF64_HELPERS)
        sb.appendLine()
        sb.appendLine("void main() {")
        sb.appendLine("    float _minDim = max(min(u_resolution.x, u_resolution.y), 1.0);")
        sb.appendLine("    vec2 _minDimDf = vec2(_minDim, 0.0);")
        sb.appendLine("    vec2 _uvx = _dfDiv(_dfSub(vec2(gl_FragCoord.x, 0.0), vec2(0.5 * u_resolution.x, 0.0)), _minDimDf);")
        sb.appendLine("    vec2 _uvy = _dfDiv(_dfSub(vec2(gl_FragCoord.y, 0.0), vec2(0.5 * u_resolution.y, 0.0)), _minDimDf);")
        sb.appendLine("    vec4 z = vec4(_dfAdd(u_centerX, _dfMul(_uvx, u_spanY_df)), _dfAdd(u_centerY, _dfMul(_uvy, u_spanY_df)));")
        sb.appendLine("    vec4 c = vec4(u_juliaCX, u_juliaCY);")
        sb.appendLine("    bool _escaped = false;")
        sb.appendLine("    float _iter = -1.0;")
        sb.appendLine("    for (int _k = 0; _k < $clampedIter; _k++) {")
        sb.appendLine("        z = _dfCadd(_dfCsq(z), c);")
        sb.appendLine("        float _r2 = z.x * z.x + z.z * z.z;")
        sb.appendLine("        if (_r2 > 4.0) { _escaped = true; _iter = float(_k); break; }")
        sb.appendLine("    }")
        sb.appendLine("    vec3 _rgb = vec3(0.024, 0.026, 0.048);")
        sb.appendLine("    if (_escaped && _iter >= 0.0) {")
        sb.appendLine("        float _r2 = z.x * z.x + z.z * z.z;")
        sb.appendLine("        float _smooth = _iter;")
        sb.appendLine("        if (_r2 > 4.0) {")
        sb.appendLine("            float _logZn = log(_r2) * 0.5;")
        sb.appendLine("            float _nu = log(max(_logZn / log(2.0), 1e-6)) / log(2.0);")
        sb.appendLine("            _smooth = max(0.0, _iter + 1.0 - _nu);")
        sb.appendLine("        }")
        sb.appendLine("        float _t = _smooth / float($clampedIter);")
        sb.appendLine("        float _mapped = pow(clamp(_t, 0.0, 1.0), 0.55) + _smooth * 0.012;")
        sb.appendLine("        _rgb = _palette(_mapped);")
        sb.appendLine("    }")
        sb.appendLine("    fragColor = vec4(_rgb, 1.0);")
        sb.appendLine("}")
        return sb.toString()
    }

    fun buildMandelbrotSilhouetteFp32Shader(): String = """
        #version 300 es
        precision highp float;
        precision highp int;

        uniform vec2 u_resolution;
        uniform vec2 u_center;
        uniform float u_spanY;
        uniform vec2 u_juliaC;

        out vec4 fragColor;

        void main() {
            float _minDim = max(min(u_resolution.x, u_resolution.y), 1.0);
            vec2 _uv = (gl_FragCoord.xy - 0.5 * u_resolution) / _minDim;
            vec2 c = u_center + _uv * u_spanY;
            float _px = max(u_spanY / _minDim, 1e-30);

            vec2 z = vec2(0.0);
            vec2 dz = vec2(0.0);
            bool _escaped = false;
            for (int _k = 0; _k < 192; _k++) {
                dz = 2.0 * vec2(z.x * dz.x - z.y * dz.y, z.x * dz.y + z.y * dz.x) + vec2(1.0, 0.0);
                z = vec2(z.x * z.x - z.y * z.y, 2.0 * z.x * z.y) + c;
                if (dot(z, z) > 256.0 || dot(dz, dz) > 1e24) {
                    _escaped = true;
                    break;
                }
            }

            vec3 col = vec3(0.0);
            float alpha = 0.0;
            if (!_escaped) {
                col = vec3(0.02, 0.03, 0.07);
                alpha = 0.30;
            } else {
                float r = sqrt(max(dot(z, z), 1.0));
                float dzLen = sqrt(max(dot(dz, dz), 1e-24));
                float distPx = (0.5 * r * log(r) / dzLen) / _px;
                float halo = exp(-distPx * 0.55) * 0.38;
                float rim = 1.0 - smoothstep(0.35, 2.1, distPx);
                col = mix(vec3(0.02, 0.03, 0.07), vec3(0.86, 0.95, 1.0), rim);
                alpha = clamp(max(halo, rim * 0.68), 0.0, 0.85);
            }

            float markerPx = length(c - u_juliaC) / _px;
            float ringEdge = 1.0 - smoothstep(0.8, 2.4, abs(markerPx - 14.0));
            float dotCore = 1.0 - smoothstep(2.2, 3.8, markerPx);
            float markerShadow = 1.0 - smoothstep(2.2, 4.4, abs(markerPx - 14.0));
            float markerAlpha = max(ringEdge, dotCore);
            if (markerShadow > 0.01) {
                col = mix(col, vec3(0.02, 0.03, 0.06), markerShadow * 0.65);
                alpha = max(alpha, markerShadow * 0.65);
            }
            if (markerAlpha > 0.01) {
                col = mix(col, vec3(1.0, 0.96, 0.72), markerAlpha);
                alpha = max(alpha, markerAlpha * 0.95);
            }

            fragColor = vec4(col, alpha);
        }
    """.trimIndent() + "\n"

    fun buildMandelbrotSilhouetteDf64Shader(): String = """
        #version 300 es
        precision highp float;
        precision highp int;

        uniform vec2 u_resolution;
        uniform vec2 u_centerX;
        uniform vec2 u_centerY;
        uniform vec2 u_spanY_df;
        uniform vec2 u_juliaCX;
        uniform vec2 u_juliaCY;
        uniform float u_one;

        out vec4 fragColor;

        ${DF64_HELPERS.trimIndent().prependIndent("        ")}

        void main() {
            float _minDim = max(min(u_resolution.x, u_resolution.y), 1.0);
            vec2 _minDimDf = vec2(_minDim, 0.0);
            vec2 _uvx = _dfDiv(_dfSub(vec2(gl_FragCoord.x, 0.0), vec2(0.5 * u_resolution.x, 0.0)), _minDimDf);
            vec2 _uvy = _dfDiv(_dfSub(vec2(gl_FragCoord.y, 0.0), vec2(0.5 * u_resolution.y, 0.0)), _minDimDf);
            vec4 c = vec4(_dfAdd(u_centerX, _dfMul(_uvx, u_spanY_df)), _dfAdd(u_centerY, _dfMul(_uvy, u_spanY_df)));
            float _px = max(u_spanY_df.x / _minDim, 1e-30);

            vec4 z = vec4(0.0);
            vec2 dz = vec2(0.0);
            bool _escaped = false;
            for (int _k = 0; _k < 256; _k++) {
                float zx = z.x;
                float zy = z.z;
                dz = 2.0 * vec2(zx * dz.x - zy * dz.y, zx * dz.y + zy * dz.x) + vec2(1.0, 0.0);
                z = _dfCadd(_dfCsq(z), c);
                float r2 = z.x * z.x + z.z * z.z;
                if (r2 > 256.0 || dot(dz, dz) > 1e24) {
                    _escaped = true;
                    break;
                }
            }

            vec3 col = vec3(0.0);
            float alpha = 0.0;
            if (!_escaped) {
                col = vec3(0.02, 0.03, 0.07);
                alpha = 0.30;
            } else {
                float r2 = z.x * z.x + z.z * z.z;
                float r = sqrt(max(r2, 1.0));
                float dzLen = sqrt(max(dot(dz, dz), 1e-24));
                float distPx = (0.5 * r * log(r) / dzLen) / _px;
                float halo = exp(-distPx * 0.55) * 0.38;
                float rim = 1.0 - smoothstep(0.35, 2.1, distPx);
                col = mix(vec3(0.02, 0.03, 0.07), vec3(0.86, 0.95, 1.0), rim);
                alpha = clamp(max(halo, rim * 0.68), 0.0, 0.85);
            }

            vec2 mdx = _dfSub(c.xy, u_juliaCX);
            vec2 mdy = _dfSub(c.zw, u_juliaCY);
            float markerPx = length(vec2(mdx.x, mdy.x)) / _px;
            float ringEdge = 1.0 - smoothstep(0.8, 2.4, abs(markerPx - 14.0));
            float dotCore = 1.0 - smoothstep(2.2, 3.8, markerPx);
            float markerShadow = 1.0 - smoothstep(2.2, 4.4, abs(markerPx - 14.0));
            float markerAlpha = max(ringEdge, dotCore);
            if (markerShadow > 0.01) {
                col = mix(col, vec3(0.02, 0.03, 0.06), markerShadow * 0.65);
                alpha = max(alpha, markerShadow * 0.65);
            }
            if (markerAlpha > 0.01) {
                col = mix(col, vec3(1.0, 0.96, 0.72), markerAlpha);
                alpha = max(alpha, markerAlpha * 0.95);
            }

            fragColor = vec4(col, alpha);
        }
    """.trimIndent() + "\n"

    private const val DF64_HELPERS = """
vec2 _quickTwoSum(float a, float b) {
    float s = a + b;
    float e = b - (s - a * u_one);
    return vec2(s, e);
}

vec2 _twoSum(float a, float b) {
    float s = a + b;
    float bb = s - a * u_one;
    float e = (a - (s - bb * u_one)) + (b - bb);
    return vec2(s, e);
}

vec2 _split(float a) {
    float c = 4097.0 * a;
    float big = c - a * u_one;
    float hi = c - big * u_one;
    float lo = a - hi * u_one;
    return vec2(hi, lo);
}

vec2 _twoProd(float a, float b) {
    float p = a * b;
    vec2 sa = _split(a);
    vec2 sb = _split(b);
    float err = ((sa.x * sb.x - p * u_one) + sa.x * sb.y + sa.y * sb.x) + sa.y * sb.y;
    return vec2(p, err);
}

vec2 _dfAdd(vec2 a, float b) {
    return _twoSum(a.x, b);
}

vec2 _dfAdd(vec2 a, vec2 b) {
    vec2 s = _twoSum(a.x, b.x);
    vec2 t = _twoSum(a.y, b.y);
    s.y += t.x;
    s = _quickTwoSum(s.x, s.y);
    s.y += t.y;
    return _quickTwoSum(s.x, s.y);
}

vec2 _dfSub(vec2 a, vec2 b) {
    return _dfAdd(a, -b);
}

vec2 _dfMul(vec2 a, vec2 b) {
    vec2 p = _twoProd(a.x, b.x);
    p.y += a.x * b.y + a.y * b.x;
    return _quickTwoSum(p.x, p.y);
}

vec2 _dfDiv(vec2 a, vec2 b) {
    if (abs(b.x) < 1e-30) return vec2(0.0);
    float q1 = a.x / b.x;
    vec2 r = _dfSub(a, _dfMul(b, vec2(q1, 0.0)));
    float q2 = r.x / b.x;
    return _quickTwoSum(q1, q2);
}

vec4 _dfCadd(vec4 a, vec4 b) {
    return vec4(_dfAdd(a.xy, b.xy), _dfAdd(a.zw, b.zw));
}

vec4 _dfCsq(vec4 a) {
    vec2 re = _dfSub(_dfMul(a.xy, a.xy), _dfMul(a.zw, a.zw));
    vec2 im = _dfMul(a.xy, a.zw) * 2.0;
    return vec4(re, im);
}
"""
}
