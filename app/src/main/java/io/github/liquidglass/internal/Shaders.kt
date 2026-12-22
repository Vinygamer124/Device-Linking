package io.github.liquidglass.internal

/**
 * Shader sources.
 *
 * The optics live once, in [OPTICS], and are compiled two ways: as AGSL on Android 13+ and as
 * GLSL ES 1.00 on older releases. This keeps the material identical across API levels.
 *
 * `tools/shader_host.py` extracts these strings and compiles them on a desktop GLES driver, so
 * keep them as plain raw strings with no Kotlin interpolation inside.
 */
internal object Shaders {

    /** Portable optics. Uses `float2`-style types and `sampleBackdrop(float2)` from a preamble. */
    const val OPTICS = """
uniform float2 uSize;
uniform float uRadius;
uniform float uCorner;
uniform float uBezel;
uniform float uThickness;
uniform float uIor;
uniform float uDispersion;
uniform float uSaturation;
uniform float uBrightness;
uniform float4 uTint;
uniform float2 uLight;
uniform float uRim;
uniform float uRimWidth;
uniform float3 uTouch;
uniform float uMerge;
uniform float4 uPeer;
uniform float uPeerRadius;
uniform float4 uPeer2;
uniform float uPeerRadius2;
uniform float4 uPeer3;
uniform float uPeerRadius3;
uniform float uShadow;
uniform float uShadowSpread;

float cornerNorm(float2 v) {
    if (v.x <= 0.0) return v.y;
    if (v.y <= 0.0) return v.x;
    return pow(pow(v.x, uCorner) + pow(v.y, uCorner), 1.0 / uCorner);
}

float shapeDistance(float2 p) {
    float2 q = abs(p - uSize * 0.5) - uSize * 0.5 + float2(uRadius);
    return min(max(q.x, q.y), 0.0) + cornerNorm(max(q, float2(0.0))) - uRadius;
}

float boxDistance(float2 p, float4 box, float radius) {
    float2 q = abs(p - box.xy) - box.zw + float2(radius);
    return min(max(q.x, q.y), 0.0) + length(max(q, float2(0.0))) - radius;
}

float smoothUnion(float a, float b) {
    float h = max(uMerge - abs(a - b), 0.0) / uMerge;
    return min(a, b) - h * h * uMerge * 0.25;
}

// Smooth union: every pane evaluates the same field, so their outlines join into one surface.
// Up to three neighbours; a slot with zero width is empty.
float fieldDistance(float2 p) {
    float d = shapeDistance(p);
    if (uMerge <= 0.0) return d;
    d = smoothUnion(d, boxDistance(p, uPeer, uPeerRadius));
    if (uPeer2.z > 0.0) d = smoothUnion(d, boxDistance(p, uPeer2, uPeerRadius2));
    if (uPeer3.z > 0.0) d = smoothUnion(d, boxDistance(p, uPeer3, uPeerRadius3));
    return d;
}

float nearestPeer(float2 p) {
    float d = boxDistance(p, uPeer, uPeerRadius);
    if (uPeer2.z > 0.0) d = min(d, boxDistance(p, uPeer2, uPeerRadius2));
    if (uPeer3.z > 0.0) d = min(d, boxDistance(p, uPeer3, uPeerRadius3));
    return d;
}

float2 shapeNormal(float2 p) {
    float2 c = p - uSize * 0.5;
    float r = min(uRadius * 1.5, min(uSize.x, uSize.y) * 0.5);
    float2 q = abs(c) - uSize * 0.5 + float2(r);
    float2 s = float2(c.x < 0.0 ? -1.0 : 1.0, c.y < 0.0 ? -1.0 : 1.0);
    if (q.x > 0.0 || q.y > 0.0) return s * normalize(max(q, float2(0.0)));
    float k = smoothstep(-r, 0.0, q.x - q.y);
    return s * normalize(float2(k, 1.0 - k) + float2(0.0001));
}

float displacement(float depth) {
    float t = clamp(depth / max(uBezel, 1.0), 0.0, 1.0);
    if (t >= 1.0) return 0.0;
    float u = 1.0 - t;
    float u3 = u * u * u;
    float h = pow(max(1.0 - u3 * u, 0.0001), 0.25);
    float slope = u3 / pow(h, 3.0) * uThickness / max(uBezel, 1.0);
    float incident = atan(slope);
    float refracted = asin(sin(incident) / uIor);
    return (0.35 + 0.65 * h) * uThickness * tan(incident - refracted) * smoothstep(0.0, 0.25, u);
}

float4 glass(float2 p) {
    float d = fieldDistance(p);
    float coverage = clamp(0.5 - d, 0.0, 1.0);
    // Each pane paints only the side of the merged surface that is closer to its own shape.
    if (uMerge > 0.0 && shapeDistance(p) > nearestPeer(p) + 0.5) return float4(0.0);
    float shade = 0.0;
    if (uShadowSpread > 0.0) {
        float fall = 1.0 - clamp(d / uShadowSpread, 0.0, 1.0);
        shade = uShadow * fall * fall;
    }
    if (coverage <= 0.0) return float4(0.0, 0.0, 0.0, shade);

    float depth = max(-d, 0.0);
    float2 n = shapeNormal(p);
    if (uMerge > 0.0) {
        float2 g = float2(
            fieldDistance(p + float2(1.0, 0.0)) - fieldDistance(p - float2(1.0, 0.0)),
            fieldDistance(p + float2(0.0, 1.0)) - fieldDistance(p - float2(0.0, 1.0)));
        n = g / max(length(g), 0.0001);
    }
    float bend = displacement(depth);
    float2 source = p - n * bend;

    float3 color = sampleBackdrop(source).rgb;
    float spread = bend * uDispersion;
    if (spread > 0.25) {
        color.r = sampleBackdrop(source - n * spread).r;
        color.b = sampleBackdrop(source + n * spread).b;
    }

    float luma = dot(color, float3(0.2126, 0.7152, 0.0722));
    color = mix(float3(luma), color, uSaturation) + float3(uBrightness);
    color = mix(clamp(color, 0.0, 1.0), uTint.rgb, uTint.a);

    float edge = 1.0 - smoothstep(0.0, uRimWidth, depth);
    float wide = 1.0 - smoothstep(0.0, max(uBezel * 0.6, 1.0), depth);
    float facing = abs(dot(n, uLight));
    float specular = pow(facing, 6.0);
    color += float3(uRim * (edge * (0.18 + 0.82 * specular) + wide * wide * specular * 0.22));
    color *= 1.0 - 0.10 * wide * (1.0 - facing);

    if (uTouch.z > 0.0) {
        float reach = max(min(uSize.x, uSize.y) * 1.2, 1.0);
        float glow = clamp(1.0 - length(p - uTouch.xy) / reach, 0.0, 1.0);
        color += float3(glow * glow * uTouch.z * 0.28);
    }

    return float4(clamp(color, 0.0, 1.0) * coverage, coverage + shade * (1.0 - coverage));
}
"""

    /** AGSL preamble: the backdrop is the layer content that Haze has already blurred. */
    const val AGSL_PREAMBLE = """
uniform shader content;
uniform float2 uSize_;

float4 sampleBackdrop(float2 p) {
    return float4(content.eval(clamp(p, float2(0.5), uSize_ - float2(0.5))));
}
"""

    const val AGSL_MAIN = """
half4 main(float2 coord) {
    return half4(glass(coord));
}
"""

    /** GLSL preamble: the backdrop is a texture that covers the glass plus a blur margin. */
    const val GLSL_PREAMBLE = """
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
#define float2 vec2
#define float3 vec3
#define float4 vec4
uniform sampler2D uBackdrop;
uniform vec2 uOrigin;
uniform vec2 uTexSize;

vec4 sampleBackdrop(vec2 p) {
    return texture2D(uBackdrop, (p + uOrigin) / uTexSize);
}
"""

    const val GLSL_MAIN = """
uniform float uViewHeight;
uniform float uPad;

void main() {
    gl_FragColor = glass(vec2(gl_FragCoord.x, uViewHeight - gl_FragCoord.y) - vec2(uPad));
}
"""

    const val VERTEX = """
attribute vec2 aPosition;

void main() {
    gl_Position = vec4(aPosition, 0.0, 1.0);
}
"""

    /**
     * One axis of a separable Gaussian. Adjacent texels are merged into one bilinear fetch.
     * `uStep` is one texel along the axis, in normalized coordinates.
     */
    const val BLUR = """
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
uniform sampler2D uSource;
uniform vec2 uOutSize;
uniform vec2 uStep;
uniform float uSigma;

void main() {
    vec2 uv = gl_FragCoord.xy / uOutSize;
    vec3 sum = texture2D(uSource, uv).rgb;
    float total = 1.0;
    float limit = ceil(uSigma * 3.0);
    for (int i = 0; i < 24; i++) {
        float a = float(i) * 2.0 + 1.0;
        if (a > limit) break;
        float b = a + 1.0;
        float wa = exp(-0.5 * a * a / (uSigma * uSigma));
        float wb = exp(-0.5 * b * b / (uSigma * uSigma));
        float w = wa + wb;
        vec2 offset = uStep * ((a * wa + b * wb) / w);
        sum += (texture2D(uSource, uv + offset).rgb + texture2D(uSource, uv - offset).rgb) * w;
        total += 2.0 * w;
    }
    gl_FragColor = vec4(sum / total, 1.0);
}
"""

    /** 2x box reduction, used only for blurs too wide to sample at full resolution. */
    const val REDUCE = """
precision mediump float;
uniform sampler2D uSource;
uniform vec2 uOutSize;
uniform vec2 uStep;

void main() {
    vec2 uv = gl_FragCoord.xy / uOutSize;
    gl_FragColor = 0.25 * (
        texture2D(uSource, uv + vec2(-uStep.x, -uStep.y)) +
        texture2D(uSource, uv + vec2(uStep.x, -uStep.y)) +
        texture2D(uSource, uv + vec2(-uStep.x, uStep.y)) +
        texture2D(uSource, uv + vec2(uStep.x, uStep.y)));
}
"""

    val agsl: String get() = AGSL_PREAMBLE + OPTICS + AGSL_MAIN
    val glsl: String get() = GLSL_PREAMBLE + OPTICS + GLSL_MAIN
}
