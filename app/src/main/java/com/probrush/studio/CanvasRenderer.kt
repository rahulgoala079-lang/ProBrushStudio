package com.probrush.studio

import android.graphics.Bitmap
import android.graphics.Color
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * OpenGL ES 3.0 painter with a multi-layer stack and GPU blend modes.
 *
 *  - Every paint layer is a 2048x2048 RGBA8 texture + FBO ([LayerManager]).
 *  - Strokes (instanced brush dabs) are rendered into the active layer's FBO.
 *  - A ping-pong compositor walks the stack bottom to top: each pass reads the
 *    accumulated result and the layer texture and writes the blended result into the
 *    other composite FBO, using the blend shader for Normal / Multiply / Screen /
 *    Overlay / Add / Color Dodge. Clipping masks use the alpha of the clip base layer.
 *  - The final composite texture is drawn on screen through the 2D camera matrix.
 */
/** One layer's pixels + metadata, read back from the GPU for a project save. */
class LayerSaveData(
    val id: Int,
    val name: String,
    val visible: Boolean,
    val opacity: Float,
    val blendId: Int,
    val alphaLock: Boolean,
    val clipped: Boolean,
    val bitmap: Bitmap
)

/** One layer to rebuild from a saved project (bitmap may be null for an empty layer). */
class LayerRestoreData(
    val id: Int,
    val name: String,
    val visible: Boolean,
    val opacity: Float,
    val blendId: Int,
    val alphaLock: Boolean,
    val clipped: Boolean,
    val bitmap: Bitmap?
)

class CanvasRenderer(
    private val camera: Camera2D,
    private val brush: BrushSettings,
    var canvasW: Int = Camera2D.CANVAS_SIZE,
    var canvasH: Int = Camera2D.CANVAS_SIZE
) : GLSurfaceView.Renderer {

    companion object {
        private const val TAG = "CanvasRenderer"

        /** Canvas edge in pixels. */
        const val CANVAS_SIZE = Camera2D.CANVAS_SIZE

        /** Floats per dab instance (must match [StrokeInterpolator.STRIDE]). */
        private const val STRIDE = StrokeInterpolator.STRIDE

        /** Most instances submitted in a single draw call. */
        private const val MAX_INSTANCES = 1024

        /** Size of the procedurally generated brush stamp / grain texture. */
        private const val BRUSH_TEX_SIZE = 256

        /** Checkerboard cells across the canvas. */
        private const val CHECKER_CELLS = 32f
        private const val REF_SIZE = 256
        private const val TL_SIZE = 720
        private const val GAL_SIZE = 512
        private const val ONION_PREV_TINT = 0xFFFF453A.toInt()
        private const val ONION_NEXT_TINT = 0xFF30D158.toInt()

        /** Soft drop-shadow margin around the canvas, in canvas pixels. */
        private const val SHADOW_MARGIN = 60f

        /** Layer thumbnail edge in pixels. */
        const val THUMB_SIZE = 96
        private const val FRAME_THUMB_SIZE = 64

        /** Edge of the smudge carry buffer (the patch dragged along the stroke). */
        private const val CARRY_SIZE = 128

        /** Edge of the magnified patch the eyedropper loupe shows, in canvas pixels. */
        private const val PATCH_SIZE = 16

        /** Most paint layers (the background layer is extra). */
        const val MAX_LAYERS = 16

        // ---- instanced brush ------------------------------------------------
        private const val BRUSH_VERTEX_SHADER = """#version 300 es
layout(location = 0) in vec2 aQuad;
layout(location = 1) in vec2 aPos;
layout(location = 2) in float aRadius;
layout(location = 3) in float aRot;
layout(location = 4) in float aAlpha;
layout(location = 5) in float aSeed;

uniform mat4 uViewProj;
uniform vec2 uCanvasSize;

out vec2 vLocal;
out float vAlpha;
out float vSeed;
out vec2 vCanvasPos;

void main() {
    float c = cos(aRot);
    float s = sin(aRot);
    vec2 r = vec2(aQuad.x * c - aQuad.y * s, aQuad.x * s + aQuad.y * c);
    vec2 pos = aPos + r * aRadius;
    gl_Position = uViewProj * vec4(pos, 0.0, 1.0);
    vLocal = aQuad;
    vAlpha = aAlpha;
    vSeed = aSeed;
    vCanvasPos = pos / max(uCanvasSize, vec2(1.0));
}
"""

        private const val BRUSH_FRAGMENT_SHADER = """#version 300 es
precision mediump float;

in vec2 vLocal;
in float vAlpha;
in float vSeed;
in vec2 vCanvasPos;

uniform sampler2D uBrushTex;
uniform sampler2D uWetTex;
uniform float uWetMix;
uniform sampler2D uDualTex;
uniform float uDualOn;
uniform sampler2D uGrainTex;
uniform float uUseGrainTex;
uniform float uGrainTile;
uniform vec3 uColor;
uniform float uGrain;
uniform float uWetEdge;
uniform float uIsEraser;

out vec4 fragColor;

void main() {
    vec2 uv = vLocal * 0.5 + 0.5;
    float falloff = texture(uBrushTex, uv).r;

    if (uIsEraser > 0.5) {
        // Clean destination-out: no colour at all, full-strength core, grain gaps and
        // wet edges ignored so 100% opacity wipes the pixel in a single pass.
        float eraseAlpha = clamp(falloff * vAlpha * 1.35, 0.0, 1.0);
        if (eraseAlpha < 0.01) eraseAlpha = 0.0;
        if (eraseAlpha > 0.99) eraseAlpha = 1.0;
        fragColor = vec4(0.0, 0.0, 0.0, eraseAlpha);
        return;
    }

    vec2 guv = fract(uv + vec2(vSeed * 0.731, vSeed * 0.317));
    float grain = texture(uBrushTex, guv).g;
    if (uUseGrainTex > 0.5) {
        // Bundled 512x512 paper / canvas grain, tiled in stamp space.
        vec2 tuv = fract(uv * uGrainTile + vec2(vSeed * 0.37, vSeed * 0.61));
        grain = mix(grain, texture(uGrainTex, tuv).r, 0.85);
    }
    float mask = falloff * mix(1.0, 0.55 + 0.9 * grain, uGrain);

    // Watercolour wet edge: pigment collects along the rim of every dab.
    if (uWetEdge > 0.001) {
        float r = length(vLocal);
        float rim = smoothstep(0.55, 0.92, r) * (1.0 - smoothstep(0.92, 1.0, r));
        mask *= 1.0 + uWetEdge * rim * 1.3;
    }

    float a = clamp(mask * vAlpha, 0.0, 1.0);
    // Dual brush: a secondary mask texture multiplies the final alpha.
    if (uDualOn > 0.5) {
        float sec = texture(uDualTex, uv).r;
        a *= mix(1.0, sec, 0.85);
    }
    // Wet mix: blend the paint already on the canvas into the brush colour.
    vec3 col = uColor;
    if (uWetMix > 0.001) {
        vec4 under = texture(uWetTex, vCanvasPos);
        vec3 underRgb = under.a > 0.001 ? under.rgb / under.a : uColor;
        col = mix(uColor, underRgb, clamp(uWetMix, 0.0, 1.0));
    }
    fragColor = vec4(col * a, a);
}
"""

        // ---- unit quad (shared vertex shader) --------------------------------
        private const val QUAD_VERTEX_SHADER = """#version 300 es
layout(location = 0) in vec2 aPos;
uniform mat4 uMatrix;
uniform vec2 uSize;
out vec2 vUv;
void main() {
    vUv = aPos;
    gl_Position = uMatrix * vec4(aPos * uSize, 0.0, 1.0);
}
"""

        private const val QUAD_FRAGMENT_SHADER = """#version 300 es
precision mediump float;
in vec2 vUv;
uniform sampler2D uTexture;
out vec4 fragColor;
void main() {
    fragColor = texture(uTexture, vUv);
}
"""

        private const val CHECKER_FRAGMENT_SHADER = """#version 300 es
precision mediump float;
in vec2 vUv;
uniform float uCells;
out vec4 fragColor;
void main() {
    vec2 cell = floor(vUv * uCells);
    float t = mod(cell.x + cell.y, 2.0);
    vec3 col = mix(vec3(0.145, 0.145, 0.160), vec3(0.190, 0.190, 0.210), t);
    fragColor = vec4(col, 1.0);
}
"""

        // ---- soft drop shadow behind the canvas -------------------------------
        private const val SHADOW_FRAGMENT_SHADER = """#version 300 es
precision mediump float;
in vec2 vUv;
uniform vec2 uCanvas;
uniform float uMargin;
out vec4 fragColor;
void main() {
    vec2 p = vUv * (uCanvas + 2.0 * uMargin) - uMargin;
    vec2 d = max(max(-p, p - uCanvas), vec2(0.0));
    float dist = length(d);
    float a = (1.0 - smoothstep(0.0, uMargin, dist)) * 0.5;
    fragColor = vec4(0.0, 0.0, 0.0, a);
}
"""

        // ---- symmetry guide lines ---------------------------------------------
        private const val LINE_VERTEX_SHADER = """#version 300 es
layout(location = 0) in vec2 aPos;
uniform mat4 uMatrix;
void main() {
    gl_Position = uMatrix * vec4(aPos, 0.0, 1.0);
}
"""

        private const val LINE_FRAGMENT_SHADER = """#version 300 es
precision mediump float;
uniform vec4 uColor;
out vec4 fragColor;
void main() {
    fragColor = uColor;
}
"""

        // ---- colour adjustments: HSB + colour balance ---------------------------
        private const val ADJUST_FRAGMENT_SHADER = """#version 300 es
precision highp float;
in vec2 vUv;
uniform sampler2D uSrc;
uniform float uHue;
uniform float uSat;
uniform float uBright;
uniform vec3 uBalance;
out vec4 fragColor;

vec3 rgb2hsv(vec3 c) {
    vec4 K = vec4(0.0, -1.0 / 3.0, 2.0 / 3.0, -1.0);
    vec4 p = mix(vec4(c.bg, K.wz), vec4(c.gb, K.xy), step(c.b, c.g));
    vec4 q = mix(vec4(p.xyw, c.r), vec4(c.r, p.yzx), step(p.x, c.r));
    float d = q.x - min(q.w, q.y);
    float e = 1.0e-10;
    return vec3(abs(q.z + (q.w - q.y) / (6.0 * d + e)), d / (q.x + e), q.x);
}

vec3 hsv2rgb(vec3 c) {
    vec4 K = vec4(1.0, 2.0 / 3.0, 1.0 / 3.0, 3.0);
    vec3 p = abs(fract(c.xxx + K.xyz) * 6.0 - K.www);
    return c.z * mix(K.xxx, clamp(p - K.xxx, 0.0, 1.0), c.y);
}

void main() {
    vec4 s = texture(uSrc, vUv);
    float a = s.a;
    if (a <= 0.0001) {
        // Fully transparent pixels stay clean: no dark fringe from un-premultiplying.
        fragColor = vec4(0.0);
        return;
    }
    vec3 rgb = s.rgb / a;                 // un-premultiply
    vec3 hsv = rgb2hsv(rgb);
    hsv.x = fract(hsv.x + uHue / 360.0);
    hsv.y = clamp(hsv.y * uSat, 0.0, 1.0);
    hsv.z = clamp(hsv.z + uBright, 0.0, 1.0);
    rgb = hsv2rgb(hsv);
    rgb = clamp(rgb + uBalance * 0.5, 0.0, 1.0);
    fragColor = vec4(rgb * a, a);         // re-premultiply
}
"""

        // ---- separable gaussian blur (one pass; uDirection picks H or V) --------
        private const val BLUR_FRAGMENT_SHADER = """#version 300 es
precision highp float;
in vec2 vUv;
uniform sampler2D uSrc;
uniform vec2 uDirection;
uniform float uRadius;
out vec4 fragColor;

void main() {
    float r = clamp(uRadius, 0.0, 64.0);
    float sigma = max(r * 0.42, 0.0001);
    float inv = 1.0 / (2.0 * sigma * sigma);

    // Fixed 13-tap kernel (6 taps per side), no dynamic loop bounds.
    vec4 sum = texture(uSrc, vUv);
    float wsum = 1.0;
    for (int i = 1; i <= 6; i++) {
        float d = (float(i) / 6.0) * r;
        float w = exp(-d * d * inv);
        sum += (texture(uSrc, vUv + uDirection * d) + texture(uSrc, vUv - uDirection * d)) * w;
        wsum += 2.0 * w;
    }
    fragColor = sum / wsum;
}
"""

        // ---- bloom step 1: extract bright highlights ----------------------------
        private const val BLOOM_EXTRACT_FRAGMENT_SHADER = """#version 300 es
precision highp float;
in vec2 vUv;
uniform sampler2D uSrc;
uniform float uThreshold;
out vec4 fragColor;
void main() {
    vec4 c = texture(uSrc, vUv);
    float a = c.a;
    if (a <= 0.0001) {
        fragColor = vec4(0.0);
        return;
    }
    vec3 rgb = c.rgb / a;
    float lum = dot(rgb, vec3(0.299, 0.587, 0.114));
    float k = smoothstep(uThreshold, min(1.0, uThreshold + 0.35), lum);
    fragColor = vec4(rgb * k * a, a * k);
}
"""

        // ---- bloom step 3: add the blurred glow back over the source -------------
        private const val BLOOM_COMPOSITE_FRAGMENT_SHADER = """#version 300 es
precision highp float;
in vec2 vUv;
uniform sampler2D uSrc;
uniform sampler2D uGlow;
uniform float uBurn;
out vec4 fragColor;
void main() {
    vec4 s = texture(uSrc, vUv);
    vec4 g = texture(uGlow, vUv);
    vec3 rgb = s.rgb + g.rgb * uBurn * 1.8;
    float a = clamp(s.a + g.a * uBurn, 0.0, 1.0);
    rgb = min(rgb, vec3(a));
    fragColor = vec4(rgb, a);
}
"""

        // ---- 3x3 unsharp-mask sharpen --------------------------------------------
        private const val SHARPEN_FRAGMENT_SHADER = """#version 300 es
precision highp float;
in vec2 vUv;
uniform sampler2D uSrc;
uniform vec2 uTexel;
uniform float uAmount;
out vec4 fragColor;
void main() {
    vec4 c = texture(uSrc, vUv);
    vec4 n = texture(uSrc, vUv + vec2(0.0, -uTexel.y));
    vec4 s = texture(uSrc, vUv + vec2(0.0, uTexel.y));
    vec4 w = texture(uSrc, vUv + vec2(-uTexel.x, 0.0));
    vec4 e = texture(uSrc, vUv + vec2(uTexel.x, 0.0));
    vec4 nw = texture(uSrc, vUv + vec2(-uTexel.x, -uTexel.y));
    vec4 ne = texture(uSrc, vUv + vec2(uTexel.x, -uTexel.y));
    vec4 sw = texture(uSrc, vUv + vec2(-uTexel.x, uTexel.y));
    vec4 se = texture(uSrc, vUv + vec2(uTexel.x, uTexel.y));
    vec4 blur = (n + s + w + e + nw + ne + sw + se) * 0.125;
    vec4 sharp = c + (c - blur) * (uAmount * 2.5);
    sharp.a = clamp(sharp.a, 0.0, 1.0);
    sharp.rgb = clamp(sharp.rgb, vec3(0.0), vec3(sharp.a));
    fragColor = sharp;
}
"""

        // ---- liquify: displacement warp around the brush centre -----------------
        private const val LIQUIFY_FRAGMENT_SHADER = """#version 300 es
precision highp float;
in vec2 vUv;
uniform sampler2D uSrc;
uniform vec2 uCenter;
uniform vec2 uDelta;
uniform float uRadius;
uniform float uStrength;
uniform int uMode;
out vec4 fragColor;

void main() {
    vec2 d = vUv - uCenter;
    float dist = length(d);
    if (dist > uRadius) {
        fragColor = texture(uSrc, vUv);
        return;
    }
    float t = 1.0 - dist / uRadius;
    float fall = t * t * (3.0 - 2.0 * t);
    vec2 uv = vUv;
    if (uMode == 0) {
        // Push: drag pixels along the stroke direction.
        uv = vUv - uDelta * fall;
    } else if (uMode == 1) {
        // Twirl: rotate around the brush centre.
        float ang = fall * uStrength * 0.6;
        float c = cos(ang);
        float s = sin(ang);
        uv = uCenter + vec2(d.x * c - d.y * s, d.x * s + d.y * c);
    } else if (uMode == 2) {
        // Pinch: pull pixels inward.
        uv = vUv + d * fall * uStrength * 0.35;
    } else {
        // Expand: bloat pixels outward.
        uv = vUv - d * fall * uStrength * 0.35;
    }
    fragColor = texture(uSrc, clamp(uv, 0.0, 1.0));
}
"""

        // ---- RGB tone curves through a 256x1 LUT texture ----------------------
        private const val CURVES_FRAGMENT_SHADER = """#version 300 es
precision highp float;
in vec2 vUv;
uniform sampler2D uSrc;
uniform sampler2D uLut;
out vec4 fragColor;
void main() {
    vec4 c = texture(uSrc, vUv);
    float a = c.a;
    if (a <= 0.0001) { fragColor = vec4(0.0); return; }
    vec3 rgb = c.rgb / a;
    float r = texture(uLut, vec2(clamp(rgb.r, 0.0, 1.0), 0.5)).r;
    float g = texture(uLut, vec2(clamp(rgb.g, 0.0, 1.0), 0.5)).g;
    float b = texture(uLut, vec2(clamp(rgb.b, 0.0, 1.0), 0.5)).b;
    fragColor = vec4(vec3(r, g, b) * a, a);
}
"""

        // ---- gradient map: luminance -> 3-stop artistic palette ----------------
        private const val GRADIENT_MAP_FRAGMENT_SHADER = """#version 300 es
precision highp float;
in vec2 vUv;
uniform sampler2D uSrc;
uniform vec3 uC0;
uniform vec3 uC1;
uniform vec3 uC2;
uniform float uIntensity;
out vec4 fragColor;
void main() {
    vec4 c = texture(uSrc, vUv);
    float a = c.a;
    if (a <= 0.0001) { fragColor = vec4(0.0); return; }
    vec3 rgb = c.rgb / a;
    float l = clamp(dot(rgb, vec3(0.299, 0.587, 0.114)), 0.0, 1.0);
    vec3 grad = l < 0.5 ? mix(uC0, uC1, l * 2.0) : mix(uC1, uC2, (l - 0.5) * 2.0);
    rgb = mix(rgb, grad, clamp(uIntensity, 0.0, 1.0));
    fragColor = vec4(rgb * a, a);
}
"""

        // ---- chromatic aberration: radial RGB split -----------------------------
        private const val CHROMATIC_FRAGMENT_SHADER = """#version 300 es
precision highp float;
in vec2 vUv;
uniform sampler2D uSrc;
uniform float uDisplace;
uniform float uFalloff;
out vec4 fragColor;
void main() {
    vec4 c = texture(uSrc, vUv);
    float a = c.a;
    if (a <= 0.0001) { fragColor = vec4(0.0); return; }
    vec2 dir = vUv - vec2(0.5);
    float d = length(dir) * 2.0;
    float amt = uDisplace * 0.02 * (1.0 + d * uFalloff * 2.0);
    vec2 off = dir * amt;
    float r = texture(uSrc, clamp(vUv + off, 0.0, 1.0)).r;
    float g = c.g;
    float b = texture(uSrc, clamp(vUv - off, 0.0, 1.0)).b;
    fragColor = vec4(r, g, b, a);
}
"""

        // ---- comic halftone -----------------------------------------------------
        private const val HALFTONE_FRAGMENT_SHADER = """#version 300 es
precision highp float;
in vec2 vUv;
uniform sampler2D uSrc;
uniform float uDotSize;
uniform float uContrast;
out vec4 fragColor;
void main() {
    vec4 c = texture(uSrc, vUv);
    float a = c.a;
    if (a <= 0.0001) { fragColor = vec4(0.0); return; }
    vec3 rgb = c.rgb / a;
    float lum = clamp(dot(rgb, vec3(0.299, 0.587, 0.114)), 0.0, 1.0);
    float cells = mix(240.0, 40.0, clamp(uDotSize, 0.0, 1.0));
    vec2 g = vUv * cells;
    vec2 cell = fract(g) - 0.5;
    float dist = length(cell);
    float radius = sqrt(clamp(1.0 - lum, 0.0, 1.0)) * 0.62;
    float dots = 1.0 - smoothstep(radius - 0.08, radius + 0.08, dist);
    float k = mix(lum, dots, 0.35 + 0.65 * clamp(uContrast, 0.0, 1.0));
    vec3 tint = rgb / max(lum, 0.001);
    vec3 outRgb = clamp(tint * k, 0.0, 1.0);
    fragColor = vec4(outRgb * a, a);
}
"""

        // ---- onion skin: tinted, semi-transparent adjacent animation frames ----
        private const val ONION_FRAGMENT_SHADER = """#version 300 es
precision highp float;
in vec2 vUv;
uniform sampler2D uSrc;
uniform vec3 uTint;
uniform float uAlpha;
out vec4 fragColor;
void main() {
    vec4 c = texture(uSrc, vUv);
    fragColor = vec4(c.rgb * uTint * uAlpha, c.a * uAlpha);
}
"""

        // ---- selection: flat white fill (stencil mask) -------------------------
        // ---- selection colour fill: solid colour through the selection mask -----
        private const val SEL_FILL_FRAGMENT_SHADER = """#version 300 es
precision highp float;
in vec2 vUv;
uniform sampler2D uMask;
uniform vec4 uColor;
out vec4 fragColor;
void main() {
    float a = texture(uMask, vUv).a;
    fragColor = vec4(uColor.rgb * a, a);
}
"""

        private const val FLAT_FRAGMENT_SHADER = """#version 300 es
precision mediump float;
out vec4 fragColor;
void main() {
    fragColor = vec4(1.0);
}
"""

        // ---- selection: lift layer * mask into the floating selection texture ----
        private const val SEL_LIFT_FRAGMENT_SHADER = """#version 300 es
precision mediump float;
in vec2 vUv;
uniform sampler2D uLayer;
uniform sampler2D uMask;
out vec4 fragColor;
void main() {
    vec4 c = texture(uLayer, vUv);
    float m = texture(uMask, vUv).a;
    fragColor = c * m;
}
"""

        // ---- selection: erase the lifted pixels from the layer ------------------
        private const val SEL_ERASE_FRAGMENT_SHADER = """#version 300 es
precision mediump float;
in vec2 vUv;
uniform sampler2D uMask;
out vec4 fragColor;
void main() {
    fragColor = vec4(0.0, 0.0, 0.0, texture(uMask, vUv).a);
}
"""

        // ---- GPU smudge: update the carry patch (mix new sample with carried paint) ----
        private const val CARRY_FRAGMENT_SHADER = """#version 300 es
precision mediump float;
in vec2 vUv;
uniform sampler2D uLayer;
uniform sampler2D uCarryOld;
uniform sampler2D uBrushTex;
uniform vec2 uCenter;
uniform float uRadius;
uniform vec2 uCanvas;
uniform float uMix;
out vec4 fragColor;
void main() {
    vec2 local = vUv * 2.0 - 1.0;
    vec2 canvasPos = uCenter + local * uRadius;
    vec4 sampled = texture(uLayer, canvasPos / uCanvas);
    vec4 old = texture(uCarryOld, vUv);
    float mask = texture(uBrushTex, vUv).r;
    fragColor = mix(old, sampled, uMix) * mask;
}
"""

        // ---- GPU smudge: stamp the carried patch onto the layer ----------------
        private const val SMUDGE_FRAGMENT_SHADER = """#version 300 es
precision mediump float;
in vec2 vLocal;
in float vAlpha;
in float vSeed;
uniform sampler2D uBrushTex;
uniform sampler2D uCarry;
out vec4 fragColor;
void main() {
    vec2 uv = vLocal * 0.5 + 0.5;
    vec4 carry = texture(uCarry, uv);
    // An empty carry (blank canvas) must never deposit anything.
    if (carry.a < 0.004) discard;
    float mask = texture(uBrushTex, uv).r;
    float a = clamp(mask * vAlpha * 0.85, 0.0, 0.85);
    fragColor = vec4(carry.rgb * a, carry.a * a);
}
"""

        // ---- layer compositor: premultiplied blend modes ----------------------
        private const val BLEND_FRAGMENT_SHADER = """#version 300 es
precision mediump float;

in vec2 vUv;

uniform sampler2D uSrc;
uniform sampler2D uDst;
uniform sampler2D uMask;
uniform int uMode;
uniform float uOpacity;
uniform int uUseClip;
uniform vec3 uUvRowX;
uniform vec3 uUvRowY;
uniform sampler2D uLayerMask;
uniform int uUseLayerMask;

out vec4 fragColor;

vec3 colorDodge(vec3 dc, vec3 sc) {
    vec3 d = min(vec3(1.0), dc / max(1.0 - sc, vec3(0.00001)));
    d = mix(d, vec3(1.0), step(1.0, sc));
    d = mix(vec3(0.0), d, step(0.0001, dc));
    return d;
}

vec3 colorBurn(vec3 dc, vec3 sc) {
    vec3 d = 1.0 - min(vec3(1.0), (1.0 - dc) / max(sc, vec3(0.00001)));
    d = mix(d, vec3(0.0), step(sc, vec3(0.0001)));
    d = mix(vec3(1.0), d, step(0.0001, dc));
    return d;
}

float luma(vec3 c) { return dot(c, vec3(0.3, 0.59, 0.11)); }

vec3 clipColor(vec3 c) {
    float l = luma(c);
    float n = min(min(c.r, c.g), c.b);
    float x = max(max(c.r, c.g), c.b);
    if (n < 0.0) c = l + (c - l) * l / max(l - n, 0.00001);
    if (x > 1.0) c = l + (c - l) * (1.0 - l) / max(x - l, 0.00001);
    return c;
}

vec3 setLum(vec3 c, float l) { return clipColor(c + (l - luma(c))); }
float sat(vec3 c) { return max(max(c.r, c.g), c.b) - min(min(c.r, c.g), c.b); }
vec3 setSat(vec3 c, float s) {
    float mx = max(max(c.r, c.g), c.b);
    float mn = min(min(c.r, c.g), c.b);
    return (c - mn) * s / max(mx - mn, 0.00001);
}

vec3 blendColor(vec3 dc, vec3 sc, int mode) {
    if (mode == 1) return dc * sc;
    if (mode == 2) return dc + sc - dc * sc;
    if (mode == 3) return mix(2.0 * dc * sc, 1.0 - 2.0 * (1.0 - dc) * (1.0 - sc), step(0.5, dc));
    if (mode == 4) return min(vec3(1.0), dc + sc);
    if (mode == 5) return colorDodge(dc, sc);
    if (mode == 6) return min(dc, sc);
    if (mode == 7) return colorBurn(dc, sc);
    if (mode == 8) return max(vec3(0.0), dc + sc - 1.0);
    if (mode == 9) return max(dc, sc);
    if (mode == 10) return mix(dc, sc, step(luma(dc), luma(sc)));
    if (mode == 11) {
        vec3 low = 2.0 * dc * sc + dc * dc * (1.0 - 2.0 * sc);
        vec3 high = sqrt(max(dc, vec3(0.0))) * (2.0 * sc - 1.0) + 2.0 * dc * (1.0 - sc);
        return mix(low, high, step(0.5, sc));
    }
    if (mode == 12) return mix(2.0 * dc * sc, 1.0 - 2.0 * (1.0 - dc) * (1.0 - sc), step(0.5, sc));
    if (mode == 13) return abs(dc - sc);
    if (mode == 14) return dc + sc - 2.0 * dc * sc;
    if (mode == 15) return setLum(setSat(sc, sat(dc)), luma(dc));
    if (mode == 16) return setLum(setSat(dc, sat(sc)), luma(dc));
    if (mode == 17) return setLum(sc, luma(dc));
    if (mode == 18) return setLum(dc, luma(sc));
    return sc;
}

void main() {
    // Keyframe tweening: sample the layer through its inverse UV transform.
    vec2 luv = vec2(
        dot(uUvRowX.xy, vUv - 0.5) + 0.5 + uUvRowX.z,
        dot(uUvRowY.xy, vUv - 0.5) + 0.5 + uUvRowY.z
    );
    vec4 d = texture(uDst, vUv);
    if (luv.x < 0.0 || luv.x > 1.0 || luv.y < 0.0 || luv.y > 1.0) {
        fragColor = vec4(d.rgb, d.a);
        return;
    }
    vec4 s = texture(uSrc, luv);

    float mask = 1.0;
    if (uUseClip == 1) {
        mask = texture(uMask, vUv).a;
    }

    float a = clamp(s.a * uOpacity * mask, 0.0, 1.0);
    if (uUseLayerMask == 1) {
        // Non-destructive mask: finalAlpha = layerAlpha * maskLuminance.
        a *= texture(uLayerMask, luv).r;
    }
    vec3 sc = s.a > 0.0001 ? s.rgb / s.a : vec3(0.0);
    float da = d.a;
    vec3 dc = da > 0.0001 ? d.rgb / da : vec3(0.0);

    vec3 blended = blendColor(dc, sc, uMode);
    vec3 cs = mix(sc, blended, da);

    vec3 co = a * cs + (1.0 - a) * d.rgb;
    float ao = a + da * (1.0 - a);

    fragColor = vec4(co, ao);
}
"""
    }

    /** Called on the GL thread whenever undo/redo availability may have changed. */
    var onHistoryChanged: ((Boolean, Boolean) -> Unit)? = null

    /** Called on the GL thread with a top-first snapshot whenever the layer stack changes. */
    var onLayersChanged: ((List<LayerInfo>) -> Unit)? = null

    /** Called on the GL thread with a freshly rendered thumbnail of a layer. */
    var onThumbnail: ((Int, Bitmap) -> Unit)? = null

    /** Called on the GL thread with the colour picked by the eyedropper. */
    var onColorPicked: ((Int) -> Unit)? = null

    /** Called on the GL thread with a magnified patch around the eyedropper point. */
    var onLoupePatch: ((Bitmap) -> Unit)? = null

    /** Called on the GL thread with the full-resolution composite for PNG export. */
    var onExportReady: ((Bitmap) -> Unit)? = null

    /** The layer stack (created here, GL work happens on the GL thread). */
    val layers = LayerManager(canvasW, canvasH, MAX_LAYERS)

    private var undoManager: UndoManager? = null

    // ---- GL objects -----------------------------------------------------------
    private var compFboA = 0
    private var compFboB = 0
    private var compTexA = 0
    private var compTexB = 0

    /** Whichever composite texture holds the latest bottom-to-top result. */
    private var compositeTex = 0

    /** FBO that [compositeTex] is attached to (used by the eyedropper readback). */
    private var compositeFbo = 0

    private var thumbFbo = 0
    private var thumbTex = 0

    private var brushProgram = 0
    private var quadProgram = 0
    private var checkerProgram = 0
    private var shadowProgram = 0
    private var blendProgram = 0
    private var smudgeProgram = 0
    private var pickupProgram = 0
    private var lineProgram = 0
    private var lineVbo = 0
    private var uLineMatrix = -1
    private var uLineColor = -1
    private var guideVertexCount = 0
    private var guideScratch: FloatBuffer? = null

    /** Symmetry state: which axes the dabs are mirrored across. */
    val symmetry = SymmetryManager()

    /** Dabs expanded by the symmetry transforms (built once per frame). */
    private var expanded = FloatArray(0)
    private var expandedCount = 0

    private var uBrushViewProj = -1
    private var uBrushColor = -1
    private var uBrushGrainTex = -1
    private var uBrushCanvasSize = -1
    private var uBrushWetTex = -1
    private var uBrushWetMix = -1
    private var uBrushDualTex = -1
    private var uBrushDualOn = -1
    private var dualTex = 0
    private var appliedDualIndex = -1
    private var uBrushUseGrainTex = -1
    private var uBrushGrainTile = -1
    private var grainTex = 0
    private var appliedGrainName: String? = null
    private var appliedShapeName: String? = null
    private var assetShapeTex = 0

    /** Loads a bundled asset bitmap by name ("shapes/x", "grains/y"); set by the view. */
    var assetBitmapLoader: ((String) -> Bitmap?)? = null
    private var uBrushGrain = -1
    private var uBrushWetEdge = -1
    private var uBrushIsEraser = -1
    private var uBrushSampler = -1

    private var uQuadMatrix = -1
    private var uQuadSize = -1
    private var uQuadSampler = -1

    private var uCheckerMatrix = -1
    private var uCheckerSize = -1
    private var uCheckerCells = -1

    private var uShadowMatrix = -1
    private var uShadowSize = -1
    private var uShadowCanvas = -1
    private var uShadowMargin = -1

    private var uBlendMatrix = -1
    private var uBlendSize = -1
    private var uBlendSrc = -1
    private var uBlendDst = -1
    private var uBlendMask = -1
    private var uBlendMode = -1
    private var uBlendOpacity = -1
    private var uBlendClip = -1

    private var uSmudgeViewProj = -1
    private var uSmudgeBrush = -1
    private var uSmudgeCarry = -1

    private var uPickupMatrix = -1
    private var uPickupSize = -1
    private var uPickupLayer = -1
    private var uPickupBrush = -1
    private var uPickupCenter = -1
    private var uPickupRadius = -1
    private var uPickupCanvas = -1
    private var uPickupOld = -1
    private var uPickupMix = -1

    private var quadVbo = 0        // unit quad, [0,1]^2
    private var brushQuadVbo = 0   // dab quad, [-1,1]^2
    private var instanceVbo = 0    // dab instances

    private var brushTex = 0

    /** Procedural stamp generator (BrushTextureGenerator.kt). */
    private val textureGenerator = BrushTextureGenerator()
    private var appliedTextureKind = -1
    private var appliedHardness = -1f

    private var strokeMode = ToolMode.BRUSH

    // ---- colour adjustments ----------------------------------------------------
    private var adjSourceFbo = 0
    private var adjSourceTex = 0
    private var adjProgram = 0
    private var uAdjMatrix = -1
    private var uAdjSize = -1
    private var uAdjSrc = -1
    private var uAdjHue = -1
    private var uAdjSat = -1
    private var uAdjBright = -1
    private var uAdjBalance = -1
    private var adjActive = false

    // ---- liquify + time-lapse ---------------------------------------------------
    private var liquifyProgram = 0
    private var uLiqMatrix = -1
    private var uLiqSize = -1
    private var uLiqSrc = -1
    private var uLiqCenter = -1
    private var uLiqDelta = -1
    private var uLiqRadius = -1
    private var uLiqStrength = -1
    private var uLiqMode = -1
    private val liqFbo = IntArray(2)
    private val liqTex = IntArray(2)
    private var liqCur = 0
    private var liqActive = false

    private var tlFbo = 0
    private var tlTex = 0
    private var galFbo = 0
    private var galTex = 0
    private var galScratch: ByteBuffer? = null
    private var tlScratch: ByteBuffer? = null

    /** Called on the GL thread with a 720x720 keyframe for the time-lapse. */
    var onTimeLapseFrame: ((Bitmap) -> Unit)? = null

    /** Called on the GL thread with every layer bitmap + the thumbnail for a save. */
    var onProjectCaptured: ((List<LayerSaveData>, Bitmap, Int) -> Unit)? = null

    /** Called on the GL thread with the active layer's pixels for a ColorDrop fill. */
    var onColorDropPixels: ((IntArray, Int, Int) -> Unit)? = null

    // ---- colour grading filters (curves / gradient map / chromatic / halftone) ---
    private var curvesProgram = 0
    private var gradientProgram = 0
    private var chromaticProgram = 0
    private var halftoneProgram = 0
    private var uCurvesMatrix = -1
    private var uCurvesSize = -1
    private var uCurvesSrc = -1
    private var uCurvesLut = -1
    private var uGradMatrix = -1
    private var uGradSize = -1
    private var uGradSrc = -1
    private var uGradC0 = -1
    private var uGradC1 = -1
    private var uGradC2 = -1
    private var uGradIntensity = -1
    private var uChromaMatrix = -1
    private var uChromaSize = -1
    private var uChromaSrc = -1
    private var uChromaDisplace = -1
    private var uChromaFalloff = -1
    private var uHalfMatrix = -1
    private var uHalfSize = -1
    private var uHalfSrc = -1
    private var uHalfDotSize = -1
    private var uHalfContrast = -1
    private var curveLutTex = 0
    private var gradC0 = floatArrayOf(0f, 0f, 0f)
    private var gradC1 = floatArrayOf(0.5f, 0.5f, 0.5f)
    private var gradC2 = floatArrayOf(1f, 1f, 1f)

    // ---- animation onion skin + export -----------------------------------------
    private var onionProgram = 0
    private var uOnionMatrix = -1
    private var uOnionSize = -1
    private var uOnionSrc = -1
    private var uOnionTint = -1
    private var uOnionAlpha = -1
    private var onionEnabled = false
    private var onionFrames = 2
    private var onionOpacity = 1f
    private var blendPrimary = false
    private var pinnedBgId = -1
    private var pinnedFgId = -1
    private var animationPreview = false
    private var uBlendUvX = -1
    private var uBlendUvY = -1
    private var uBlendLayerMask = -1
    private var uBlendUseMask = -1
    private var maskEditLayerId = -1
    private var keyframeLayerId = -1
    private val keyframeUv = FloatArray(6)
    private var keyframeOpacity = 1f

    /** 64x64 white-backed frame thumbnail for the animation timeline strip. */
    var onFrameThumbnail: ((Int, Bitmap) -> Unit)? = null
    private var exportFbo = 0
    private var exportTex = 0
    private var exportSize = 0

    // ---- text tool ------------------------------------------------------------
    private var textTex = 0
    private var textW = 0
    private var textH = 0
    private val textMatrix = FloatArray(16)
    private val textMvp = FloatArray(16)
    private var textLayerId = -1

    // ---- reference window snapshot / photo import -------------------------------
    private var refFbo = 0
    private var refTex = 0
    private var refScratch: ByteBuffer? = null
    private val photoMatrix = FloatArray(16)
    private val photoMvp = FloatArray(16)

    /** Called on the GL thread with a 256x256 overview of the composited artwork. */
    var onReferenceBitmap: ((Bitmap) -> Unit)? = null

    // multi-pass blur / bloom targets
    private var blurFboA = 0
    private var blurTexA = 0
    private var blurFboB = 0
    private var blurTexB = 0
    private var blurProgram = 0
    private var bloomExtractProgram = 0
    private var bloomCompositeProgram = 0
    private var sharpenProgram = 0
    private var uBlurMatrix = -1
    private var uBlurSize = -1
    private var uBlurSrc = -1
    private var uBlurDir = -1
    private var uBlurRadius = -1
    private var uBloomExtractMatrix = -1
    private var uBloomExtractSize = -1
    private var uBloomExtractSrc = -1
    private var uBloomExtractThreshold = -1
    private var uBloomCompMatrix = -1
    private var uBloomCompSize = -1
    private var uBloomCompSrc = -1
    private var uBloomCompGlow = -1
    private var uBloomCompBurn = -1
    private var uSharpenMatrix = -1
    private var uSharpenSize = -1
    private var uSharpenSrc = -1
    private var uSharpenTexel = -1
    private var uSharpenAmount = -1

    // ---- selection / transform ------------------------------------------------
    private var selMaskFbo = 0
    private var selMaskTex = 0
    private var selStencilRb = 0
    private var selFbo = 0
    private var selTex = 0
    private var polyVbo = 0
    private var flatProgram = 0
    private var selLiftProgram = 0
    private var selEraseProgram = 0
    private var uFlatMatrix = -1
    private var uFlatSize = -1
    private var selFillProgram = 0
    private var uSelFillMatrix = -1
    private var uSelFillSize = -1
    private var uSelFillMask = -1
    private var uSelFillColor = -1
    private var uSelLiftMatrix = -1
    private var uSelLiftSize = -1
    private var uSelLiftLayer = -1
    private var uSelLiftMask = -1
    private var uSelEraseMatrix = -1
    private var uSelEraseSize = -1
    private var uSelEraseMask = -1

    /** True while lifted pixels float above the layer (transform in progress). */
    private var selFloating = false

    // ---- animated camera track (zoom / pan / rotation + impact shake) -----------
    private var camTrackActive = false
    private var camTrackZoom = 1f
    private var camTrackPanX = 0f
    private var camTrackPanY = 0f
    private var camTrackRot = 0f
    private val camTrackMatrix = FloatArray(16)
    private val camTrackMvp = FloatArray(16)
    private val camTrackScale = FloatArray(16)

    /** Applies the interpolated camera track state (called from the animation loop). */
    fun setCameraTrack(active: Boolean, zoom: Float, panX: Float, panY: Float, rotDeg: Float) {
        camTrackActive = active
        camTrackZoom = zoom.coerceIn(0.2f, 8f)
        camTrackPanX = panX
        camTrackPanY = panY
        camTrackRot = rotDeg
    }

    /** Builds the 2D camera transform around the canvas centre. */
    private fun buildCameraTrackMatrix() {
        val cx = canvasW * 0.5f
        val cy = canvasH * 0.5f
        Matrix.setIdentityM(camTrackMatrix, 0)
        Matrix.translateM(camTrackMatrix, 0, cx + camTrackPanX, cy + camTrackPanY, 0f)
        Matrix.rotateM(camTrackMatrix, 0, camTrackRot, 0f, 0f, 1f)
        Matrix.scaleM(camTrackMatrix, 0, camTrackZoom, camTrackZoom, 1f)
        Matrix.translateM(camTrackMatrix, 0, -cx, -cy, 0f)
    }
    private val meshWarp = MeshWarpRenderer()
    private var selWarpMode = 0
    private val selMeshPoints = FloatArray(32)
    private val selUvRect = FloatArray(4)

    /** Canvas-space transform of the floating selection. */
    private val selMatrix = FloatArray(16)
    private val selMvp = FloatArray(16)

    /** Ping-pong pair of small FBOs/textures the smudge tool carries along the stroke. */
    private val carryFbo = IntArray(2)
    private val carryTex = IntArray(2)
    private var carryIndex = 0
    private var strokeAlphaLock = false

    private var compositeDirty = true

    // ---- dab queue (GL thread only) -------------------------------------------
    private var pending = FloatArray(STRIDE * 512)
    private var pendingCount = 0

    private val instanceScratch: FloatBuffer = ByteBuffer
        .allocateDirect(MAX_INSTANCES * STRIDE * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()

    private val pickScratch: ByteBuffer = ByteBuffer
        .allocateDirect(4)
        .order(ByteOrder.nativeOrder())

    private val patchScratch: ByteBuffer = ByteBuffer
        .allocateDirect(PATCH_SIZE * PATCH_SIZE * 4)
        .order(ByteOrder.nativeOrder())

    private val thumbScratch: ByteBuffer = ByteBuffer
        .allocateDirect(THUMB_SIZE * THUMB_SIZE * 4)
        .order(ByteOrder.nativeOrder())

    // ---- matrices ---------------------------------------------------------------
    /** Canvas pixels -> FBO NDC. y is flipped so that texture v grows with canvas y. */
    private val canvasOrtho = FloatArray(16)

    private val viewMatrix = FloatArray(16)

    private val shadowMatrix = FloatArray(16)

    /** [0,1]^2 -> NDC. */
    private val unitToNdc = FloatArray(16)

    init {
        canvasOrtho.fill(0f)
        canvasOrtho[0] = 2f / canvasW
        canvasOrtho[5] = 2f / canvasH
        canvasOrtho[10] = 1f
        canvasOrtho[12] = -1f
        canvasOrtho[13] = -1f
        canvasOrtho[15] = 1f

        unitToNdc.fill(0f)
        unitToNdc[0] = 2f
        unitToNdc[5] = 2f
        unitToNdc[10] = 1f
        unitToNdc[12] = -1f
        unitToNdc[13] = -1f
        unitToNdc[15] = 1f
    }

    // =====================================================================
    // GLSurfaceView.Renderer
    // =====================================================================

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        releaseGl()

        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glDisable(GLES30.GL_DITHER)

        buildPrograms()
        buildBuffers()
        createBrushTexture()
        createCompositeTargets()
        createThumbnailTarget()
        createCarryTarget()
        buildGuideProgram()
        createSelectionTargets()
        createAdjustmentTarget()
        createBlurTargets()
        createReferenceTarget()
        createLiquifyTargets()
        createTimeLapseTarget()
        createGalleryThumbTarget()

        layers.initialize()
        undoManager = UndoManager(layers, canvasW, canvasH)
        pendingCount = 0
        compositeDirty = true
        notifyLayers()
        notifyHistory()

        // Fill the layers panel thumbnails for the layers that already exist.
        for (i in 0 until layers.count) {
            val layer = layers.get(i)
            if (!layer.isBackground) requestThumbnail(layer.id)
        }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        camera.viewportWidth = width
        camera.viewportHeight = height
        GLES30.glViewport(0, 0, width, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        if (compFboA == 0) return
        ensureBrushTexture()
        drawPendingDabs()
        if (compositeDirty) {
            compositeLayers()
            compositeDirty = false
        }
        drawToScreen()
    }

    // =====================================================================
    // Stroke commands (GL thread)
    // =====================================================================

    /** Called after the brush preset changed: the stamp texture is regenerated on the next frame. */
    fun onBrushChanged() {
        ensureBrushTexture()
    }

    /** Active tool on the GL thread (kept in sync by [setTool]). */
    var currentTool: ToolMode = ToolMode.BRUSH
        private set

    /** Called on the GL thread when the tool button changes (Brush / Smudge / Eraser). */
    fun setTool(tool: ToolMode) {
        currentTool = tool
    }

    /** Starts a stroke: flush what is queued, snapshot the layer for undo, latch the brush state. */
    fun beginStroke() {
        drawPendingDabs()
        val active = layers.activeLayer ?: return

        if (active.isBackground) {
            // The background layer cannot be painted on: add a layer above it instead.
            if (layers.paintLayerCount >= MAX_LAYERS) return
            val created = layers.createLayerAboveActive()
            undoManager?.pushLayerAdded(created.id, layers.indexOf(created.id))
            notifyLayers()
        } else {
            undoManager?.pushPixels(active.id)
        }

        val target = layers.activeLayer ?: return
        strokeMode = currentTool
        strokeAlphaLock = target.alphaLock
        if (strokeMode == ToolMode.SMUDGE) clearCarry()
        notifyHistory()
    }

    /** Appends a batch of dab instances: `count` dabs of [STRIDE] floats each. */
    fun submitDabs(data: FloatArray, count: Int) {
        if (count <= 0) return
        val needed = (pendingCount + count) * STRIDE
        if (needed > pending.size) {
            var newSize = pending.size * 2
            while (newSize < needed) newSize *= 2
            pending = pending.copyOf(newSize)
        }
        System.arraycopy(data, 0, pending, pendingCount * STRIDE, count * STRIDE)
        pendingCount += count
    }

    /** Ends a stroke: draws the tail and refreshes the active layer's thumbnail. */
    fun endStroke() {
        drawPendingDabs()
        val layer = layers.activeLayer ?: return
        if (!layer.isBackground) requestThumbnail(layer.id)
    }

    fun undo() {
        drawPendingDabs()
        if (undoManager?.undo() == true) {
            markDirty()
            notifyLayers()
            notifyHistory()
        }
    }

    fun redo() {
        drawPendingDabs()
        if (undoManager?.redo() == true) {
            markDirty()
            notifyLayers()
            notifyHistory()
        }
    }

    /** Clears the active layer (undoable). */
    fun clearActiveLayer() {
        val layer = layers.activeLayer ?: return
        clearLayer(layer.id)
    }

    /** Clears one layer (undoable). */
    fun clearLayer(id: Int) {
        drawPendingDabs()
        val layer = layers.findById(id) ?: return
        if (layer.isBackground) return
        undoManager?.pushPixels(id)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, layer.fbo)
        GLES30.glViewport(0, 0, canvasW, canvasH)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glClearColor(0f, 0f, 0f, 0f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        markDirty()
        notifyHistory()
        requestThumbnail(id)
    }

    // =====================================================================
    // Layer commands (GL thread)
    // =====================================================================

    fun addLayer() {
        drawPendingDabs()
        if (layers.paintLayerCount >= MAX_LAYERS) return
        val created = layers.createLayerAboveActive()
        undoManager?.pushLayerAdded(created.id, layers.indexOf(created.id))
        markDirty()
        notifyLayers()
        notifyHistory()
    }

    fun deleteLayer(id: Int) {
        val layer = layers.findById(id) ?: return
        if (layer.isBackground) return
        drawPendingDabs()
        undoManager?.pushLayerDeleted(id, layers.indexOf(id))
        layers.removeLayer(id)
        markDirty()
        notifyLayers()
        notifyHistory()
    }

    fun duplicateLayer(id: Int) {
        val source = layers.findById(id) ?: return
        if (source.isBackground) return
        drawPendingDabs()
        if (layers.paintLayerCount >= MAX_LAYERS) return
        val copy = layers.duplicateLayer(id) ?: return
        blitTexture(source.texture, copy.fbo)
        layers.setActive(copy.id)
        undoManager?.pushLayerAdded(copy.id, layers.indexOf(copy.id))
        markDirty()
        notifyLayers()
        notifyHistory()
        requestThumbnail(copy.id)
    }

    fun moveLayer(id: Int, delta: Int) {
        if (layers.moveLayer(id, delta)) {
            markDirty()
            notifyLayers()
        }
    }

    fun setActiveLayer(id: Int) {
        // Flush any queued dabs into the frame that was active when they were made so
        // strokes can never leak into the newly selected frame.
        drawPendingDabs()
        if (layers.setActive(id)) {
            compositeDirty = true
            notifyLayers()
            notifyHistory()
        }
    }

    fun setLayerOpacity(id: Int, opacity: Float) {
        val layer = layers.findById(id) ?: return
        layer.opacity = opacity.coerceIn(0f, 1f)
        markDirty()
        notifyLayers()
    }

    fun setLayerBlendMode(id: Int, mode: BlendMode) {
        val layer = layers.findById(id) ?: return
        layer.blendMode = mode
        markDirty()
        notifyLayers()
    }

    fun setLayerVisible(id: Int, visible: Boolean) {
        val layer = layers.findById(id) ?: return
        layer.isVisible = visible
        markDirty()
        notifyLayers()
    }

    fun setLayerAlphaLock(id: Int, lock: Boolean) {
        val layer = layers.findById(id) ?: return
        layer.alphaLock = lock
        notifyLayers()
    }

    fun setLayerClipped(id: Int, clipped: Boolean) {
        val layer = layers.findById(id) ?: return
        layer.isClipped = clipped
        markDirty()
        notifyLayers()
    }

    fun setBackgroundColor(color: Int) {
        val bg = layers.findById(LayerManager.BACKGROUND_ID) ?: return
        bg.color = color
        markDirty()
        notifyLayers()
    }

    fun setBackgroundVisible(visible: Boolean) {
        val bg = layers.findById(LayerManager.BACKGROUND_ID) ?: return
        bg.isVisible = visible
        markDirty()
        notifyLayers()
    }

    /**
     * Renders a 64x64 preview of one animation frame composited over a white background
     * (so dark pencil / ink lines stay visible in the dark timeline card).
     */
    fun requestFrameThumbnail(layerId: Int) {
        val layer = layers.findById(layerId) ?: return
        if (layer.isBackground || thumbFbo == 0 || quadProgram == 0) return
        val size = FRAME_THUMB_SIZE

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, thumbFbo)
        GLES30.glViewport(0, 0, size, size)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glClearColor(1f, 1f, 1f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glUseProgram(quadProgram)
        GLES30.glUniformMatrix4fv(uQuadMatrix, 1, false, unitToNdc, 0)
        GLES30.glUniform2f(uQuadSize, 1f, 1f)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, layer.texture)
        GLES30.glUniform1i(uQuadSampler, 0)
        drawUnitQuad()
        GLES30.glDisable(GLES30.GL_BLEND)

        val scratch = ByteBuffer.allocateDirect(size * size * 4).order(ByteOrder.nativeOrder())
        scratch.clear()
        GLES30.glReadPixels(0, 0, size, size, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, scratch)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)

        val pixels = IntArray(size * size)
        scratch.rewind()
        scratch.asIntBuffer().get(pixels)
        for (i in pixels.indices) {
            val c = pixels[i]
            pixels[i] = (c and 0xFF00FF00.toInt()) or
                ((c and 0x00FF0000) ushr 16) or
                ((c and 0x000000FF) shl 16)
        }
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, size, 0, 0, size, size)
        onFrameThumbnail?.invoke(layerId, bitmap)
    }

    /** Renders a fresh thumbnail of one layer and hands the bitmap to [onThumbnail]. */
    fun requestThumbnail(layerId: Int) {
        val layer = layers.findById(layerId) ?: return
        if (layer.isBackground || thumbFbo == 0 || quadProgram == 0) return

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, thumbFbo)
        GLES30.glViewport(0, 0, THUMB_SIZE, THUMB_SIZE)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glUseProgram(quadProgram)
        GLES30.glUniformMatrix4fv(uQuadMatrix, 1, false, unitToNdc, 0)
        GLES30.glUniform2f(uQuadSize, 1f, 1f)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, layer.texture)
        GLES30.glUniform1i(uQuadSampler, 0)
        drawUnitQuad()

        thumbScratch.clear()
        GLES30.glReadPixels(
            0, 0, THUMB_SIZE, THUMB_SIZE,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, thumbScratch
        )
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)

        val pixels = IntArray(THUMB_SIZE * THUMB_SIZE)
        for (i in pixels.indices) {
            val o = i * 4
            val r = thumbScratch.get(o).toInt() and 0xFF
            val g = thumbScratch.get(o + 1).toInt() and 0xFF
            val b = thumbScratch.get(o + 2).toInt() and 0xFF
            val a = thumbScratch.get(o + 3).toInt() and 0xFF
            // Composite over a light checkerboard so black ink stays visible in the
            // dark layers drawer.
            val tx = (i % THUMB_SIZE) / 8
            val ty = (i / THUMB_SIZE) / 8
            val bg = if (((tx + ty) and 1) == 0) 255 else 226
            val inv = 255 - a
            val rr = (r * a + bg * inv) / 255
            val gg = (g * a + bg * inv) / 255
            val bb = (b * a + bg * inv) / 255
            pixels[i] = (0xFF shl 24) or (rr shl 16) or (gg shl 8) or bb
        }
        val bitmap = Bitmap.createBitmap(THUMB_SIZE, THUMB_SIZE, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, THUMB_SIZE, 0, 0, THUMB_SIZE, THUMB_SIZE)
        onThumbnail?.invoke(layerId, bitmap)
    }

    /**
     * Eyedropper: reads the composited pixel at a canvas position and reports the
     * un-premultiplied colour through [onColorPicked], plus a small magnified patch
     * around the point for the loupe centre ([onLoupePatch]).
     */
    fun pickColor(canvasX: Float, canvasY: Float) {
        if (compositeFbo == 0) return
        val x = canvasX.toInt().coerceIn(0, canvasW - 1)
        val y = canvasY.toInt().coerceIn(0, canvasH - 1)

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, compositeFbo)

        pickScratch.clear()
        GLES30.glReadPixels(x, y, 1, 1, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, pickScratch)

        val patchX = (x - PATCH_SIZE / 2).coerceIn(0, canvasW - PATCH_SIZE)
        val patchY = (y - PATCH_SIZE / 2).coerceIn(0, canvasH - PATCH_SIZE)
        patchScratch.clear()
        GLES30.glReadPixels(
            patchX, patchY, PATCH_SIZE, PATCH_SIZE,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, patchScratch
        )
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)

        val r = pickScratch.get(0).toInt() and 0xFF
        val g = pickScratch.get(1).toInt() and 0xFF
        val b = pickScratch.get(2).toInt() and 0xFF
        val a = pickScratch.get(3).toInt() and 0xFF

        val color = if (a == 0) {
            Color.WHITE
        } else {
            // The composite is premultiplied: un-premultiply before showing the colour.
            Color.rgb(
                (r * 255 / a).coerceIn(0, 255),
                (g * 255 / a).coerceIn(0, 255),
                (b * 255 / a).coerceIn(0, 255)
            )
        }
        onColorPicked?.invoke(color)

        val count = PATCH_SIZE * PATCH_SIZE
        val pixels = IntArray(count)
        for (i in 0 until count) {
            val o = i * 4
            val pr = patchScratch.get(o).toInt() and 0xFF
            val pg = patchScratch.get(o + 1).toInt() and 0xFF
            val pb = patchScratch.get(o + 2).toInt() and 0xFF
            val pa = patchScratch.get(o + 3).toInt() and 0xFF
            pixels[i] = (pa shl 24) or (pr shl 16) or (pg shl 8) or pb
        }
        val patch = Bitmap.createBitmap(PATCH_SIZE, PATCH_SIZE, Bitmap.Config.ARGB_8888)
        patch.setPixels(pixels, 0, PATCH_SIZE, 0, 0, PATCH_SIZE, PATCH_SIZE)
        onLoupePatch?.invoke(patch)
    }

    /**
     * Reads the composited canvas back as a full-resolution bitmap (PNG export).
     * With [transparent] the Background layer is hidden for the readback, so the
     * exported PNG carries true alpha. Row 0 of the composite FBO is the top of the
     * canvas, which is exactly the row order a Bitmap expects.
     */
    // =====================================================================
    // Crop & Resize canvas (runtime, keeps the GL context alive)
    // =====================================================================

    /** Deletes every canvas-sized render target so they can be rebuilt at a new size. */
    private fun deleteCanvasTargets() {
        val textures = intArrayOf(
            compTexA, compTexB, thumbTex, carryTex[0], carryTex[1], selMaskTex, selTex,
            adjSourceTex, blurTexA, blurTexB, refTex, liqTex[0], liqTex[1], tlTex, galTex,
            exportTex
        )
        for (t in textures) if (t != 0) GLES30.glDeleteTextures(1, intArrayOf(t), 0)
        compTexA = 0; compTexB = 0; thumbTex = 0
        carryTex[0] = 0; carryTex[1] = 0
        selMaskTex = 0; selTex = 0
        adjSourceTex = 0; blurTexA = 0; blurTexB = 0; refTex = 0
        liqTex[0] = 0; liqTex[1] = 0
        tlTex = 0; galTex = 0; exportTex = 0
        compositeTex = 0

        val fbos = intArrayOf(
            compFboA, compFboB, thumbFbo, carryFbo[0], carryFbo[1], selMaskFbo, selFbo,
            adjSourceFbo, blurFboA, blurFboB, refFbo, liqFbo[0], liqFbo[1], tlFbo, galFbo,
            exportFbo
        )
        for (f in fbos) if (f != 0) GLES30.glDeleteFramebuffers(1, intArrayOf(f), 0)
        compFboA = 0; compFboB = 0; thumbFbo = 0
        carryFbo[0] = 0; carryFbo[1] = 0
        selMaskFbo = 0; selFbo = 0
        adjSourceFbo = 0; blurFboA = 0; blurFboB = 0; refFbo = 0
        liqFbo[0] = 0; liqFbo[1] = 0
        tlFbo = 0; galFbo = 0; exportFbo = 0
    }

    /** Draws [bitmap] into [layer] at the crop offset (new canvas size). */
    private fun uploadBitmapToLayer(layer: PaintLayer, bitmap: Bitmap, offsetX: Int, offsetY: Int) {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        val tex = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)

        val m = FloatArray(16)
        val mvp = FloatArray(16)
        Matrix.setIdentityM(m, 0)
        Matrix.translateM(m, 0, -offsetX.toFloat(), -offsetY.toFloat(), 0f)
        Matrix.multiplyMM(mvp, 0, canvasOrtho, 0, m, 0)

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, layer.fbo)
        GLES30.glViewport(0, 0, canvasW, canvasH)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glUseProgram(quadProgram)
        GLES30.glUniformMatrix4fv(uQuadMatrix, 1, false, mvp, 0)
        GLES30.glUniform2f(uQuadSize, bitmap.width.toFloat(), bitmap.height.toFloat())
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
        GLES30.glUniform1i(uQuadSampler, 0)
        drawUnitQuad()
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glDeleteTextures(1, intArrayOf(tex), 0)
    }

    /**
     * Crop & Resize: GPU FBO pass that copies every layer into new (newW x newH) FBOs at
     * the crop offset, rebuilds every render target, updates the ortho projection and
     * clears the undo history. Runs on the GL thread.
     */
    fun resizeCanvas(newW: Int, newH: Int, offsetX: Int, offsetY: Int) {
        val w = newW.coerceIn(256, 4096)
        val h = newH.coerceIn(256, 4096)
        if (w == canvasW && h == canvasH && offsetX == 0 && offsetY == 0) return
        drawPendingDabs()

        val saved = ArrayList<Pair<PaintLayer, Bitmap>>()
        for (i in 0 until layers.count) {
            val l = layers.get(i)
            if (l.isBackground) continue
            val bmp = readLayerBitmap(l) ?: continue
            saved.add(Pair(l, bmp))
        }

        deleteCanvasTargets()
        canvasW = w
        canvasH = h
        canvasOrtho[0] = 2f / canvasW
        canvasOrtho[5] = 2f / canvasH
        layers.rebuildGl(w, h)

        createCompositeTargets()
        createThumbnailTarget()
        createCarryTarget()
        createSelectionTargets()
        createAdjustmentTarget()
        createBlurTargets()
        createReferenceTarget()
        createLiquifyTargets()
        createTimeLapseTarget()
        createGalleryThumbTarget()

        undoManager?.release()
        undoManager = UndoManager(layers, canvasW, canvasH)

        for ((layer, bmp) in saved) uploadBitmapToLayer(layer, bmp, offsetX, offsetY)

        selFloating = false
        adjActive = false
        compositeDirty = true
        notifyLayers()
        notifyHistory()
    }

    fun exportBitmap(transparent: Boolean) {
        if (compositeFbo == 0) return

        val bg = layers.findById(LayerManager.BACKGROUND_ID)
        val restoreBackground = transparent && bg != null && bg.isVisible
        if (restoreBackground && bg != null) {
            bg.isVisible = false
            compositeLayers()
        }

        val n = canvasW * canvasH
        val buffer = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder())
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, compositeFbo)
        GLES30.glReadPixels(
            0, 0, canvasW, canvasH,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buffer
        )
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)

        val pixels = IntArray(n)
        for (i in 0 until n) {
            val o = i * 4
            val r = buffer.get(o).toInt() and 0xFF
            val g = buffer.get(o + 1).toInt() and 0xFF
            val b = buffer.get(o + 2).toInt() and 0xFF
            val a = buffer.get(o + 3).toInt() and 0xFF
            pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        val bitmap = Bitmap.createBitmap(canvasW, canvasH, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, canvasW, 0, 0, canvasW, canvasH)

        if (restoreBackground && bg != null) {
            bg.isVisible = true
            compositeLayers()
        }
        compositeDirty = false

        onExportReady?.invoke(bitmap)
    }

    /** Deletes every GL object this renderer owns. */
    fun releaseGl() {
        val mgr = undoManager
        if (mgr != null) {
            mgr.release()
            undoManager = null
        }
        layers.release()

        for (p in intArrayOf(brushProgram, quadProgram, checkerProgram, blendProgram, shadowProgram, smudgeProgram, pickupProgram, lineProgram, flatProgram, selLiftProgram, selEraseProgram, adjProgram, blurProgram, bloomExtractProgram, bloomCompositeProgram, sharpenProgram, liquifyProgram, onionProgram, selFillProgram, curvesProgram, gradientProgram, chromaticProgram, halftoneProgram)) {
            if (p != 0) GLES30.glDeleteProgram(p)
        }
        brushProgram = 0
        quadProgram = 0
        checkerProgram = 0
        blendProgram = 0
        shadowProgram = 0
        smudgeProgram = 0
        pickupProgram = 0
        lineProgram = 0
        flatProgram = 0
        selLiftProgram = 0
        selEraseProgram = 0
        adjProgram = 0
        blurProgram = 0
        bloomExtractProgram = 0
        bloomCompositeProgram = 0
        sharpenProgram = 0
        liquifyProgram = 0
        onionProgram = 0
        meshWarp.release()
        selFillProgram = 0
        curvesProgram = 0
        gradientProgram = 0
        chromaticProgram = 0
        halftoneProgram = 0
        guideVertexCount = 0

        val buffers = intArrayOf(quadVbo, brushQuadVbo, instanceVbo, lineVbo, polyVbo)
        for (b in buffers) {
            if (b != 0) GLES30.glDeleteBuffers(1, intArrayOf(b), 0)
        }
        quadVbo = 0
        brushQuadVbo = 0
        instanceVbo = 0
        lineVbo = 0
        polyVbo = 0

        val textures = intArrayOf(brushTex, compTexA, compTexB, thumbTex, carryTex[0], carryTex[1], selMaskTex, selTex, adjSourceTex, blurTexA, blurTexB, refTex, liqTex[0], liqTex[1], tlTex, galTex, textTex, exportTex, curveLutTex, dualTex)
        for (t in textures) {
            if (t != 0) GLES30.glDeleteTextures(1, intArrayOf(t), 0)
        }
        brushTex = 0
        textureGenerator.release()
        appliedTextureKind = -1
        appliedHardness = -1f
        compTexA = 0
        compTexB = 0
        thumbTex = 0
        carryTex[0] = 0
        carryTex[1] = 0
        carryIndex = 0
        compositeTex = 0

        val fbos = intArrayOf(compFboA, compFboB, thumbFbo, carryFbo[0], carryFbo[1], selMaskFbo, selFbo, adjSourceFbo, blurFboA, blurFboB, refFbo, liqFbo[0], liqFbo[1], tlFbo, galFbo, exportFbo)
        for (f in fbos) {
            if (f != 0) GLES30.glDeleteFramebuffers(1, intArrayOf(f), 0)
        }
        compFboA = 0
        compFboB = 0
        thumbFbo = 0
        carryFbo[0] = 0
        carryFbo[1] = 0
        selMaskFbo = 0
        selFbo = 0
        selMaskTex = 0
        selTex = 0
        adjSourceFbo = 0
        adjSourceTex = 0
        blurFboA = 0
        blurFboB = 0
        blurTexA = 0
        blurTexB = 0
        refFbo = 0
        refTex = 0
        liqFbo[0] = 0
        liqFbo[1] = 0
        liqTex[0] = 0
        liqTex[1] = 0
        tlFbo = 0
        tlTex = 0
        galFbo = 0
        galTex = 0
        textTex = 0
        textW = 0
        textH = 0
        exportFbo = 0
        exportTex = 0
        exportSize = 0
        curveLutTex = 0
        dualTex = 0
        appliedDualIndex = -1
        liqActive = false
        adjActive = false
        if (selStencilRb != 0) {
            GLES30.glDeleteRenderbuffers(1, intArrayOf(selStencilRb), 0)
            selStencilRb = 0
        }
        selFloating = false

        pendingCount = 0
        compositeDirty = true
    }

    private fun markDirty() {
        compositeDirty = true
    }

    private fun notifyHistory() {
        val mgr = undoManager
        onHistoryChanged?.invoke(mgr?.canUndo ?: false, mgr?.canRedo ?: false)
    }

    private fun notifyLayers() {
        onLayersChanged?.invoke(layers.snapshot())
    }

    // =====================================================================
    // Setup
    // =====================================================================

    private fun buildPrograms() {
        brushProgram = linkProgram(BRUSH_VERTEX_SHADER, BRUSH_FRAGMENT_SHADER)
        quadProgram = linkProgram(QUAD_VERTEX_SHADER, QUAD_FRAGMENT_SHADER)
        checkerProgram = linkProgram(QUAD_VERTEX_SHADER, CHECKER_FRAGMENT_SHADER)
        shadowProgram = linkProgram(QUAD_VERTEX_SHADER, SHADOW_FRAGMENT_SHADER)
        blendProgram = linkProgram(QUAD_VERTEX_SHADER, BLEND_FRAGMENT_SHADER)
        smudgeProgram = linkProgram(BRUSH_VERTEX_SHADER, SMUDGE_FRAGMENT_SHADER)
        pickupProgram = linkProgram(QUAD_VERTEX_SHADER, CARRY_FRAGMENT_SHADER)
        flatProgram = linkProgram(QUAD_VERTEX_SHADER, FLAT_FRAGMENT_SHADER)
        selFillProgram = linkProgram(QUAD_VERTEX_SHADER, SEL_FILL_FRAGMENT_SHADER)
        if (selFillProgram != 0) {
            uSelFillMatrix = GLES30.glGetUniformLocation(selFillProgram, "uMatrix")
            uSelFillSize = GLES30.glGetUniformLocation(selFillProgram, "uSize")
            uSelFillMask = GLES30.glGetUniformLocation(selFillProgram, "uMask")
            uSelFillColor = GLES30.glGetUniformLocation(selFillProgram, "uColor")
        }
        selLiftProgram = linkProgram(QUAD_VERTEX_SHADER, SEL_LIFT_FRAGMENT_SHADER)
        selEraseProgram = linkProgram(QUAD_VERTEX_SHADER, SEL_ERASE_FRAGMENT_SHADER)
        adjProgram = linkProgram(QUAD_VERTEX_SHADER, ADJUST_FRAGMENT_SHADER)
        blurProgram = linkProgram(QUAD_VERTEX_SHADER, BLUR_FRAGMENT_SHADER)
        bloomExtractProgram = linkProgram(QUAD_VERTEX_SHADER, BLOOM_EXTRACT_FRAGMENT_SHADER)
        bloomCompositeProgram = linkProgram(QUAD_VERTEX_SHADER, BLOOM_COMPOSITE_FRAGMENT_SHADER)
        sharpenProgram = linkProgram(QUAD_VERTEX_SHADER, SHARPEN_FRAGMENT_SHADER)
        liquifyProgram = linkProgram(QUAD_VERTEX_SHADER, LIQUIFY_FRAGMENT_SHADER)
        onionProgram = linkProgram(QUAD_VERTEX_SHADER, ONION_FRAGMENT_SHADER)
        curvesProgram = linkProgram(QUAD_VERTEX_SHADER, CURVES_FRAGMENT_SHADER)
        gradientProgram = linkProgram(QUAD_VERTEX_SHADER, GRADIENT_MAP_FRAGMENT_SHADER)
        chromaticProgram = linkProgram(QUAD_VERTEX_SHADER, CHROMATIC_FRAGMENT_SHADER)
        halftoneProgram = linkProgram(QUAD_VERTEX_SHADER, HALFTONE_FRAGMENT_SHADER)

        if (brushProgram != 0) {
            uBrushViewProj = GLES30.glGetUniformLocation(brushProgram, "uViewProj")
            uBrushColor = GLES30.glGetUniformLocation(brushProgram, "uColor")
            uBrushGrainTex = GLES30.glGetUniformLocation(brushProgram, "uGrainTex")
            uBrushCanvasSize = GLES30.glGetUniformLocation(brushProgram, "uCanvasSize")
            uBrushWetTex = GLES30.glGetUniformLocation(brushProgram, "uWetTex")
            uBrushWetMix = GLES30.glGetUniformLocation(brushProgram, "uWetMix")
            uBrushDualTex = GLES30.glGetUniformLocation(brushProgram, "uDualTex")
            uBrushDualOn = GLES30.glGetUniformLocation(brushProgram, "uDualOn")
            uBrushUseGrainTex = GLES30.glGetUniformLocation(brushProgram, "uUseGrainTex")
            uBrushGrainTile = GLES30.glGetUniformLocation(brushProgram, "uGrainTile")
            uBrushGrain = GLES30.glGetUniformLocation(brushProgram, "uGrain")
            uBrushWetEdge = GLES30.glGetUniformLocation(brushProgram, "uWetEdge")
            uBrushIsEraser = GLES30.glGetUniformLocation(brushProgram, "uIsEraser")
            uBrushSampler = GLES30.glGetUniformLocation(brushProgram, "uBrushTex")
        }
        if (quadProgram != 0) {
            uQuadMatrix = GLES30.glGetUniformLocation(quadProgram, "uMatrix")
            uQuadSize = GLES30.glGetUniformLocation(quadProgram, "uSize")
            uQuadSampler = GLES30.glGetUniformLocation(quadProgram, "uTexture")
        }
        if (checkerProgram != 0) {
            uCheckerMatrix = GLES30.glGetUniformLocation(checkerProgram, "uMatrix")
            uCheckerSize = GLES30.glGetUniformLocation(checkerProgram, "uSize")
            uCheckerCells = GLES30.glGetUniformLocation(checkerProgram, "uCells")
        }
        if (shadowProgram != 0) {
            uShadowMatrix = GLES30.glGetUniformLocation(shadowProgram, "uMatrix")
            uShadowSize = GLES30.glGetUniformLocation(shadowProgram, "uSize")
            uShadowCanvas = GLES30.glGetUniformLocation(shadowProgram, "uCanvas")
            uShadowMargin = GLES30.glGetUniformLocation(shadowProgram, "uMargin")
        }
        if (blendProgram != 0) {
            uBlendMatrix = GLES30.glGetUniformLocation(blendProgram, "uMatrix")
            uBlendSize = GLES30.glGetUniformLocation(blendProgram, "uSize")
            uBlendSrc = GLES30.glGetUniformLocation(blendProgram, "uSrc")
            uBlendUvX = GLES30.glGetUniformLocation(blendProgram, "uUvRowX")
            uBlendUvY = GLES30.glGetUniformLocation(blendProgram, "uUvRowY")
            uBlendLayerMask = GLES30.glGetUniformLocation(blendProgram, "uLayerMask")
            uBlendUseMask = GLES30.glGetUniformLocation(blendProgram, "uUseLayerMask")
            uBlendDst = GLES30.glGetUniformLocation(blendProgram, "uDst")
            uBlendMask = GLES30.glGetUniformLocation(blendProgram, "uMask")
            uBlendMode = GLES30.glGetUniformLocation(blendProgram, "uMode")
            uBlendOpacity = GLES30.glGetUniformLocation(blendProgram, "uOpacity")
            uBlendClip = GLES30.glGetUniformLocation(blendProgram, "uUseClip")
        }
        if (smudgeProgram != 0) {
            uSmudgeViewProj = GLES30.glGetUniformLocation(smudgeProgram, "uViewProj")
            uSmudgeBrush = GLES30.glGetUniformLocation(smudgeProgram, "uBrushTex")
            uSmudgeCarry = GLES30.glGetUniformLocation(smudgeProgram, "uCarry")
        }
        if (pickupProgram != 0) {
            uPickupMatrix = GLES30.glGetUniformLocation(pickupProgram, "uMatrix")
            uPickupSize = GLES30.glGetUniformLocation(pickupProgram, "uSize")
            uPickupLayer = GLES30.glGetUniformLocation(pickupProgram, "uLayer")
            uPickupBrush = GLES30.glGetUniformLocation(pickupProgram, "uBrushTex")
            uPickupCenter = GLES30.glGetUniformLocation(pickupProgram, "uCenter")
            uPickupRadius = GLES30.glGetUniformLocation(pickupProgram, "uRadius")
            uPickupCanvas = GLES30.glGetUniformLocation(pickupProgram, "uCanvas")
            uPickupOld = GLES30.glGetUniformLocation(pickupProgram, "uCarryOld")
            uPickupMix = GLES30.glGetUniformLocation(pickupProgram, "uMix")
        }
        if (adjProgram != 0) {
            uAdjMatrix = GLES30.glGetUniformLocation(adjProgram, "uMatrix")
            uAdjSize = GLES30.glGetUniformLocation(adjProgram, "uSize")
            uAdjSrc = GLES30.glGetUniformLocation(adjProgram, "uSrc")
            uAdjHue = GLES30.glGetUniformLocation(adjProgram, "uHue")
            uAdjSat = GLES30.glGetUniformLocation(adjProgram, "uSat")
            uAdjBright = GLES30.glGetUniformLocation(adjProgram, "uBright")
            uAdjBalance = GLES30.glGetUniformLocation(adjProgram, "uBalance")
        }
        if (curvesProgram != 0) {
            uCurvesMatrix = GLES30.glGetUniformLocation(curvesProgram, "uMatrix")
            uCurvesSize = GLES30.glGetUniformLocation(curvesProgram, "uSize")
            uCurvesSrc = GLES30.glGetUniformLocation(curvesProgram, "uSrc")
            uCurvesLut = GLES30.glGetUniformLocation(curvesProgram, "uLut")
        }
        if (gradientProgram != 0) {
            uGradMatrix = GLES30.glGetUniformLocation(gradientProgram, "uMatrix")
            uGradSize = GLES30.glGetUniformLocation(gradientProgram, "uSize")
            uGradSrc = GLES30.glGetUniformLocation(gradientProgram, "uSrc")
            uGradC0 = GLES30.glGetUniformLocation(gradientProgram, "uC0")
            uGradC1 = GLES30.glGetUniformLocation(gradientProgram, "uC1")
            uGradC2 = GLES30.glGetUniformLocation(gradientProgram, "uC2")
            uGradIntensity = GLES30.glGetUniformLocation(gradientProgram, "uIntensity")
        }
        if (chromaticProgram != 0) {
            uChromaMatrix = GLES30.glGetUniformLocation(chromaticProgram, "uMatrix")
            uChromaSize = GLES30.glGetUniformLocation(chromaticProgram, "uSize")
            uChromaSrc = GLES30.glGetUniformLocation(chromaticProgram, "uSrc")
            uChromaDisplace = GLES30.glGetUniformLocation(chromaticProgram, "uDisplace")
            uChromaFalloff = GLES30.glGetUniformLocation(chromaticProgram, "uFalloff")
        }
        if (halftoneProgram != 0) {
            uHalfMatrix = GLES30.glGetUniformLocation(halftoneProgram, "uMatrix")
            uHalfSize = GLES30.glGetUniformLocation(halftoneProgram, "uSize")
            uHalfSrc = GLES30.glGetUniformLocation(halftoneProgram, "uSrc")
            uHalfDotSize = GLES30.glGetUniformLocation(halftoneProgram, "uDotSize")
            uHalfContrast = GLES30.glGetUniformLocation(halftoneProgram, "uContrast")
        }
        if (onionProgram != 0) {
            uOnionMatrix = GLES30.glGetUniformLocation(onionProgram, "uMatrix")
            uOnionSize = GLES30.glGetUniformLocation(onionProgram, "uSize")
            uOnionSrc = GLES30.glGetUniformLocation(onionProgram, "uSrc")
            uOnionTint = GLES30.glGetUniformLocation(onionProgram, "uTint")
            uOnionAlpha = GLES30.glGetUniformLocation(onionProgram, "uAlpha")
        }
        if (liquifyProgram != 0) {
            uLiqMatrix = GLES30.glGetUniformLocation(liquifyProgram, "uMatrix")
            uLiqSize = GLES30.glGetUniformLocation(liquifyProgram, "uSize")
            uLiqSrc = GLES30.glGetUniformLocation(liquifyProgram, "uSrc")
            uLiqCenter = GLES30.glGetUniformLocation(liquifyProgram, "uCenter")
            uLiqDelta = GLES30.glGetUniformLocation(liquifyProgram, "uDelta")
            uLiqRadius = GLES30.glGetUniformLocation(liquifyProgram, "uRadius")
            uLiqStrength = GLES30.glGetUniformLocation(liquifyProgram, "uStrength")
            uLiqMode = GLES30.glGetUniformLocation(liquifyProgram, "uMode")
        }
        if (blurProgram != 0) {
            uBlurMatrix = GLES30.glGetUniformLocation(blurProgram, "uMatrix")
            uBlurSize = GLES30.glGetUniformLocation(blurProgram, "uSize")
            uBlurSrc = GLES30.glGetUniformLocation(blurProgram, "uSrc")
            uBlurDir = GLES30.glGetUniformLocation(blurProgram, "uDirection")
            uBlurRadius = GLES30.glGetUniformLocation(blurProgram, "uRadius")
        }
        if (bloomExtractProgram != 0) {
            uBloomExtractMatrix = GLES30.glGetUniformLocation(bloomExtractProgram, "uMatrix")
            uBloomExtractSize = GLES30.glGetUniformLocation(bloomExtractProgram, "uSize")
            uBloomExtractSrc = GLES30.glGetUniformLocation(bloomExtractProgram, "uSrc")
            uBloomExtractThreshold = GLES30.glGetUniformLocation(bloomExtractProgram, "uThreshold")
        }
        if (bloomCompositeProgram != 0) {
            uBloomCompMatrix = GLES30.glGetUniformLocation(bloomCompositeProgram, "uMatrix")
            uBloomCompSize = GLES30.glGetUniformLocation(bloomCompositeProgram, "uSize")
            uBloomCompSrc = GLES30.glGetUniformLocation(bloomCompositeProgram, "uSrc")
            uBloomCompGlow = GLES30.glGetUniformLocation(bloomCompositeProgram, "uGlow")
            uBloomCompBurn = GLES30.glGetUniformLocation(bloomCompositeProgram, "uBurn")
        }
        if (sharpenProgram != 0) {
            uSharpenMatrix = GLES30.glGetUniformLocation(sharpenProgram, "uMatrix")
            uSharpenSize = GLES30.glGetUniformLocation(sharpenProgram, "uSize")
            uSharpenSrc = GLES30.glGetUniformLocation(sharpenProgram, "uSrc")
            uSharpenTexel = GLES30.glGetUniformLocation(sharpenProgram, "uTexel")
            uSharpenAmount = GLES30.glGetUniformLocation(sharpenProgram, "uAmount")
        }
        if (flatProgram != 0) {
            uFlatMatrix = GLES30.glGetUniformLocation(flatProgram, "uMatrix")
            uFlatSize = GLES30.glGetUniformLocation(flatProgram, "uSize")
        }
        if (selLiftProgram != 0) {
            uSelLiftMatrix = GLES30.glGetUniformLocation(selLiftProgram, "uMatrix")
            uSelLiftSize = GLES30.glGetUniformLocation(selLiftProgram, "uSize")
            uSelLiftLayer = GLES30.glGetUniformLocation(selLiftProgram, "uLayer")
            uSelLiftMask = GLES30.glGetUniformLocation(selLiftProgram, "uMask")
        }
        if (selEraseProgram != 0) {
            uSelEraseMatrix = GLES30.glGetUniformLocation(selEraseProgram, "uMatrix")
            uSelEraseSize = GLES30.glGetUniformLocation(selEraseProgram, "uSize")
            uSelEraseMask = GLES30.glGetUniformLocation(selEraseProgram, "uMask")
        }
    }

    private fun buildBuffers() {
        val ids = IntArray(1)

        // Unit quad [0,1]^2 (two triangles).
        val unitQuad = floatArrayOf(
            0f, 0f, 1f, 0f, 0f, 1f,
            1f, 0f, 1f, 1f, 0f, 1f
        )
        GLES30.glGenBuffers(1, ids, 0)
        quadVbo = ids[0]
        uploadStatic(quadVbo, unitQuad)

        // Dab quad [-1,1]^2.
        val brushQuad = floatArrayOf(
            -1f, -1f, 1f, -1f, -1f, 1f,
            1f, -1f, 1f, 1f, -1f, 1f
        )
        GLES30.glGenBuffers(1, ids, 0)
        brushQuadVbo = ids[0]
        uploadStatic(brushQuadVbo, brushQuad)

        // Instance buffer, sized for one full draw call.
        GLES30.glGenBuffers(1, ids, 0)
        instanceVbo = ids[0]
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, instanceVbo)
        GLES30.glBufferData(
            GLES30.GL_ARRAY_BUFFER,
            MAX_INSTANCES * STRIDE * 4,
            null,
            GLES30.GL_DYNAMIC_DRAW
        )
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    private fun uploadStatic(vbo: Int, data: FloatArray) {
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        val fb = ByteBuffer.allocateDirect(data.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
        fb.put(data)
        fb.flip()
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, data.size * 4, fb, GLES30.GL_STATIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    private fun linkProgram(vertexSource: String, fragmentSource: String): Int {
        val vs = compileShader(GLES30.GL_VERTEX_SHADER, vertexSource)
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fragmentSource)
        if (vs == 0 || fs == 0) {
            if (vs != 0) GLES30.glDeleteShader(vs)
            if (fs != 0) GLES30.glDeleteShader(fs)
            return 0
        }
        val program = GLES30.glCreateProgram()
        GLES30.glAttachShader(program, vs)
        GLES30.glAttachShader(program, fs)
        GLES30.glLinkProgram(program)
        val status = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, status, 0)
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        if (status[0] == 0) {
            Log.e(TAG, "Program link failed: " + GLES30.glGetProgramInfoLog(program))
            GLES30.glDeleteProgram(program)
            return 0
        }
        return program
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            Log.e(TAG, "Shader compile failed: " + GLES30.glGetShaderInfoLog(shader))
            GLES30.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    /** Creates an RGBA8 texture + FBO pair of canvas size. */
    private fun createTarget(): IntArray {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        val texture = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, canvasW, canvasH, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        GLES30.glGenFramebuffers(1, ids, 0)
        val fbo = ids[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
            GLES30.GL_TEXTURE_2D, texture, 0
        )
        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        if (status != GLES30.GL_FRAMEBUFFER_COMPLETE) {
            Log.e(TAG, "Composite FBO not complete: 0x" + Integer.toHexString(status))
        }
        return intArrayOf(fbo, texture)
    }

    /** Ping-pong targets for the layer compositor. */
    private fun createCompositeTargets() {
        val a = createTarget()
        compFboA = a[0]
        compTexA = a[1]
        val b = createTarget()
        compFboB = b[0]
        compTexB = b[1]
        compositeTex = compTexA
        compositeDirty = true
    }

    /** Small FBO used to render layer thumbnails for the layers panel. */
    private fun createThumbnailTarget() {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        thumbTex = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, thumbTex)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, THUMB_SIZE, THUMB_SIZE, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        GLES30.glGenFramebuffers(1, ids, 0)
        thumbFbo = ids[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, thumbFbo)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
            GLES30.GL_TEXTURE_2D, thumbTex, 0
        )
        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        if (status != GLES30.GL_FRAMEBUFFER_COMPLETE) {
            Log.e(TAG, "Thumbnail FBO not complete: 0x" + Integer.toHexString(status))
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    /** Two 128x128 ping-pong FBOs/textures the smudge tool carries along the stroke. */
    private fun createCarryTarget() {
        for (k in 0 until 2) {
            val ids = IntArray(1)
            GLES30.glGenTextures(1, ids, 0)
            carryTex[k] = ids[0]
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, carryTex[k])
            GLES30.glTexImage2D(
                GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, CARRY_SIZE, CARRY_SIZE, 0,
                GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null
            )
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

            GLES30.glGenFramebuffers(1, ids, 0)
            carryFbo[k] = ids[0]
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, carryFbo[k])
            GLES30.glFramebufferTexture2D(
                GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
                GLES30.GL_TEXTURE_2D, carryTex[k], 0
            )
            val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
            if (status != GLES30.GL_FRAMEBUFFER_COMPLETE) {
                Log.e(TAG, "Smudge carry FBO not complete: 0x" + Integer.toHexString(status))
            }
            // Start transparent, never undefined.
            GLES30.glViewport(0, 0, CARRY_SIZE, CARRY_SIZE)
            GLES30.glClearColor(0f, 0f, 0f, 0f)
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        carryIndex = 0
    }

    /** Empties the carry buffer: touching blank canvas must leave the canvas untouched. */
    private fun clearCarry() {
        if (carryFbo[0] == 0) return
        for (k in 0 until 2) {
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, carryFbo[k])
            GLES30.glViewport(0, 0, CARRY_SIZE, CARRY_SIZE)
            GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
            GLES30.glClearColor(0f, 0f, 0f, 0f)
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        carryIndex = 0
    }

    /** Compiles the guide-line shader and uploads the current guide geometry. */
    private fun buildGuideProgram() {
        lineProgram = linkProgram(LINE_VERTEX_SHADER, LINE_FRAGMENT_SHADER)
        if (lineProgram != 0) {
            uLineMatrix = GLES30.glGetUniformLocation(lineProgram, "uMatrix")
            uLineColor = GLES30.glGetUniformLocation(lineProgram, "uColor")
        }
        val ids = IntArray(1)
        GLES30.glGenBuffers(1, ids, 0)
        lineVbo = ids[0]
        uploadGuideLines()
    }

    /** Rebuilds the guide-line vertex buffer for the current symmetry mode. */
    private fun uploadGuideLines() {
        if (lineVbo == 0) return
        if (guideScratch == null) {
            guideScratch = ByteBuffer.allocateDirect(128 * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
        }
        val scratch = guideScratch ?: return
        val verts = FloatArray(128)
        val count = symmetry.buildGuideLines(verts)
        guideVertexCount = count
        scratch.clear()
        scratch.put(verts, 0, count)
        scratch.flip()
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, lineVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, count * 4, scratch, GLES30.GL_DYNAMIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    /** Sets the symmetry mode (mirror axes) and refreshes the guide overlay. */
    fun setSymmetry(mode: SymmetryMode) {
        symmetry.mode = mode
        uploadGuideLines()
    }

    /** QuickShape: puts the active layer back to the pre-stroke snapshot (no undo pop). */
    fun quickShapeRestore() {
        pendingCount = 0
        undoManager?.restoreTopPixels()
        compositeDirty = true
    }

    /** Creates the 256x256 stamp texture and fills it with the current brush's stamp. */
    private fun createBrushTexture() {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        brushTex = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, brushTex)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, BRUSH_TEX_SIZE, BRUSH_TEX_SIZE, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_REPEAT)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_REPEAT)
        appliedTextureKind = -1
        appliedHardness = -1f
        ensureBrushTexture()
    }

    /** Regenerates the stamp whenever the selected brush (kind / hardness) changed. */
    private var appliedCustomStamp: Bitmap? = null

    /** Uploads the dual-brush secondary mask (paper / canvas / splatter / halftone). */
    private fun ensureDualTexture() {
        val index = brush.dualBrush
        if (index <= 0) {
            appliedDualIndex = 0
            return
        }
        if (index == appliedDualIndex && dualTex != 0) return
        val name = when (index) {
            1 -> "grains/cold_press_paper"
            2 -> "grains/canvas_weave"
            3 -> "shapes/ink_splatter"
            else -> "grains/halftone_screen"
        }
        val bmp = assetBitmapLoader?.invoke(name) ?: return
        if (dualTex == 0) {
            val ids = IntArray(1)
            GLES30.glGenTextures(1, ids, 0)
            dualTex = ids[0]
        }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, dualTex)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_REPEAT)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_REPEAT)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bmp, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        appliedDualIndex = index
    }

    /** Uploads the bundled 512x512 grain texture when the brush references one. */
    private fun ensureGrainTexture() {
        val name = brush.assetGrain
        if (name == null) {
            appliedGrainName = null
            return
        }
        if (name == appliedGrainName && grainTex != 0) return
        val bmp = assetBitmapLoader?.invoke("grains/$name") ?: return
        if (grainTex == 0) {
            val ids = IntArray(1)
            GLES30.glGenTextures(1, ids, 0)
            grainTex = ids[0]
        }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, grainTex)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_REPEAT)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_REPEAT)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bmp, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        appliedGrainName = name
    }

    private fun ensureBrushTexture() {
        if (brushTex == 0) return
        val kind = brush.textureKind
        val hardness = brush.hardness
        // Bundled asset shape (assets/brushes/shapes) takes priority when set.
        val shapeName = brush.assetShape
        if (shapeName != null) {
            if (shapeName != appliedShapeName) {
                val bmp = assetBitmapLoader?.invoke("shapes/$shapeName")
                if (bmp != null) {
                    appliedShapeName = shapeName
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, brushTex)
                    GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bmp, 0)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
                    appliedTextureKind = kind
                }
            }
            ensureGrainTexture()
            return
        }
        appliedShapeName = null
        if (kind == BrushTextureKind.CUSTOM) {
            // Imported / custom brush: upload its 256x256 stamp bitmap directly.
            val stamp = brush.customStamp
            if (stamp != null && stamp !== appliedCustomStamp) {
                appliedCustomStamp = stamp
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, brushTex)
                GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, stamp, 0)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
                appliedTextureKind = kind
            }
            ensureGrainTexture()
            return
        }
        if (kind == appliedTextureKind && hardness == appliedHardness) return
        appliedTextureKind = kind
        appliedHardness = hardness
        textureGenerator.generate(brushTex, BRUSH_TEX_SIZE, kind, hardness)
    }

    // =====================================================================
    // Brush rendering (into the active layer's FBO)
    // =====================================================================

    private fun drawPendingDabs() {
        if (pendingCount == 0) return
        val layer = layers.activeLayer
        if (brushProgram == 0 || layer == null || layer.isBackground) {
            pendingCount = 0
            return
        }

        if (strokeMode == ToolMode.SMUDGE) {
            drawSmudgeDabs(layer)
            pendingCount = 0
            compositeDirty = true
            return
        }

        val paintingMask = maskEditLayerId == layer.id && layer.maskFbo != 0
        GLES30.glBindFramebuffer(
            GLES30.GL_FRAMEBUFFER, if (paintingMask) layer.maskFbo else layer.fbo
        )
        GLES30.glViewport(0, 0, canvasW, canvasH)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glEnable(GLES30.GL_BLEND)

        when {
            strokeMode == ToolMode.ERASER -> {
                // Destination-out: dst = dst * (1 - src.a)
                GLES30.glBlendFuncSeparate(
                    GLES30.GL_ZERO, GLES30.GL_ONE_MINUS_SRC_ALPHA,
                    GLES30.GL_ZERO, GLES30.GL_ONE_MINUS_SRC_ALPHA
                )
            }
            strokeAlphaLock -> {
                // Alpha lock: the destination alpha caps the paint and never changes.
                // rgb = src.rgb * dst.a + dst.rgb * (1 - src.a), alpha = dst.a
                GLES30.glBlendFuncSeparate(
                    GLES30.GL_DST_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA,
                    GLES30.GL_ZERO, GLES30.GL_ONE
                )
            }
            else -> {
                // Premultiplied source-over: dst = src + dst * (1 - src.a)
                GLES30.glBlendFuncSeparate(
                    GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA,
                    GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA
                )
            }
        }

        val color = brush.color
        GLES30.glUseProgram(brushProgram)
        GLES30.glUniformMatrix4fv(uBrushViewProj, 1, false, canvasOrtho, 0)
        if (paintingMask) {
            // Masks are grayscale: black hides, white restores, grey = semi-transparent.
            val lum = (0.299f * Color.red(color) + 0.587f * Color.green(color) +
                0.114f * Color.blue(color)) / 255f
            GLES30.glUniform3f(uBrushColor, lum, lum, lum)
        } else {
            GLES30.glUniform3f(
                uBrushColor,
                Color.red(color) / 255f,
                Color.green(color) / 255f,
                Color.blue(color) / 255f
            )
        }
        GLES30.glUniform1f(uBrushGrain, brush.grain)
        GLES30.glUniform1f(uBrushWetEdge, brush.wetEdge)
        GLES30.glUniform2f(uBrushCanvasSize, canvasW.toFloat(), canvasH.toFloat())
        // Wet mix: the last composite is bound read-only for the dilution lookup.
        if (brush.dilution > 0.001f && compositeTex != 0) {
            GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, compositeTex)
            GLES30.glUniform1i(uBrushWetTex, 2)
            GLES30.glUniform1f(uBrushWetMix, brush.dilution.coerceIn(0f, 1f))
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        } else {
            GLES30.glUniform1f(uBrushWetMix, 0f)
        }
        // Dual brush secondary texture.
        ensureDualTexture()
        if (dualTex != 0 && brush.dualBrush > 0) {
            GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, dualTex)
            GLES30.glUniform1i(uBrushDualTex, 3)
            GLES30.glUniform1f(uBrushDualOn, 1f)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        } else {
            GLES30.glUniform1f(uBrushDualOn, 0f)
        }
        if (grainTex != 0 && appliedGrainName != null) {
            GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, grainTex)
            GLES30.glUniform1i(uBrushGrainTex, 1)
            GLES30.glUniform1f(uBrushUseGrainTex, 1f)
            GLES30.glUniform1f(uBrushGrainTile, 2f)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        } else {
            GLES30.glUniform1f(uBrushUseGrainTex, 0f)
        }
        GLES30.glUniform1f(uBrushIsEraser, if (strokeMode == ToolMode.ERASER) 1f else 0f)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, brushTex)
        GLES30.glUniform1i(uBrushSampler, 0)

        // Mirror every dab across the active symmetry axes: one instanced draw call.
        val src = expandSymmetry()
        val total = expandedCount

        bindDabAttributes()

        var offset = 0
        while (offset < total) {
            val n = Math.min(MAX_INSTANCES, total - offset)
            instanceScratch.clear()
            instanceScratch.put(src, offset * STRIDE, n * STRIDE)
            instanceScratch.flip()
            GLES30.glBufferData(
                GLES30.GL_ARRAY_BUFFER,
                n * STRIDE * 4,
                instanceScratch,
                GLES30.GL_STREAM_DRAW
            )
            GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLES, 0, 6, n)
            offset += n
        }

        unbindDabAttributes()
        pendingCount = 0
        compositeDirty = true
    }

    /**
     * Expands the pending dabs by the symmetry transforms: vertical / horizontal mirror,
     * quadrant (4 copies) or 8-way radial around the canvas centre. Sets [expandedCount]
     * and returns the array to upload (the pending buffer itself when symmetry is off).
     */
    private fun expandSymmetry(): FloatArray {
        val mode = symmetry.mode
        val copies = mode.copies
        if (copies <= 1) {
            expandedCount = pendingCount
            return pending
        }

        val total = pendingCount * copies
        if (expanded.size < total * STRIDE) expanded = FloatArray(total * STRIDE)

        val w = canvasW.toFloat()
        val h = canvasH.toFloat()
        val cx = w * 0.5f
        val cy = h * 0.5f
        val halfPi = (Math.PI * 0.5).toFloat()

        var out = 0
        for (i in 0 until pendingCount) {
            val o = i * STRIDE
            val x = pending[o]
            val y = pending[o + 1]
            val r = pending[o + 2]
            val rot = pending[o + 3]
            val a = pending[o + 4]
            val seed = pending[o + 5]

            // 0: the original dab.
            putDab(out++, x, y, r, rot, a, seed)

            when (mode) {
                SymmetryMode.VERTICAL -> {
                    putDab(out++, w - x, y, r, halfPi - rot, a, seed)
                }
                SymmetryMode.HORIZONTAL -> {
                    putDab(out++, x, h - y, r, -rot, a, seed)
                }
                SymmetryMode.QUADRANT -> {
                    putDab(out++, w - x, y, r, halfPi - rot, a, seed)
                    putDab(out++, x, h - y, r, -rot, a, seed)
                    putDab(out++, w - x, h - y, r, halfPi + rot, a, seed)
                }
                SymmetryMode.RADIAL -> {
                    for (k in 1 until 8) {
                        val ang = k * (Math.PI / 4.0)
                        val c = kotlin.math.cos(ang).toFloat()
                        val s = kotlin.math.sin(ang).toFloat()
                        val dx = x - cx
                        val dy = y - cy
                        putDab(
                            out++,
                            cx + dx * c - dy * s,
                            cy + dx * s + dy * c,
                            r,
                            rot + ang.toFloat(),
                            a,
                            seed
                        )
                    }
                }
                SymmetryMode.OFF -> Unit
            }
        }
        expandedCount = out
        return expanded
    }

    private fun putDab(
        index: Int, x: Float, y: Float, radius: Float, rot: Float, alpha: Float, seed: Float
    ) {
        val o = index * STRIDE
        expanded[o] = x
        expanded[o + 1] = y
        expanded[o + 2] = radius
        expanded[o + 3] = rot
        expanded[o + 4] = alpha
        expanded[o + 5] = seed
        expanded[o + 6] = 0f
        expanded[o + 7] = 0f
    }

    /** Binds the dab quad (attribute 0) and the per-instance attributes (1..5, divisor 1). */
    private fun bindDabAttributes() {
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, brushQuadVbo)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribDivisor(0, 0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, 0)

        val stride = STRIDE * 4
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, instanceVbo)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, stride, 0)
        GLES30.glVertexAttribDivisor(1, 1)
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(2, 1, GLES30.GL_FLOAT, false, stride, 8)
        GLES30.glVertexAttribDivisor(2, 1)
        GLES30.glEnableVertexAttribArray(3)
        GLES30.glVertexAttribPointer(3, 1, GLES30.GL_FLOAT, false, stride, 12)
        GLES30.glVertexAttribDivisor(3, 1)
        GLES30.glEnableVertexAttribArray(4)
        GLES30.glVertexAttribPointer(4, 1, GLES30.GL_FLOAT, false, stride, 16)
        GLES30.glVertexAttribDivisor(4, 1)
        GLES30.glEnableVertexAttribArray(5)
        GLES30.glVertexAttribPointer(5, 1, GLES30.GL_FLOAT, false, stride, 20)
        GLES30.glVertexAttribDivisor(5, 1)
    }

    /** Releases the dab attributes again. */
    private fun unbindDabAttributes() {
        for (i in 1..5) GLES30.glDisableVertexAttribArray(i)
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    // =====================================================================
    // GPU smudge: pickup the patch under the previous dab, stamp it forward
    // =====================================================================

    /**
     * For every dab of the batch: copy the active layer patch under the previous
     * dab into the carry buffer, then stamp that patch at the current dab with the
     * brush mask and the smudge strength (dab alpha = opacity slider). The colour is
     * dragged along the stroke, premultiplied, so gradients blend streak-free.
     */
    private fun drawSmudgeDabs(layer: PaintLayer) {
        if (smudgeProgram == 0 || pickupProgram == 0 || carryFbo[0] == 0 || carryTex[0] == 0) return

        for (i in 0 until pendingCount) {
            val o = i * STRIDE
            val x = pending[o]
            val y = pending[o + 1]
            val radius = pending[o + 2]
            val rot = pending[o + 3]
            val alpha = pending[o + 4]
            val seed = pending[o + 5]
            if (radius <= 0f) continue

            // 1. Push the carried paint onto the layer (masked by the brush tip).
            stampCarry(layer.fbo, x, y, radius, rot, alpha, seed)
            // 2. Re-sample the layer under this dab and mix it into the carry
            //    (0.65 new sample / 0.35 carried paint) so the paint fades out.
            updateCarry(layer.texture, x, y, radius)
        }
    }

    /**
     * Samples the layer patch around ([cx], [cy]) and mixes it with the carried patch:
     * `carry = mix(oldCarry, newSample, 0.65) * stampMask`, written into the other
     * ping-pong target and then swapped in.
     */
    private fun updateCarry(layerTexture: Int, cx: Float, cy: Float, radius: Float) {
        val src = carryIndex
        val dst = 1 - carryIndex

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, carryFbo[dst])
        GLES30.glViewport(0, 0, CARRY_SIZE, CARRY_SIZE)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)

        GLES30.glUseProgram(pickupProgram)
        GLES30.glUniformMatrix4fv(uPickupMatrix, 1, false, unitToNdc, 0)
        GLES30.glUniform2f(uPickupSize, 1f, 1f)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, layerTexture)
        GLES30.glUniform1i(uPickupLayer, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, carryTex[src])
        GLES30.glUniform1i(uPickupOld, 1)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, brushTex)
        GLES30.glUniform1i(uPickupBrush, 2)
        GLES30.glUniform2f(uPickupCenter, cx, cy)
        GLES30.glUniform1f(uPickupRadius, radius)
        GLES30.glUniform2f(uPickupCanvas, canvasW.toFloat(), canvasH.toFloat())
        GLES30.glUniform1f(uPickupMix, 0.65f)
        drawUnitQuad()
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)

        carryIndex = dst
    }

    /** Stamps the carried patch at ([x], [y]) on the layer with the brush mask. */
    private fun stampCarry(
        layerFbo: Int, x: Float, y: Float, radius: Float, rot: Float, alpha: Float, seed: Float
    ) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, layerFbo)
        GLES30.glViewport(0, 0, canvasW, canvasH)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFuncSeparate(
            GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA,
            GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA
        )

        GLES30.glUseProgram(smudgeProgram)
        GLES30.glUniformMatrix4fv(uSmudgeViewProj, 1, false, canvasOrtho, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, brushTex)
        GLES30.glUniform1i(uSmudgeBrush, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, carryTex[carryIndex])
        GLES30.glUniform1i(uSmudgeCarry, 1)

        instanceScratch.clear()
        instanceScratch.put(x)
        instanceScratch.put(y)
        instanceScratch.put(radius)
        instanceScratch.put(rot)
        instanceScratch.put(alpha)
        instanceScratch.put(seed)
        instanceScratch.put(0f)
        instanceScratch.put(0f)
        instanceScratch.flip()
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, instanceVbo)
        GLES30.glBufferData(
            GLES30.GL_ARRAY_BUFFER,
            STRIDE * 4,
            instanceScratch,
            GLES30.GL_STREAM_DRAW
        )
        bindDabAttributes()
        GLES30.glDrawArraysInstanced(GLES30.GL_TRIANGLES, 0, 6, 1)
        unbindDabAttributes()
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
    }

    // =====================================================================
    // Layer compositor (ping-pong, bottom to top)
    // =====================================================================

    private fun compositeLayers() {
        if (blendProgram == 0 || compFboA == 0) return

        // Start from the background colour (or transparent when it is hidden).
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, compFboA)
        GLES30.glViewport(0, 0, canvasW, canvasH)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        val bg = layers.findById(LayerManager.BACKGROUND_ID)
        if (bg != null && bg.isVisible) {
            val c = bg.color
            GLES30.glClearColor(
                Color.red(c) / 255f,
                Color.green(c) / 255f,
                Color.blue(c) / 255f,
                1f
            )
        } else {
            GLES30.glClearColor(0f, 0f, 0f, 0f)
        }
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

        var dstFbo = compFboA
        var dstTex = compTexA
        var srcFbo = compFboB
        var srcTex = compTexB

        setupCompositeBlend()

        var clipBase = 0
        val count = layers.count
        val onionOn = onionEnabled && onionProgram != 0
        val animOn = animationPreview
        val activeFrame = if (animOn || onionOn) activeFrameIndex() else -1
        for (i in 0 until count) {
            val layer = layers.get(i)
            if (layer.isBackground) continue
            if (animOn || onionOn) {
                val pinned = layer.id == pinnedBgId || layer.id == pinnedFgId
                val activeGroup = layers.activeLayer?.groupId ?: 0
                val isActiveFrame = layer.id == layers.activeLayerId ||
                    (activeGroup != 0 && layer.groupId == activeGroup)
                if (!pinned && !isActiveFrame) {
                    // Animation Assist: every other frame is hidden; when paused the
                    // neighbours are drawn as tinted onion skins instead.
                    if (onionOn && activeFrame >= 0 && layer.isVisible) {
                        val offset = frameIndexOf(layer.id) - activeFrame
                        if (offset != 0) {
                            val n = kotlin.math.abs(offset)
                            if (n <= onionFrames) {
                                val base = when (n) {
                                    1 -> 0.35f
                                    2 -> 0.22f
                                    3 -> 0.13f
                                    else -> 0.08f
                                }
                                val tint = if (offset < 0) ONION_PREV_TINT else ONION_NEXT_TINT
                                drawOnionLayer(dstFbo, layer.texture, tint, base * onionOpacity)
                                setupCompositeBlend()
                            }
                        }
                    }
                    continue
                }
            }
            if (!layer.isVisible) {
                // A hidden layer also hides everything clipped to it.
                clipBase = 0
                continue
            }
            if (layer.isClipped && clipBase == 0) continue

            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, srcFbo)
            GLES30.glViewport(0, 0, canvasW, canvasH)
            GLES30.glDisable(GLES30.GL_BLEND)

            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, layer.texture)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, dstTex)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
            GLES30.glBindTexture(
                GLES30.GL_TEXTURE_2D,
                if (layer.isClipped) clipBase else layer.texture
            )

            if (layer.maskFbo != 0) {
                GLES30.glActiveTexture(GLES30.GL_TEXTURE3)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, layer.maskTexture)
                GLES30.glUniform1i(uBlendLayerMask, 3)
                GLES30.glUniform1i(uBlendUseMask, 1)
            } else {
                GLES30.glUniform1i(uBlendUseMask, 0)
            }
            GLES30.glUniform1i(uBlendMode, layer.blendMode.id)
            val primaryFade = if (blendPrimary && onionOn && layer.id == layers.activeLayerId) 0.8f else 1f
            if (layer.id == keyframeLayerId) {
                GLES30.glUniform3f(uBlendUvX, keyframeUv[0], keyframeUv[1], keyframeUv[2])
                GLES30.glUniform3f(uBlendUvY, keyframeUv[3], keyframeUv[4], keyframeUv[5])
                GLES30.glUniform1f(uBlendOpacity, layer.opacity * keyframeOpacity)
            } else {
                GLES30.glUniform3f(uBlendUvX, 1f, 0f, 0f)
                GLES30.glUniform3f(uBlendUvY, 0f, 1f, 0f)
                GLES30.glUniform1f(uBlendOpacity, layer.opacity * primaryFade)
            }
            GLES30.glUniform1i(uBlendClip, if (layer.isClipped) 1 else 0)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 6)

            // Ping-pong: the buffer just written becomes the new destination.
            val swapFbo = dstFbo
            dstFbo = srcFbo
            srcFbo = swapFbo
            val swapTex = dstTex
            dstTex = srcTex
            srcTex = swapTex

            if (!layer.isClipped) clipBase = layer.texture

            // The lifted selection floats above its own layer. The lifted region is
            // erased from the composite first so the unwarped pixels can never show
            // through as a ghost copy under a Distort / Warp preview.
            if (selFloating && layer.id == layers.activeLayerId) {
                eraseSelectionMaskFrom(dstFbo)
                drawFloatingSelection(dstFbo)
                setupCompositeBlend()
            }
        }

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        compositeTex = dstTex
        compositeFbo = dstFbo
    }

    /** (Re)binds the layer blend program and the full-canvas quad. */
    private fun setupCompositeBlend() {
        GLES30.glUseProgram(blendProgram)
        GLES30.glUniformMatrix4fv(uBlendMatrix, 1, false, unitToNdc, 0)
        GLES30.glUniform2f(uBlendSize, 1f, 1f)
        GLES30.glUniform1i(uBlendSrc, 0)
        GLES30.glUniform1i(uBlendDst, 1)
        GLES30.glUniform1i(uBlendMask, 2)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quadVbo)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribDivisor(0, 0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, 0)
    }

    /** Draws the floating selection texture into [targetFbo] through [selMatrix]. */
    /** Destination-out the selection mask from [dstFbo] (hides unwarped preview pixels). */
    private fun eraseSelectionMaskFrom(dstFbo: Int) {
        if (selEraseProgram == 0 || selMaskTex == 0) return
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, dstFbo)
        GLES30.glViewport(0, 0, canvasW, canvasH)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFuncSeparate(
            GLES30.GL_ZERO, GLES30.GL_ONE_MINUS_SRC_ALPHA,
            GLES30.GL_ZERO, GLES30.GL_ONE_MINUS_SRC_ALPHA
        )
        GLES30.glUseProgram(selEraseProgram)
        GLES30.glUniformMatrix4fv(uSelEraseMatrix, 1, false, unitToNdc, 0)
        GLES30.glUniform2f(uSelEraseSize, 1f, 1f)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, selMaskTex)
        GLES30.glUniform1i(uSelEraseMask, 0)
        drawUnitQuad()
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    private fun drawFloatingSelection(targetFbo: Int) {
        if (!selFloating || quadProgram == 0 || selTex == 0) return
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, targetFbo)
        GLES30.glViewport(0, 0, canvasW, canvasH)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFuncSeparate(
            GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA,
            GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA
        )
        if (selWarpMode != 0) {
            // Distort / Warp: draw the selection through the 4x4 triangle mesh.
            System.arraycopy(selMeshPoints, 0, meshWarp.points, 0, 32)
            meshWarp.draw(selTex, canvasOrtho, canvasW, canvasH, selUvRect)
            GLES30.glDisable(GLES30.GL_BLEND)
            return
        }
        Matrix.multiplyMM(selMvp, 0, canvasOrtho, 0, selMatrix, 0)
        GLES30.glUseProgram(quadProgram)
        GLES30.glUniformMatrix4fv(uQuadMatrix, 1, false, selMvp, 0)
        GLES30.glUniform2f(uQuadSize, canvasW.toFloat(), canvasH.toFloat())
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, selTex)
        GLES30.glUniform1i(uQuadSampler, 0)
        drawUnitQuad()
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    // =====================================================================
    // Selection & transform
    // =====================================================================

    /** Mask FBO (colour + stencil), the floating selection target and the polygon VBO. */
    private fun createSelectionTargets() {
        val ids = IntArray(1)

        GLES30.glGenTextures(1, ids, 0)
        selMaskTex = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, selMaskTex)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, canvasW, canvasH, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        GLES30.glGenRenderbuffers(1, ids, 0)
        selStencilRb = ids[0]
        GLES30.glBindRenderbuffer(GLES30.GL_RENDERBUFFER, selStencilRb)
        GLES30.glRenderbufferStorage(
            GLES30.GL_RENDERBUFFER, GLES30.GL_DEPTH24_STENCIL8, canvasW, canvasH
        )

        GLES30.glGenFramebuffers(1, ids, 0)
        selMaskFbo = ids[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, selMaskFbo)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
            GLES30.GL_TEXTURE_2D, selMaskTex, 0
        )
        GLES30.glFramebufferRenderbuffer(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_DEPTH_STENCIL_ATTACHMENT,
            GLES30.GL_RENDERBUFFER, selStencilRb
        )
        val maskStatus = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        if (maskStatus != GLES30.GL_FRAMEBUFFER_COMPLETE) {
            Log.e(TAG, "Selection mask FBO not complete: 0x" + Integer.toHexString(maskStatus))
        }

        GLES30.glGenTextures(1, ids, 0)
        selTex = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, selTex)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, canvasW, canvasH, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        GLES30.glGenFramebuffers(1, ids, 0)
        selFbo = ids[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, selFbo)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
            GLES30.GL_TEXTURE_2D, selTex, 0
        )
        val selStatus = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        if (selStatus != GLES30.GL_FRAMEBUFFER_COMPLETE) {
            Log.e(TAG, "Selection FBO not complete: 0x" + Integer.toHexString(selStatus))
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)

        GLES30.glGenBuffers(1, ids, 0)
        polyVbo = ids[0]

        Matrix.setIdentityM(selMatrix, 0)
        selFloating = false
    }

    /**
     * Builds the polygon mask with the stencil buffer (even-odd fill), lifts
     * `layer * mask` into the floating selection texture and clears the lifted area
     * from the layer — exactly like cutting the selection out with the transform tool.
     */
    fun selectionLift(polygon: FloatArray, count: Int) {
        val layer = layers.activeLayer ?: return
        if (layer.isBackground || count < 3) return
        if (selMaskFbo == 0 || selFbo == 0) return
        drawPendingDabs()
        undoManager?.pushPixels(layer.id)
        notifyHistory()

        // Original bounds of the lifted pixels: the UV rect of the warp mesh.
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (i in 0 until count) {
            val px = polygon[i * 2]
            val py = polygon[i * 2 + 1]
            if (px < minX) minX = px
            if (px > maxX) maxX = px
            if (py < minY) minY = py
            if (py > maxY) maxY = py
        }
        selUvRect[0] = minX
        selUvRect[1] = minY
        selUvRect[2] = (maxX - minX).coerceAtLeast(1f)
        selUvRect[3] = (maxY - minY).coerceAtLeast(1f)
        selWarpMode = 0

        // 1. polygon into the vertex buffer (canvas pixels)
        val fb = ByteBuffer.allocateDirect(count * 2 * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
        fb.put(polygon, 0, count * 2)
        fb.flip()
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, polyVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, count * 2 * 4, fb, GLES30.GL_DYNAMIC_DRAW)

        // 2. clear mask colour + stencil
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, selMaskFbo)
        GLES30.glViewport(0, 0, canvasW, canvasH)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glClearColor(0f, 0f, 0f, 0f)
        GLES30.glClearStencil(0)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_STENCIL_BUFFER_BIT)

        // 3. stencil: invert for every polygon pixel (even-odd rule)
        GLES30.glEnable(GLES30.GL_STENCIL_TEST)
        GLES30.glColorMask(false, false, false, false)
        GLES30.glStencilFunc(GLES30.GL_ALWAYS, 0, 0xFF)
        GLES30.glStencilOp(GLES30.GL_KEEP, GLES30.GL_KEEP, GLES30.GL_INVERT)
        GLES30.glUseProgram(lineProgram)
        GLES30.glUniformMatrix4fv(uLineMatrix, 1, false, canvasOrtho, 0)
        GLES30.glUniform4f(uLineColor, 1f, 1f, 1f, 1f)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribDivisor(0, 0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, 0)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_FAN, 0, count)
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glColorMask(true, true, true, true)

        // 4. fill where the stencil is set
        GLES30.glStencilFunc(GLES30.GL_NOTEQUAL, 0, 0xFF)
        GLES30.glStencilOp(GLES30.GL_KEEP, GLES30.GL_KEEP, GLES30.GL_KEEP)
        GLES30.glUseProgram(flatProgram)
        GLES30.glUniformMatrix4fv(uFlatMatrix, 1, false, unitToNdc, 0)
        GLES30.glUniform2f(uFlatSize, 1f, 1f)
        drawUnitQuad()
        GLES30.glDisable(GLES30.GL_STENCIL_TEST)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)

        liftMaskedLayer(layer)
        Matrix.setIdentityM(selMatrix, 0)
        selFloating = true
        compositeDirty = true
    }

    /** Updates the canvas-space transform of the floating selection. */
    fun selectionSetTransform(matrix: FloatArray) {
        System.arraycopy(matrix, 0, selMatrix, 0, 16)
        compositeDirty = true
    }

    /** Distort / Warp state of the floating selection (mode 0 uniform, 1 distort, 2 warp). */
    fun selectionSetWarp(mode: Int, points: FloatArray) {
        selWarpMode = mode
        System.arraycopy(points, 0, selMeshPoints, 0, minOf(points.size, 32))
        compositeDirty = true
    }

    /** Lifts the masked pixels of [layer] into the floating selection and erases them. */
    private fun liftMaskedLayer(layer: PaintLayer) {
        // 5. lift: selection = layer * mask
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, selFbo)
        GLES30.glViewport(0, 0, canvasW, canvasH)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glUseProgram(selLiftProgram)
        GLES30.glUniformMatrix4fv(uSelLiftMatrix, 1, false, unitToNdc, 0)
        GLES30.glUniform2f(uSelLiftSize, 1f, 1f)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, layer.texture)
        GLES30.glUniform1i(uSelLiftLayer, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, selMaskTex)
        GLES30.glUniform1i(uSelLiftMask, 1)
        drawUnitQuad()
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)

        // 6. erase the lifted pixels from the layer
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, layer.fbo)
        GLES30.glViewport(0, 0, canvasW, canvasH)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFuncSeparate(
            GLES30.GL_ZERO, GLES30.GL_ONE_MINUS_SRC_ALPHA,
            GLES30.GL_ZERO, GLES30.GL_ONE_MINUS_SRC_ALPHA
        )
        GLES30.glUseProgram(selEraseProgram)
        GLES30.glUniformMatrix4fv(uSelEraseMatrix, 1, false, unitToNdc, 0)
        GLES30.glUniform2f(uSelEraseSize, 1f, 1f)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, selMaskTex)
        GLES30.glUniform1i(uSelEraseMask, 0)
        drawUnitQuad()
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)

    }

    /** Lifts pixels using an arbitrary 8-bit coverage mask (wand / invert / feather). */
    fun selectionLiftMask(mask: ByteArray) {
        val layer = layers.activeLayer ?: return
        if (layer.isBackground) return
        if (selMaskFbo == 0 || selFbo == 0) return
        val n = canvasW * canvasH
        if (mask.size < n) return
        drawPendingDabs()
        undoManager?.pushPixels(layer.id)
        notifyHistory()

        val buf = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder())
        for (i in 0 until n) {
            val a = mask[i].toInt() and 0xFF
            buf.put(255.toByte())
            buf.put(255.toByte())
            buf.put(255.toByte())
            buf.put(a.toByte())
        }
        buf.position(0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, selMaskTex)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, canvasW, canvasH, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf
        )
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        liftMaskedLayer(layer)
    }

    /**
     * Magic-wand selection: flood fills the contiguous colour region under
     * ([x], [y]) on the active layer and lifts it. Reports the bounding box.
     */
    fun selectionWand(
        x: Float,
        y: Float,
        threshold: Float,
        feather: Float,
        invert: Boolean,
        onDone: (Float, Float, Float, Float) -> Unit
    ) {
        val layer = layers.activeLayer ?: return
        if (layer.isBackground) return
        val pixels = readLayerPixels(layer) ?: return
        val mask = SelectionManager.wandMask(
            pixels, canvasW, canvasH,
            x.toInt().coerceIn(0, canvasW - 1), y.toInt().coerceIn(0, canvasH - 1),
            threshold, feather, invert
        ) ?: return
        var minX = canvasW
        var minY = canvasH
        var maxX = 0
        var maxY = 0
        for (py in 0 until canvasH) {
            for (px in 0 until canvasW) {
                if ((mask[py * canvasW + px].toInt() and 0xFF) > 8) {
                    if (px < minX) minX = px
                    if (px > maxX) maxX = px
                    if (py < minY) minY = py
                    if (py > maxY) maxY = py
                }
            }
        }
        selectionLiftMask(mask)
        onDone(minX.toFloat(), minY.toFloat(), (maxX + 1).toFloat(), (maxY + 1).toFloat())
    }

    /** Colour Fill mode: fills the floating selection with [color] through the mask. */
    fun selectionFillColor(color: Int) {
        if (!selFloating || selFbo == 0 || selMaskFbo == 0) return
        if (selFillProgram == 0) return
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, selFbo)
        GLES30.glViewport(0, 0, canvasW, canvasH)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glUseProgram(selFillProgram)
        GLES30.glUniformMatrix4fv(uSelFillMatrix, 1, false, unitToNdc, 0)
        GLES30.glUniform2f(uSelFillSize, 1f, 1f)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, selMaskTex)
        GLES30.glUniform1i(uSelFillMask, 0)
        GLES30.glUniform4f(
            uSelFillColor,
            Color.red(color) / 255f, Color.green(color) / 255f, Color.blue(color) / 255f, 1f
        )
        drawUnitQuad()
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        compositeDirty = true
    }

    /** Invert Selection: restores the layer and lifts everything outside the mask. */
    fun selectionInvert(onDone: (Float, Float, Float, Float) -> Unit) {
        if (!selFloating || selMaskFbo == 0) return
        val n = canvasW * canvasH
        val buf = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder())
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, selMaskFbo)
        GLES30.glReadPixels(0, 0, canvasW, canvasH, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        buf.position(0)
        val mask = ByteArray(n)
        for (i in 0 until n) {
            buf.position(i * 4 + 3)
            val a = buf.get().toInt() and 0xFF
            mask[i] = (255 - a).toByte()
        }
        // Put the lifted pixels back, then lift the inverted region.
        undoManager?.restoreTopPixels()
        undoManager?.dropTopPixels()
        selFloating = false
        notifyHistory()
        var minX = canvasW
        var minY = canvasH
        var maxX = 0
        var maxY = 0
        for (py in 0 until canvasH) {
            for (px in 0 until canvasW) {
                if ((mask[py * canvasW + px].toInt() and 0xFF) > 8) {
                    if (px < minX) minX = px
                    if (px > maxX) maxX = px
                    if (py < minY) minY = py
                    if (py > maxY) maxY = py
                }
            }
        }
        selectionLiftMask(mask)
        onDone(minX.toFloat(), minY.toFloat(), (maxX + 1).toFloat(), (maxY + 1).toFloat())
    }

    /** Bakes the transformed selection into the active layer and ends the transform. */
    fun selectionApply() {
        val layer = layers.activeLayer ?: return
        if (!selFloating || layer.isBackground) return
        drawFloatingSelection(layer.fbo)
        selFloating = false
        compositeDirty = true
    }

    /** Stamps a copy of the selection onto the layer and keeps it floating. */
    fun selectionDuplicate() {
        val layer = layers.activeLayer ?: return
        if (!selFloating || layer.isBackground) return
        drawFloatingSelection(layer.fbo)
        compositeDirty = true
    }

    /** Drops the floating selection (Cut keeps the hole in the layer). */
    fun selectionCancel() {
        selFloating = false
        compositeDirty = true
    }

    /** Cancel: drops the floating selection, restores the layer and removes the undo entry. */
    fun selectionCancelRestore() {
        selFloating = false
        undoManager?.restoreTopPixels()
        undoManager?.dropTopPixels()
        compositeDirty = true
        notifyHistory()
    }

    val hasFloatingSelection: Boolean get() = selFloating

    // =====================================================================
    // Colour adjustments (HSB + colour balance)
    // =====================================================================

    /** 2048x2048 target that keeps the untouched layer while an adjustment previews. */
    private fun createAdjustmentTarget() {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        adjSourceTex = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, adjSourceTex)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, canvasW, canvasH, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        GLES30.glGenFramebuffers(1, ids, 0)
        adjSourceFbo = ids[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, adjSourceFbo)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
            GLES30.GL_TEXTURE_2D, adjSourceTex, 0
        )
        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        if (status != GLES30.GL_FRAMEBUFFER_COMPLETE) {
            Log.e(TAG, "Adjustment source FBO not complete: 0x" + Integer.toHexString(status))
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        adjActive = false
    }

    /** Two 2048x2048 targets for the separable blur ping-pong (also used by bloom). */
    private fun createBlurTargets() {
        val a = createTarget()
        blurFboA = a[0]
        blurTexA = a[1]
        val b = createTarget()
        blurFboB = b[0]
        blurTexB = b[1]
    }

    /**
     * Guarantees the adjustment source texture and the blur ping-pong targets exist and
     * their FBOs are complete; re-creates them lazily when needed. Returns false when the
     * source target still cannot be used (callers then skip the pass).
     */
    private fun ensureAdjustmentTargets(): Boolean {
        if (adjSourceFbo == 0 || adjSourceTex == 0) createAdjustmentTarget()
        if (blurFboA == 0 || blurTexA == 0 || blurFboB == 0 || blurTexB == 0) createBlurTargets()
        if (adjSourceFbo == 0 || adjSourceTex == 0) return false
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, adjSourceFbo)
        val ok = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER) == GLES30.GL_FRAMEBUFFER_COMPLETE
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        if (!ok) Log.e(TAG, "Adjustment source FBO incomplete, skipping preview")
        return ok
    }

    /** Starts an adjustment session: clones the active layer and pushes an undo entry. */
    fun adjustmentBegin() {
        val layer = layers.activeLayer ?: return
        if (layer.isBackground) return
        if (!ensureAdjustmentTargets()) return
        drawPendingDabs()
        undoManager?.pushPixels(layer.id)
        notifyHistory()
        blitTexture(layer.texture, adjSourceFbo)
        adjActive = true
        compositeDirty = true
    }

    /**
     * Live preview: renders the selected adjustment from the untouched source texture
     * into the active layer FBO. With [compare] the original source is shown instead.
     * kind: 0 HSB, 1 colour balance, 2 gaussian blur, 3 bloom, 4 sharpen.
     * params = [hue, sat, bright, balR, balG, balB, blur, bloomThreshold, bloomSize, bloomBurn, sharpen].
     */
    fun adjustmentPreview(kind: Int, params: FloatArray, compare: Boolean) {
        val layer = layers.activeLayer ?: return
        if (!adjActive || layer.isBackground) return
        if (params.size < 16) return
        if (!ensureAdjustmentTargets()) {
            blitTexture(adjSourceTex, layer.fbo)
            compositeDirty = true
            return
        }

        if (compare || adjProgram == 0) {
            blitTexture(adjSourceTex, layer.fbo)
        } else {
            when (kind) {
                2 -> renderBlur(layer.fbo, params[6])
                3 -> renderBloom(layer.fbo, params[7], params[8], params[9])
                4 -> renderSharpen(layer.fbo, params[10])
                5 -> renderCurves(layer.fbo, params)
                6 -> renderGradientMap(layer.fbo, params)
                7 -> renderChromatic(layer.fbo, params)
                8 -> renderHalftone(layer.fbo, params)
                else -> renderColorAdjust(layer.fbo, params)
            }
        }
        compositeDirty = true
    }

    /** HSB + colour balance preview (kind 0 / 1). */
    private fun renderColorAdjust(targetFbo: Int, params: FloatArray) {
        beginFullscreen(adjProgram, uAdjMatrix, uAdjSize, targetFbo)
        bindTex(0, adjSourceTex)
        GLES30.glUniform1i(uAdjSrc, 0)
        GLES30.glUniform1f(uAdjHue, params[0])
        GLES30.glUniform1f(uAdjSat, params[1])
        GLES30.glUniform1f(uAdjBright, params[2])
        GLES30.glUniform3f(uAdjBalance, params[3], params[4], params[5])
        drawUnitQuad()
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    /**
     * Two-pass separable gaussian blur: horizontal pass into the ping-pong FBO, then
     * vertical pass into [targetFbo]. Radius is 0..64 px; the kernel is normalised so
     * premultiplied alpha blurs softly without darkening transparent edges.
     */
    private fun renderBlur(targetFbo: Int, radius01: Float) {
        val radius = radius01.coerceIn(0f, 1f) * 64f
        if (radius < 0.5f || blurProgram == 0 || blurFboA == 0) {
            blitTexture(adjSourceTex, targetFbo)
            return
        }
        val texelX = 1f / canvasW
        val texelY = 1f / canvasH

        // Pass 1: horizontal (source -> blurFboA)
        beginFullscreen(blurProgram, uBlurMatrix, uBlurSize, blurFboA)
        bindTex(0, adjSourceTex)
        GLES30.glUniform1i(uBlurSrc, 0)
        GLES30.glUniform2f(uBlurDir, texelX, 0f)
        GLES30.glUniform1f(uBlurRadius, radius)
        drawUnitQuad()

        // Pass 2: vertical (blurTexA -> targetFbo)
        beginFullscreen(blurProgram, uBlurMatrix, uBlurSize, targetFbo)
        bindTex(0, blurTexA)
        GLES30.glUniform1i(uBlurSrc, 0)
        GLES30.glUniform2f(uBlurDir, 0f, texelY)
        GLES30.glUniform1f(uBlurRadius, radius)
        drawUnitQuad()

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    /**
     * Bloom: (1) extract highlights above the threshold, (2) blur them horizontally and
     * vertically, (3) add the glow back over the source (screen/add with burn strength).
     */
    private fun renderBloom(targetFbo: Int, threshold: Float, size: Float, burn: Float) {
        if (bloomExtractProgram == 0 || bloomCompositeProgram == 0 || blurProgram == 0 ||
            blurFboA == 0 || blurFboB == 0
        ) {
            blitTexture(adjSourceTex, targetFbo)
            return
        }
        val radius = 6f + size.coerceIn(0f, 1f) * 58f
        val texelX = 1f / canvasW
        val texelY = 1f / canvasH

        // 1. bright extract -> blurFboA
        beginFullscreen(bloomExtractProgram, uBloomExtractMatrix, uBloomExtractSize, blurFboA)
        bindTex(0, adjSourceTex)
        GLES30.glUniform1i(uBloomExtractSrc, 0)
        GLES30.glUniform1f(uBloomExtractThreshold, threshold.coerceIn(0f, 0.99f))
        drawUnitQuad()

        // 2a. horizontal blur: blurTexA -> blurFboB
        beginFullscreen(blurProgram, uBlurMatrix, uBlurSize, blurFboB)
        bindTex(0, blurTexA)
        GLES30.glUniform1i(uBlurSrc, 0)
        GLES30.glUniform2f(uBlurDir, texelX, 0f)
        GLES30.glUniform1f(uBlurRadius, radius)
        drawUnitQuad()

        // 2b. vertical blur: blurTexB -> blurFboA
        beginFullscreen(blurProgram, uBlurMatrix, uBlurSize, blurFboA)
        bindTex(0, blurTexB)
        GLES30.glUniform1i(uBlurSrc, 0)
        GLES30.glUniform2f(uBlurDir, 0f, texelY)
        GLES30.glUniform1f(uBlurRadius, radius)
        drawUnitQuad()

        // 3. composite source + glow -> targetFbo
        beginFullscreen(bloomCompositeProgram, uBloomCompMatrix, uBloomCompSize, targetFbo)
        bindTex(0, adjSourceTex)
        GLES30.glUniform1i(uBloomCompSrc, 0)
        bindTex(1, blurTexA)
        GLES30.glUniform1i(uBloomCompGlow, 1)
        GLES30.glUniform1f(uBloomCompBurn, burn.coerceIn(0f, 1f))
        drawUnitQuad()

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    /** 3x3 unsharp-mask sharpen (amount 0..1). */
    private fun renderSharpen(targetFbo: Int, amount: Float) {
        if (sharpenProgram == 0 || amount <= 0.001f) {
            blitTexture(adjSourceTex, targetFbo)
            return
        }
        beginFullscreen(sharpenProgram, uSharpenMatrix, uSharpenSize, targetFbo)
        bindTex(0, adjSourceTex)
        GLES30.glUniform1i(uSharpenSrc, 0)
        GLES30.glUniform2f(uSharpenTexel, 1f / canvasW, 1f / canvasH)
        GLES30.glUniform1f(uSharpenAmount, amount.coerceIn(0f, 1f))
        drawUnitQuad()
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    /** Binds a fullscreen-quad program targeting [targetFbo] at canvas size. */
    private fun beginFullscreen(program: Int, matrixLoc: Int, sizeLoc: Int, targetFbo: Int) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, targetFbo)
        GLES30.glViewport(0, 0, canvasW, canvasH)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glUseProgram(program)
        GLES30.glUniformMatrix4fv(matrixLoc, 1, false, unitToNdc, 0)
        GLES30.glUniform2f(sizeLoc, 1f, 1f)
    }

    private fun bindTex(unit: Int, texture: Int) {
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
    }

    /** Bakes the preview: the layer already holds the adjusted pixels. */    /** Bakes the preview: the layer already holds the adjusted pixels. */
    fun adjustmentApply() {
        adjActive = false
        compositeDirty = true
        notifyHistory()
    }

    /** Cancels: restores the layer from the snapshot and drops the undo entry. */
    fun adjustmentCancel() {
        adjActive = false
        undoManager?.restoreTopPixels()
        undoManager?.dropTopPixels()
        compositeDirty = true
        notifyHistory()
    }

    val isAdjusting: Boolean get() = adjActive

    // =====================================================================
    // Photo import + reference overview
    // =====================================================================

    /** Small 256x256 target used for the live reference-window overview. */
    private fun createReferenceTarget() {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        refTex = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, refTex)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, REF_SIZE, REF_SIZE, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        GLES30.glGenFramebuffers(1, ids, 0)
        refFbo = ids[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, refFbo)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
            GLES30.GL_TEXTURE_2D, refTex, 0
        )
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        refScratch = ByteBuffer.allocateDirect(REF_SIZE * REF_SIZE * 4)
            .order(ByteOrder.nativeOrder())
    }

    /**
     * "Insert a Photo": adds a new layer above the active one and draws [bitmap] into it
     * inside the canvas rect (x0, y0, w, h) — already aspect-fitted by the caller.
     */
    fun insertPhotoLayer(bitmap: Bitmap, x0: Float, y0: Float, w: Float, h: Float) {
        drawPendingDabs()
        val layer = layers.createLayerAboveActive()
        undoManager?.pushLayerAdded(layer.id, layers.indexOf(layer.id))

        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        val tex = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, layer.fbo)
        GLES30.glViewport(0, 0, canvasW, canvasH)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)

        Matrix.setIdentityM(photoMatrix, 0)
        Matrix.translateM(photoMatrix, 0, x0, y0, 0f)
        Matrix.scaleM(photoMatrix, 0, w, h, 1f)
        Matrix.multiplyMM(photoMvp, 0, canvasOrtho, 0, photoMatrix, 0)

        GLES30.glUseProgram(quadProgram)
        GLES30.glUniformMatrix4fv(uQuadMatrix, 1, false, photoMvp, 0)
        GLES30.glUniform2f(uQuadSize, 1f, 1f)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
        GLES30.glUniform1i(uQuadSampler, 0)
        drawUnitQuad()

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glDeleteTextures(1, intArrayOf(tex), 0)
        compositeDirty = true
        notifyLayers()
        notifyHistory()
    }

    /** Renders the composited artwork into a 256x256 bitmap for the reference window. */
    fun requestReferenceSnapshot() {
        if (refFbo == 0 || compositeTex == 0 || quadProgram == 0) return
        val scratch = refScratch ?: return

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, refFbo)
        GLES30.glViewport(0, 0, REF_SIZE, REF_SIZE)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glUseProgram(quadProgram)
        GLES30.glUniformMatrix4fv(uQuadMatrix, 1, false, unitToNdc, 0)
        GLES30.glUniform2f(uQuadSize, 1f, 1f)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, compositeTex)
        GLES30.glUniform1i(uQuadSampler, 0)
        drawUnitQuad()

        scratch.clear()
        GLES30.glReadPixels(0, 0, REF_SIZE, REF_SIZE, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, scratch)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)

        val pixels = IntArray(REF_SIZE * REF_SIZE)
        for (i in pixels.indices) {
            val o = i * 4
            val r = scratch.get(o).toInt() and 0xFF
            val g = scratch.get(o + 1).toInt() and 0xFF
            val b = scratch.get(o + 2).toInt() and 0xFF
            val a = scratch.get(o + 3).toInt() and 0xFF
            pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        val bitmap = Bitmap.createBitmap(REF_SIZE, REF_SIZE, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, REF_SIZE, 0, 0, REF_SIZE, REF_SIZE)
        onReferenceBitmap?.invoke(bitmap)
    }

    // =====================================================================
    // Liquify warp
    // =====================================================================

    /** Two 2048x2048 ping-pong targets for the liquify warp. */
    private fun createLiquifyTargets() {
        val a = createTarget()
        liqFbo[0] = a[0]
        liqTex[0] = a[1]
        val b = createTarget()
        liqFbo[1] = b[0]
        liqTex[1] = b[1]
        liqCur = 0
    }

    /** Starts a liquify session: clone the layer into the origin + warp buffers, push undo. */
    fun liquifyBegin() {
        val layer = layers.activeLayer ?: return
        if (layer.isBackground || liqFbo[0] == 0 || adjSourceFbo == 0) return
        drawPendingDabs()
        undoManager?.pushPixels(layer.id)
        notifyHistory()
        blitTexture(layer.texture, adjSourceFbo)   // untouched origin (used by Reset)
        blitTexture(layer.texture, liqFbo[0])
        liqCur = 0
        liqActive = true
        compositeDirty = true
    }

    /**
     * One liquify dab: warps the current buffer around ([cx], [cy]) in canvas pixels
     * into the other ping-pong target, then shows it on the active layer.
     */
    fun liquifyDab(cx: Float, cy: Float, prevX: Float, prevY: Float, radiusPx: Float, strength: Float, modeId: Int) {
        val layer = layers.activeLayer ?: return
        if (!liqActive || liquifyProgram == 0 || liqFbo[0] == 0) return
        val src = liqCur
        val dst = 1 - liqCur
        val size = canvasW.toFloat()

        beginFullscreen(liquifyProgram, uLiqMatrix, uLiqSize, liqFbo[dst])
        bindTex(0, liqTex[src])
        GLES30.glUniform1i(uLiqSrc, 0)
        GLES30.glUniform2f(uLiqCenter, cx / size, cy / size)
        GLES30.glUniform2f(uLiqDelta, (cx - prevX) / size, (cy - prevY) / size)
        GLES30.glUniform1f(uLiqRadius, (radiusPx / size).coerceAtLeast(0.001f))
        GLES30.glUniform1f(uLiqStrength, strength.coerceIn(0f, 1f))
        GLES30.glUniform1i(uLiqMode, modeId)
        drawUnitQuad()
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)

        liqCur = dst
        blitTexture(liqTex[liqCur], layer.fbo)
        compositeDirty = true
    }

    /** Liquify Reset: back to the untouched origin. */
    fun liquifyReset() {
        val layer = layers.activeLayer ?: return
        if (!liqActive) return
        blitTexture(adjSourceTex, liqFbo[liqCur])
        blitTexture(adjSourceTex, layer.fbo)
        compositeDirty = true
    }

    /** Liquify Apply: the layer already shows the warped result. */
    fun liquifyApply() {
        liqActive = false
        compositeDirty = true
        notifyHistory()
    }

    /** Liquify Cancel: restore the layer from the undo snapshot and drop the entry. */
    fun liquifyCancel() {
        liqActive = false
        undoManager?.restoreTopPixels()
        undoManager?.dropTopPixels()
        compositeDirty = true
        notifyHistory()
    }

    val isLiquifying: Boolean get() = liqActive

    // =====================================================================
    // Time-lapse keyframes
    // =====================================================================

    /** 720x720 target the composited artwork is downscaled into for a keyframe. */
    private fun createTimeLapseTarget() {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        tlTex = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tlTex)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, TL_SIZE, TL_SIZE, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        GLES30.glGenFramebuffers(1, ids, 0)
        tlFbo = ids[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, tlFbo)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
            GLES30.GL_TEXTURE_2D, tlTex, 0
        )
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        tlScratch = ByteBuffer.allocateDirect(TL_SIZE * TL_SIZE * 4).order(ByteOrder.nativeOrder())
    }

    /** Renders the composited artwork at 720x720 and reports it through [onTimeLapseFrame]. */
    fun requestTimeLapseFrame() {
        if (tlFbo == 0 || compositeTex == 0 || quadProgram == 0) return
        val scratch = tlScratch ?: return

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, tlFbo)
        GLES30.glViewport(0, 0, TL_SIZE, TL_SIZE)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glUseProgram(quadProgram)
        GLES30.glUniformMatrix4fv(uQuadMatrix, 1, false, unitToNdc, 0)
        GLES30.glUniform2f(uQuadSize, 1f, 1f)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, compositeTex)
        GLES30.glUniform1i(uQuadSampler, 0)
        drawUnitQuad()

        scratch.clear()
        GLES30.glReadPixels(0, 0, TL_SIZE, TL_SIZE, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, scratch)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)

        val pixels = IntArray(TL_SIZE * TL_SIZE)
        for (i in pixels.indices) {
            val o = i * 4
            val r = scratch.get(o).toInt() and 0xFF
            val g = scratch.get(o + 1).toInt() and 0xFF
            val b = scratch.get(o + 2).toInt() and 0xFF
            val a = scratch.get(o + 3).toInt() and 0xFF
            pixels[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
        }
        val bitmap = Bitmap.createBitmap(TL_SIZE, TL_SIZE, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, TL_SIZE, 0, 0, TL_SIZE, TL_SIZE)
        onTimeLapseFrame?.invoke(bitmap)
    }

    // =====================================================================
    // Project save / restore
    // =====================================================================

    /** Reads one layer FBO back into an ARGB bitmap (canvas size). */
    private fun readLayerBitmap(layer: PaintLayer): Bitmap? {
        val n = canvasW * canvasH
        val buf = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder())
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, layer.fbo)
        GLES30.glReadPixels(0, 0, canvasW, canvasH, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        val pixels = IntArray(n)
        buf.rewind()
        buf.asIntBuffer().get(pixels)   // bulk copy: RGBA bytes -> ints (ABGR in memory order)
        for (i in 0 until n) {
            val c = pixels[i]
            // swap the R and B bytes so the int is ARGB for Bitmap.setPixels
            pixels[i] = (c and 0xFF00FF00.toInt()) or
                ((c and 0x00FF0000) ushr 16) or
                ((c and 0x000000FF) shl 16)
        }
        val bitmap = Bitmap.createBitmap(canvasW, canvasH, Bitmap.Config.ARGB_8888)
        bitmap.setPixels(pixels, 0, canvasW, 0, 0, canvasW, canvasH)
        return bitmap
    }

    /** Captures every paint layer + a 256x256 thumbnail of the composite. */
    fun captureProject() {
        drawPendingDabs()
        if (compositeDirty) {
            compositeLayers()
            compositeDirty = false
        }
        val list = ArrayList<LayerSaveData>()
        for (i in 0 until layers.count) {
            val layer = layers.get(i)
            if (layer.isBackground) continue
            val bmp = readLayerBitmap(layer) ?: continue
            list.add(
                LayerSaveData(
                    layer.id, layer.name, layer.isVisible, layer.opacity,
                    layer.blendMode.id, layer.alphaLock, layer.isClipped, bmp
                )
            )
        }
        val thumb = readCompositeThumbnail()
        val activeId = layers.activeLayerId
        var activeIndex = 0
        for (i in list.indices) {
            if (list[i].id == activeId) activeIndex = i
        }
        onProjectCaptured?.invoke(list, thumb, activeIndex)
    }

    /** 512x512 target for the gallery card thumbnail. */
    private fun createGalleryThumbTarget() {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        galTex = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, galTex)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, GAL_SIZE, GAL_SIZE, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        GLES30.glGenFramebuffers(1, ids, 0)
        galFbo = ids[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, galFbo)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
            GLES30.GL_TEXTURE_2D, galTex, 0
        )
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        galScratch = ByteBuffer.allocateDirect(GAL_SIZE * GAL_SIZE * 4).order(ByteOrder.nativeOrder())
    }

    /** 512x512 thumbnail of the current composite (fast: one small pass + readback). */
    private fun readCompositeThumbnail(): Bitmap {
        val scratch = galScratch
        if (galFbo == 0 || compositeTex == 0 || quadProgram == 0 || scratch == null) {
            return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, galFbo)
        GLES30.glViewport(0, 0, GAL_SIZE, GAL_SIZE)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glUseProgram(quadProgram)
        GLES30.glUniformMatrix4fv(uQuadMatrix, 1, false, unitToNdc, 0)
        GLES30.glUniform2f(uQuadSize, 1f, 1f)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, compositeTex)
        GLES30.glUniform1i(uQuadSampler, 0)
        drawUnitQuad()
        scratch.clear()
        GLES30.glReadPixels(0, 0, GAL_SIZE, GAL_SIZE, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, scratch)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)

        val n = GAL_SIZE * GAL_SIZE
        val pixels = IntArray(n)
        scratch.rewind()
        scratch.asIntBuffer().get(pixels)
        for (i in 0 until n) {
            val c = pixels[i]
            pixels[i] = (c and 0xFF00FF00.toInt()) or
                ((c and 0x00FF0000) ushr 16) or
                ((c and 0x000000FF) shl 16)
        }
        val bmp = Bitmap.createBitmap(GAL_SIZE, GAL_SIZE, Bitmap.Config.ARGB_8888)
        bmp.setPixels(pixels, 0, GAL_SIZE, 0, 0, GAL_SIZE, GAL_SIZE)
        return bmp
    }

    /** Rebuilds the layer stack from a saved project and uploads every layer PNG. */    /** Rebuilds the layer stack from a saved project and uploads every layer PNG. */
    fun restoreProject(data: List<LayerRestoreData>, background: Int, activeIndex: Int) {
        layers.release()
        layers.initialize()
        // drop the default paint layer created by initialize()
        val defaults = ArrayList<Int>()
        for (i in 0 until layers.count) {
            val l = layers.get(i)
            if (!l.isBackground) defaults.add(l.id)
        }
        for (id in defaults) layers.removeLayer(id)

        val bg = layers.findById(LayerManager.BACKGROUND_ID)
        if (bg != null) bg.color = background

        for (d in data) {
            val layer = layers.createLayer(
                name = d.name,
                index = layers.count,
                id = d.id,
                opacity = d.opacity,
                blend = BlendMode.fromId(d.blendId),
                visible = d.visible,
                alphaLock = d.alphaLock,
                clipped = d.clipped
            )
            val bmp = d.bitmap
            if (bmp != null) {
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, layer.texture)
                GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bmp, 0)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
            }
        }
        val target = layers.get(activeIndex.coerceIn(0, (layers.count - 1).coerceAtLeast(0)))
        layers.setActive(target.id)
        compositeDirty = true
        notifyLayers()
        notifyHistory()
    }

    // =====================================================================
    // ColorDrop flood fill
    // =====================================================================

    /** Reads the active layer's pixels back for the flood fill (pushes an undo entry). */
    fun colorDropBegin() {
        val layer = layers.activeLayer ?: return
        if (layer.isBackground) return
        drawPendingDabs()
        undoManager?.pushPixels(layer.id)
        notifyHistory()
        val pixels = readLayerPixels(layer) ?: return
        onColorDropPixels?.invoke(pixels, canvasW, canvasH)
    }

    /** Fast bulk readback of a layer FBO into ARGB ints. */
    private fun readLayerPixels(layer: PaintLayer): IntArray? {
        val n = canvasW * canvasH
        val buf = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder())
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, layer.fbo)
        GLES30.glReadPixels(0, 0, canvasW, canvasH, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        val pixels = IntArray(n)
        buf.rewind()
        buf.asIntBuffer().get(pixels)
        for (i in 0 until n) {
            val c = pixels[i]
            pixels[i] = (c and 0xFF00FF00.toInt()) or
                ((c and 0x00FF0000) ushr 16) or
                ((c and 0x000000FF) shl 16)
        }
        return pixels
    }

    /** Uploads the filled pixels into the active layer texture (live threshold preview). */
    fun colorDropPreview(pixels: IntArray) {
        val layer = layers.activeLayer ?: return
        if (layer.isBackground || pixels.size != canvasW * canvasH) return
        val bmp = Bitmap.createBitmap(pixels, canvasW, canvasH, Bitmap.Config.ARGB_8888)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, layer.texture)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bmp, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        bmp.recycle()
        compositeDirty = true
    }

    fun colorDropCommit() {
        compositeDirty = true
        notifyHistory()
    }

    fun colorDropCancel() {
        undoManager?.restoreTopPixels()
        undoManager?.dropTopPixels()
        compositeDirty = true
        notifyHistory()
    }

    // =====================================================================
    // Typography text tool
    // =====================================================================

    /** "Add Text": creates a new layer above the active one and pushes an undo entry. */
    fun textBegin() {
        drawPendingDabs()
        val layer = layers.createLayerAboveActive()
        textLayerId = layer.id
        undoManager?.pushLayerAdded(layer.id, layers.indexOf(layer.id))
        compositeDirty = true
        notifyLayers()
        notifyHistory()
    }

    /** Draws the rasterised text bitmap into the text layer with the live transform. */
    fun textUpdate(bitmap: Bitmap, cx: Float, cy: Float, scale: Float, rotationDeg: Float) {
        val layer = layers.activeLayer ?: return
        if (layer.isBackground || quadProgram == 0) return

        if (textTex == 0) {
            val ids = IntArray(1)
            GLES30.glGenTextures(1, ids, 0)
            textTex = ids[0]
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textTex)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textTex)
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
        textW = bitmap.width
        textH = bitmap.height
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)

        // clear the text layer, then draw the transformed text block
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, layer.fbo)
        GLES30.glViewport(0, 0, canvasW, canvasH)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glClearColor(0f, 0f, 0f, 0f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

        Matrix.setIdentityM(textMatrix, 0)
        Matrix.translateM(textMatrix, 0, cx, cy, 0f)
        Matrix.rotateM(textMatrix, 0, rotationDeg, 0f, 0f, 1f)
        Matrix.scaleM(textMatrix, 0, scale, scale, 1f)
        Matrix.translateM(textMatrix, 0, -textW * 0.5f, -textH * 0.5f, 0f)
        Matrix.multiplyMM(textMvp, 0, canvasOrtho, 0, textMatrix, 0)

        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glUseProgram(quadProgram)
        GLES30.glUniformMatrix4fv(uQuadMatrix, 1, false, textMvp, 0)
        GLES30.glUniform2f(uQuadSize, textW.toFloat(), textH.toFloat())
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, textTex)
        GLES30.glUniform1i(uQuadSampler, 0)
        drawUnitQuad()

        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        compositeDirty = true
    }

    // =====================================================================
    // Manga Studio: page frames, panels, speed lines, speech bubbles
    // =====================================================================

    /** Creates the dedicated Manga layer above the active one. */
    fun mangaBegin() {
        textBegin()
    }

    /** Draws a full-canvas manga bitmap (live preview) into the Manga layer. */
    fun mangaPreview(bitmap: Bitmap) {
        textUpdate(bitmap, canvasW * 0.5f, canvasH * 0.5f, 1f, 0f)
    }

    /** Bakes the Manga layer. */
    fun mangaApply() {
        textApply()
    }

    fun textApply() {
        compositeDirty = true
        notifyHistory()
    }

    /** Cancel: undo the "layer added" entry, which removes the text layer again. */
    fun textCancel() {
        undo()
        textLayerId = -1
    }

    // =====================================================================
    // Animation Assist: onion skinning + frame export
    // =====================================================================

    /**
     * Index of a layer among the animation frames (paint layers that are not pinned
     * as a static background / foreground), -1 when the layer is not a frame.
     */
    private fun frameIndexOf(layerId: Int): Int {
        if (layerId == pinnedBgId || layerId == pinnedFgId) return -1
        var index = 0
        for (i in 0 until layers.count) {
            val l = layers.get(i)
            if (l.isBackground) continue
            if (l.id == pinnedBgId || l.id == pinnedFgId) continue
            if (l.id == layerId) return index
            index++
        }
        return -1
    }

    private fun activeFrameIndex(): Int = frameIndexOf(layers.activeLayerId)

    /**
     * Animation Assist composite rule: draw ONLY the background, the pinned background,
     * the active (or playing) frame and the pinned foreground — every other frame is
     * hidden (onion skins are drawn separately when paused).
     */
    fun setAnimationPreview(enabled: Boolean) {
        if (animationPreview != enabled) {
            animationPreview = enabled
            compositeDirty = true
        }
    }

    /**
     * Keyframe motion tweening for one layer: translation in canvas pixels, scale,
     * rotation in degrees and opacity. The layer is sampled through the inverse
     * transform in the blend shader, so playback never redraws a frame.
     */
    fun setKeyframeTransform(
        layerId: Int,
        txPx: Float,
        tyPx: Float,
        scale: Float,
        rotationDeg: Float,
        opacity: Float
    ) {
        keyframeLayerId = layerId
        val sc = scale.coerceAtLeast(0.01f)
        val rad = Math.toRadians(rotationDeg.toDouble())
        val c = kotlin.math.cos(rad).toFloat()
        val sn = kotlin.math.sin(rad).toFloat()
        val tx = txPx / canvasW
        val ty = tyPx / canvasH
        keyframeUv[0] = c / sc
        keyframeUv[1] = sn / sc
        keyframeUv[2] = -(c * tx + sn * ty) / sc
        keyframeUv[3] = -sn / sc
        keyframeUv[4] = c / sc
        keyframeUv[5] = (sn * tx - c * ty) / sc
        keyframeOpacity = opacity.coerceIn(0f, 1f)
        compositeDirty = true
    }

    fun clearKeyframeTransform() {
        if (keyframeLayerId != -1) {
            keyframeLayerId = -1
            compositeDirty = true
        }
    }

    /** Merges the active layer into the paint layer directly below it. */
    fun mergeDown() {
        val layer = layers.activeLayer ?: return
        if (layer.isBackground) return
        val index = layers.indexOf(layer.id)
        if (index <= 1) return
        val below = layers.get(index - 1)
        if (below.isBackground) return
        drawPendingDabs()
        undoManager?.pushPixels(below.id)
        notifyHistory()

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, below.fbo)
        GLES30.glViewport(0, 0, canvasW, canvasH)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glUseProgram(quadProgram)
        GLES30.glUniformMatrix4fv(uQuadMatrix, 1, false, unitToNdc, 0)
        GLES30.glUniform2f(uQuadSize, 1f, 1f)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, layer.texture)
        GLES30.glUniform1i(uQuadSampler, 0)
        drawUnitQuad()
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)

        layers.removeLayer(layer.id)
        layers.setActive(below.id)
        compositeDirty = true
        notifyLayers()
        notifyHistory()
    }

    /** Layer groups (folders). */
    fun setLayerGroup(layerId: Int, groupId: Int) {
        if (layers.setGroup(layerId, groupId)) {
            compositeDirty = true
            notifyLayers()
        }
    }

    fun setGroupVisible(groupId: Int, visible: Boolean) {
        if (layers.setGroupVisible(groupId, visible)) {
            compositeDirty = true
            notifyLayers()
        }
    }

    /** Adds a non-destructive mask to one layer. */
    fun addLayerMask(layerId: Int) {
        if (layers.addMask(layerId)) {
            compositeDirty = true
            notifyLayers()
        }
    }

    fun removeLayerMask(layerId: Int) {
        if (layers.removeMask(layerId)) {
            if (maskEditLayerId == layerId) maskEditLayerId = -1
            compositeDirty = true
            notifyLayers()
        }
    }

    /** Routes brush strokes into the layer's mask FBO (grayscale) while active. */
    fun setMaskEditLayer(layerId: Int) {
        maskEditLayerId = layerId
    }

    val isEditingMask: Boolean get() = maskEditLayerId != -1

    /** Pinned static background / foreground frames + the Blend Primary Frame option. */
    fun setAnimationPins(backgroundId: Int, foregroundId: Int, blend: Boolean) {
        val changed = pinnedBgId != backgroundId || pinnedFgId != foregroundId ||
            blendPrimary != blend
        pinnedBgId = backgroundId
        pinnedFgId = foregroundId
        blendPrimary = blend
        if (changed) compositeDirty = true
    }

    /** Enables / configures onion skinning (disabled during playback). */
    fun setOnionSkin(enabled: Boolean, frames: Int, opacity: Float) {
        val changed = onionEnabled != enabled || onionFrames != frames.coerceIn(0, 3) ||
            onionOpacity != opacity.coerceIn(0f, 1f)
        onionEnabled = enabled
        onionFrames = frames.coerceIn(0, 3)
        onionOpacity = opacity.coerceIn(0f, 1f)
        if (changed) compositeDirty = true
    }

    /** Draws one tinted, semi-transparent frame over the composite destination. */
    private fun drawOnionLayer(dstFbo: Int, texture: Int, tint: Int, alpha: Float) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, dstFbo)
        GLES30.glViewport(0, 0, canvasW, canvasH)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glUseProgram(onionProgram)
        GLES30.glUniformMatrix4fv(uOnionMatrix, 1, false, unitToNdc, 0)
        GLES30.glUniform2f(uOnionSize, 1f, 1f)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glUniform1i(uOnionSrc, 0)
        GLES30.glUniform3f(
            uOnionTint,
            Color.red(tint) / 255f,
            Color.green(tint) / 255f,
            Color.blue(tint) / 255f
        )
        GLES30.glUniform1f(uOnionAlpha, alpha.coerceIn(0f, 1f))
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quadVbo)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, 0)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 6)
    }

    private fun ensureExportTarget(size: Int) {
        if (exportFbo != 0 && exportSize == size) return
        if (exportFbo != 0) {
            GLES30.glDeleteFramebuffers(1, intArrayOf(exportFbo), 0)
            GLES30.glDeleteTextures(1, intArrayOf(exportTex), 0)
        }
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        exportTex = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, exportTex)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, size, size, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glGenFramebuffers(1, ids, 0)
        exportFbo = ids[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, exportFbo)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
            GLES30.GL_TEXTURE_2D, exportTex, 0
        )
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        exportSize = size
    }

    /** Renders one animation frame (over the background) at [size] and reads it back. */
    fun renderFrameForExport(layerId: Int, size: Int, callback: (Bitmap) -> Unit) {
        val layer = layers.findById(layerId)
        if (layer == null || layer.isBackground || quadProgram == 0) {
            callback(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888))
            return
        }
        ensureExportTarget(size)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, exportFbo)
        GLES30.glViewport(0, 0, size, size)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        val bg = layers.findById(LayerManager.BACKGROUND_ID)
        if (bg != null && bg.isVisible) {
            val c = bg.color
            GLES30.glClearColor(
                Color.red(c) / 255f, Color.green(c) / 255f, Color.blue(c) / 255f, 1f
            )
        } else {
            GLES30.glClearColor(0f, 0f, 0f, 0f)
        }
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glUseProgram(quadProgram)
        if (camTrackActive) {
            // uv (0..1) -> canvas pixels -> camera track -> NDC, baked into the export.
            buildCameraTrackMatrix()
            Matrix.setIdentityM(camTrackScale, 0)
            Matrix.scaleM(camTrackScale, 0, canvasW.toFloat(), canvasH.toFloat(), 1f)
            Matrix.multiplyMM(camTrackMvp, 0, camTrackMatrix, 0, camTrackScale, 0)
            Matrix.multiplyMM(camTrackMvp, 0, canvasOrtho, 0, camTrackMvp, 0)
            GLES30.glUniformMatrix4fv(uQuadMatrix, 1, false, camTrackMvp, 0)
        } else {
            GLES30.glUniformMatrix4fv(uQuadMatrix, 1, false, unitToNdc, 0)
        }
        GLES30.glUniform2f(uQuadSize, 1f, 1f)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glUniform1i(uQuadSampler, 0)

        // Pinned static background first, then the frame, then the pinned foreground.
        val bgPin = layers.findById(pinnedBgId)
        if (bgPin != null && !bgPin.isBackground && bgPin.id != layerId) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, bgPin.texture)
            drawUnitQuad()
        }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, layer.texture)
        drawUnitQuad()
        val fgPin = layers.findById(pinnedFgId)
        if (fgPin != null && !fgPin.isBackground && fgPin.id != layerId) {
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, fgPin.texture)
            drawUnitQuad()
        }

        val n = size * size
        val buf = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder())
        GLES30.glReadPixels(0, 0, size, size, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glDisable(GLES30.GL_BLEND)

        val pixels = IntArray(n)
        buf.rewind()
        buf.asIntBuffer().get(pixels)
        for (i in 0 until n) {
            val c = pixels[i]
            pixels[i] = (c and 0xFF00FF00.toInt()) or
                ((c and 0x00FF0000) ushr 16) or
                ((c and 0x000000FF) shl 16)
        }
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        bmp.setPixels(pixels, 0, size, 0, 0, size, size)
        callback(bmp)
    }

    // =====================================================================
    // Colour grading filters: curves LUT, gradient map, chromatic, halftone
    // =====================================================================

    /** Uploads the 256-entry RGBA tone-curve LUT (256x1 GL_RGBA8). */
    fun setCurveLut(bytes: ByteArray) {
        if (bytes.size < 256 * 4) return
        if (curveLutTex == 0) {
            val ids = IntArray(1)
            GLES30.glGenTextures(1, ids, 0)
            curveLutTex = ids[0]
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, curveLutTex)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        }
        val buf = ByteBuffer.allocateDirect(256 * 4).order(ByteOrder.nativeOrder())
        buf.put(bytes, 0, 256 * 4)
        buf.position(0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, curveLutTex)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, 256, 1, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf
        )
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        compositeDirty = true
    }

    /** 3-stop palette for the gradient map filter. */
    fun setGradientPalette(c0: Int, c1: Int, c2: Int) {
        gradC0 = floatArrayOf(Color.red(c0) / 255f, Color.green(c0) / 255f, Color.blue(c0) / 255f)
        gradC1 = floatArrayOf(Color.red(c1) / 255f, Color.green(c1) / 255f, Color.blue(c1) / 255f)
        gradC2 = floatArrayOf(Color.red(c2) / 255f, Color.green(c2) / 255f, Color.blue(c2) / 255f)
        compositeDirty = true
    }

    /** Curves preview (kind 5): the source through the 256x1 LUT. */
    private fun renderCurves(targetFbo: Int, @Suppress("UNUSED_PARAMETER") params: FloatArray) {
        if (curvesProgram == 0 || curveLutTex == 0) {
            blitTexture(adjSourceTex, targetFbo)
            return
        }
        beginFullscreen(curvesProgram, uCurvesMatrix, uCurvesSize, targetFbo)
        bindTex(0, adjSourceTex)
        GLES30.glUniform1i(uCurvesSrc, 0)
        bindTex(1, curveLutTex)
        GLES30.glUniform1i(uCurvesLut, 1)
        drawUnitQuad()
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    /** Gradient map preview (kind 6). */
    private fun renderGradientMap(targetFbo: Int, params: FloatArray) {
        if (gradientProgram == 0) {
            blitTexture(adjSourceTex, targetFbo)
            return
        }
        beginFullscreen(gradientProgram, uGradMatrix, uGradSize, targetFbo)
        bindTex(0, adjSourceTex)
        GLES30.glUniform1i(uGradSrc, 0)
        GLES30.glUniform3f(uGradC0, gradC0[0], gradC0[1], gradC0[2])
        GLES30.glUniform3f(uGradC1, gradC1[0], gradC1[1], gradC1[2])
        GLES30.glUniform3f(uGradC2, gradC2[0], gradC2[1], gradC2[2])
        GLES30.glUniform1f(uGradIntensity, params[11].coerceIn(0f, 1f))
        drawUnitQuad()
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    /** Chromatic aberration preview (kind 7). */
    private fun renderChromatic(targetFbo: Int, params: FloatArray) {
        if (chromaticProgram == 0) {
            blitTexture(adjSourceTex, targetFbo)
            return
        }
        beginFullscreen(chromaticProgram, uChromaMatrix, uChromaSize, targetFbo)
        bindTex(0, adjSourceTex)
        GLES30.glUniform1i(uChromaSrc, 0)
        GLES30.glUniform1f(uChromaDisplace, params[12].coerceIn(0f, 1f))
        GLES30.glUniform1f(uChromaFalloff, params[13].coerceIn(0f, 1f))
        drawUnitQuad()
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    /** Comic halftone preview (kind 8). */
    private fun renderHalftone(targetFbo: Int, params: FloatArray) {
        if (halftoneProgram == 0) {
            blitTexture(adjSourceTex, targetFbo)
            return
        }
        beginFullscreen(halftoneProgram, uHalfMatrix, uHalfSize, targetFbo)
        bindTex(0, adjSourceTex)
        GLES30.glUniform1i(uHalfSrc, 0)
        GLES30.glUniform1f(uHalfDotSize, params[14].coerceIn(0f, 1f))
        GLES30.glUniform1f(uHalfContrast, params[15].coerceIn(0f, 1f))
        drawUnitQuad()
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    // =====================================================================
    // Screen rendering
    // =====================================================================

    private fun drawToScreen() {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, camera.viewportWidth, camera.viewportHeight)
        GLES30.glDisable(GLES30.GL_BLEND)
        // Deep matte charcoal workspace (#121214).
        GLES30.glClearColor(0.0706f, 0.0706f, 0.0784f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

        camera.buildViewMatrix(viewMatrix)
        if (camTrackActive) {
            buildCameraTrackMatrix()
            Matrix.multiplyMM(viewMatrix, 0, viewMatrix, 0, camTrackMatrix, 0)
        }

        // Soft drop shadow around the canvas, so the artwork floats above the workspace.
        if (shadowProgram != 0) {
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFuncSeparate(
                GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA,
                GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA
            )
            Matrix.translateM(shadowMatrix, 0, viewMatrix, 0, -SHADOW_MARGIN, -SHADOW_MARGIN, 0f)
            GLES30.glUseProgram(shadowProgram)
            GLES30.glUniformMatrix4fv(uShadowMatrix, 1, false, shadowMatrix, 0)
            GLES30.glUniform2f(
                uShadowSize,
                canvasW + 2f * SHADOW_MARGIN,
                canvasH + 2f * SHADOW_MARGIN
            )
            GLES30.glUniform2f(uShadowCanvas, canvasW.toFloat(), canvasH.toFloat())
            GLES30.glUniform1f(uShadowMargin, SHADOW_MARGIN)
            drawUnitQuad()
            GLES30.glDisable(GLES30.GL_BLEND)
        }

        // Checkerboard behind the (transparent) canvas.
        if (checkerProgram != 0) {
            GLES30.glUseProgram(checkerProgram)
            GLES30.glUniformMatrix4fv(uCheckerMatrix, 1, false, viewMatrix, 0)
            GLES30.glUniform2f(uCheckerSize, canvasW.toFloat(), canvasH.toFloat())
            GLES30.glUniform1f(uCheckerCells, CHECKER_CELLS)
            drawUnitQuad()
        }

        // The composited stack, premultiplied source-over.
        if (quadProgram != 0 && compositeTex != 0) {
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFuncSeparate(
                GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA,
                GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA
            )
            GLES30.glUseProgram(quadProgram)
            GLES30.glUniformMatrix4fv(uQuadMatrix, 1, false, viewMatrix, 0)
            GLES30.glUniform2f(uQuadSize, canvasW.toFloat(), canvasH.toFloat())
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, compositeTex)
            GLES30.glUniform1i(uQuadSampler, 0)
            drawUnitQuad()
            GLES30.glDisable(GLES30.GL_BLEND)
        }

        drawGuideLines()
    }

    /** Thin translucent cyan symmetry guides, drawn over the viewport only. */
    private fun drawGuideLines() {
        if (lineProgram == 0 || guideVertexCount == 0 || lineVbo == 0) return

        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFuncSeparate(
            GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA,
            GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA
        )
        GLES30.glUseProgram(lineProgram)
        GLES30.glUniformMatrix4fv(uLineMatrix, 1, false, viewMatrix, 0)
        // #8038BDF8, premultiplied.
        GLES30.glUniform4f(uLineColor, 0.110f, 0.371f, 0.486f, 0.502f)
        GLES30.glLineWidth(2f)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, lineVbo)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribDivisor(0, 0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, 0)
        GLES30.glDrawArrays(GLES30.GL_LINES, 0, guideVertexCount / 2)
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    /** Copies [texture] into the FBO [targetFbo] at canvas size (used by Duplicate). */
    private fun blitTexture(texture: Int, targetFbo: Int) {
        if (quadProgram == 0) return
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, targetFbo)
        GLES30.glViewport(0, 0, canvasW, canvasH)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glUseProgram(quadProgram)
        GLES30.glUniformMatrix4fv(uQuadMatrix, 1, false, unitToNdc, 0)
        GLES30.glUniform2f(uQuadSize, 1f, 1f)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glUniform1i(uQuadSampler, 0)
        drawUnitQuad()
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    /** Draws the [0,1]^2 unit quad with whatever program is bound (attribute 0). */
    private fun drawUnitQuad() {
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quadVbo)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribDivisor(0, 0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, 0)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 6)
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }
}
