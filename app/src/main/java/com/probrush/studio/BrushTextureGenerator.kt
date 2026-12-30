package com.probrush.studio

import android.opengl.GLES30
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Generates the 256x256 procedural grayscale brush stamps on the GL thread.
 *
 * One fragment shader with a `uKind` switch produces the six brush textures:
 *  0 HB pencil (grainy graphite)   3 soft airbrush (gaussian)
 *  1 technical ink (hard circle)   4 watercolour (blotchy edge)
 *  2 chisel (angled ellipse)       5 charcoal (rough grain)
 *
 * Channel layout of every texture:  R = stamp mask, G = grain / noise, B = 0, A = 1.
 * The renderer samples R for the dab shape and G for the grain.
 */
class BrushTextureGenerator {

    companion object {
        private const val TAG = "BrushTexGen"

        private const val VERTEX_SHADER = """#version 300 es
layout(location = 0) in vec2 aPos;
uniform mat4 uMatrix;
uniform vec2 uSize;
out vec2 vUv;
void main() {
    vUv = aPos;
    gl_Position = uMatrix * vec4(aPos * uSize, 0.0, 1.0);
}
"""

        private const val FRAGMENT_SHADER = """#version 300 es
precision mediump float;
in vec2 vUv;
uniform int uKind;
uniform float uHardness;
out vec4 fragColor;

float hash21(vec2 p) {
    p = fract(p * vec2(123.34, 456.21));
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

float vnoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = hash21(i);
    float b = hash21(i + vec2(1.0, 0.0));
    float c = hash21(i + vec2(0.0, 1.0));
    float d = hash21(i + vec2(1.0, 1.0));
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

float fbm(vec2 p) {
    float v = 0.0;
    float amp = 0.5;
    for (int i = 0; i < 3; i++) {
        v += amp * vnoise(p);
        p *= 2.03;
        amp *= 0.5;
    }
    return v;
}

void main() {
    vec2 p = vUv * 2.0 - 1.0;
    float r = length(p);
    float fall = 0.0;
    float grain = 0.5;

    if (uKind == 0) {
        // HB pencil: grainy graphite, slightly soft edge.
        float h = mix(0.20, 0.80, uHardness);
        fall = 1.0 - smoothstep(h, 1.0, r);
        grain = 0.35 + 0.65 * vnoise(vUv * 70.0);
        fall *= 0.55 + 0.45 * grain;
    } else if (uKind == 1) {
        // Technical ink: hard-edged circle with a hair of anti-aliasing.
        float h = mix(0.75, 0.985, uHardness);
        fall = 1.0 - smoothstep(h, 1.0, r);
        grain = 0.9 + 0.1 * hash21(floor(vUv * 256.0));
    } else if (uKind == 2) {
        // Chisel: elongated ellipse (the dab rotation gives the 35 degree angle).
        vec2 q = vec2(p.x * 0.60, p.y);
        float d = length(q);
        fall = 1.0 - smoothstep(0.86, 1.0, d);
        fall *= 0.9 + 0.1 * vnoise(vUv * 30.0);
        grain = 0.92;
    } else if (uKind == 3) {
        // Soft airbrush: smooth gaussian falloff.
        fall = exp(-3.4 * r * r) * (1.0 - smoothstep(0.92, 1.0, r));
        grain = 0.5;
    } else if (uKind == 4) {
        // Watercolour: blotchy, organic edge.
        float n = fbm(vUv * 5.0 + 3.1);
        float edge = 0.78 + 0.20 * n;
        fall = 1.0 - smoothstep(edge * 0.70, edge, r);
        fall *= 0.72 + 0.28 * fbm(vUv * 12.0);
        grain = fbm(vUv * 26.0);
    } else {
        // Charcoal / pastel: rough high-frequency grain.
        float n1 = vnoise(vUv * 110.0);
        float n2 = vnoise(vUv * 36.0);
        fall = (1.0 - smoothstep(0.35, 1.0, r)) * (0.40 + 0.60 * n1) * (0.55 + 0.45 * n2);
        grain = n1;
    }

    fragColor = vec4(clamp(fall, 0.0, 1.0), clamp(grain, 0.0, 1.0), 0.0, 1.0);
}
"""
    }

    private var program = 0
    private var vbo = 0
    private var fbo = 0
    private var uKind = -1
    private var uHardness = -1
    private var uMatrix = -1
    private var uSize = -1
    private var ready = false

    private val toNdc = floatArrayOf(
        2f, 0f, 0f, 0f,
        0f, 2f, 0f, 0f,
        0f, 0f, 1f, 0f,
        -1f, -1f, 0f, 1f
    )

    private val unitQuad = floatArrayOf(
        0f, 0f, 1f, 0f, 0f, 1f,
        1f, 0f, 1f, 1f, 0f, 1f
    )

    private fun ensure() {
        if (ready) return
        ready = true

        val vs = compile(GLES30.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fs = compile(GLES30.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
        if (vs == 0 || fs == 0) {
            if (vs != 0) GLES30.glDeleteShader(vs)
            if (fs != 0) GLES30.glDeleteShader(fs)
            return
        }
        val p = GLES30.glCreateProgram()
        GLES30.glAttachShader(p, vs)
        GLES30.glAttachShader(p, fs)
        GLES30.glLinkProgram(p)
        val status = IntArray(1)
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, status, 0)
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        if (status[0] == 0) {
            Log.e(TAG, "Program link failed: " + GLES30.glGetProgramInfoLog(p))
            GLES30.glDeleteProgram(p)
            return
        }
        program = p
        uKind = GLES30.glGetUniformLocation(program, "uKind")
        uHardness = GLES30.glGetUniformLocation(program, "uHardness")
        uMatrix = GLES30.glGetUniformLocation(program, "uMatrix")
        uSize = GLES30.glGetUniformLocation(program, "uSize")

        val ids = IntArray(1)
        GLES30.glGenBuffers(1, ids, 0)
        vbo = ids[0]
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        val buffer = ByteBuffer.allocateDirect(unitQuad.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
        buffer.put(unitQuad)
        buffer.flip()
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, unitQuad.size * 4, buffer, GLES30.GL_STATIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)

        GLES30.glGenFramebuffers(1, ids, 0)
        fbo = ids[0]
    }

    private fun compile(type: Int, source: String): Int {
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

    /** Renders the stamp for [kind] into [texture] (a [size] x [size] RGBA8 texture). */
    fun generate(texture: Int, size: Int, kind: Int, hardness: Float) {
        ensure()
        if (program == 0 || fbo == 0) return

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
            GLES30.GL_TEXTURE_2D, texture, 0
        )
        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        if (status != GLES30.GL_FRAMEBUFFER_COMPLETE) {
            Log.e(TAG, "Brush texture FBO not complete: 0x" + Integer.toHexString(status))
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            return
        }

        GLES30.glViewport(0, 0, size, size)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glUseProgram(program)
        GLES30.glUniformMatrix4fv(uMatrix, 1, false, toNdc, 0)
        GLES30.glUniform2f(uSize, 1f, 1f)
        GLES30.glUniform1i(uKind, kind)
        GLES30.glUniform1f(uHardness, hardness)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribDivisor(0, 0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, 0)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 6)
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    fun release() {
        if (program != 0) {
            GLES30.glDeleteProgram(program)
            program = 0
        }
        if (vbo != 0) {
            GLES30.glDeleteBuffers(1, intArrayOf(vbo), 0)
            vbo = 0
        }
        if (fbo != 0) {
            GLES30.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
            fbo = 0
        }
        ready = false
    }
}
