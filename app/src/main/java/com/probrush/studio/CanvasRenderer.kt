package com.probrush.studio

import android.graphics.Color
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * OpenGL ES 3.0 painter.
 *
 *  - The artwork lives in a 2048x2048 RGBA texture attached to an FBO (the "canvas").
 *  - A stroke is a batch of brush dabs rendered with `glDrawArraysInstanced`: one quad,
 *    one instance per dab, each instance carrying its own centre, radius, rotation,
 *    alpha and grain seed.
 *  - Every fragment is premultiplied, so the blend is (ONE, ONE_MINUS_SRC_ALPHA) and
 *    the eraser is (ZERO, ONE_MINUS_SRC_ALPHA).
 *  - The canvas is shown on screen by drawing a quad through the 2D camera matrix.
 */
class CanvasRenderer(
    private val camera: Camera2D,
    private val brush: BrushSettings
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

        // ---- instanced brush ------------------------------------------------
        private const val BRUSH_VERTEX_SHADER = """#version 300 es
layout(location = 0) in vec2 aQuad;
layout(location = 1) in vec2 aPos;
layout(location = 2) in float aRadius;
layout(location = 3) in float aRot;
layout(location = 4) in float aAlpha;
layout(location = 5) in float aSeed;

uniform mat4 uViewProj;

out vec2 vLocal;
out float vAlpha;
out float vSeed;

void main() {
    float c = cos(aRot);
    float s = sin(aRot);
    vec2 r = vec2(aQuad.x * c - aQuad.y * s, aQuad.x * s + aQuad.y * c);
    vec2 pos = aPos + r * aRadius;
    gl_Position = uViewProj * vec4(pos, 0.0, 1.0);
    vLocal = aQuad;
    vAlpha = aAlpha;
    vSeed = aSeed;
}
"""

        private const val BRUSH_FRAGMENT_SHADER = """#version 300 es
precision mediump float;

in vec2 vLocal;
in float vAlpha;
in float vSeed;

uniform sampler2D uBrushTex;
uniform vec3 uColor;
uniform float uGrain;

out vec4 fragColor;

void main() {
    vec2 uv = vLocal * 0.5 + 0.5;
    float falloff = texture(uBrushTex, uv).r;
    vec2 guv = fract(uv + vec2(vSeed * 0.731, vSeed * 0.317));
    float grain = texture(uBrushTex, guv).g;
    float mask = falloff * mix(1.0, 0.55 + 0.9 * grain, uGrain);
    float a = clamp(mask * vAlpha, 0.0, 1.0);
    fragColor = vec4(uColor * a, a);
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

        // ---- procedural brush texture generator ------------------------------
        private const val BRUSH_TEX_FRAGMENT_SHADER = """#version 300 es
precision mediump float;
in vec2 vUv;
out vec4 fragColor;

float hash21(vec2 p) {
    p = fract(p * vec2(123.34, 456.21));
    p += dot(p, p + 45.32);
    return fract(p.x * p.y);
}

void main() {
    vec2 p = vUv * 2.0 - 1.0;
    float r = length(p);

    // Soft airbrush: full core that fades out smoothly to a clean zero at the rim.
    float fall = clamp(1.0 - r, 0.0, 1.0);
    fall = pow(fall, 1.8) * (1.0 - smoothstep(0.86, 1.0, r));

    // Subtle grain: two octaves of per-texel white noise.
    float g1 = hash21(floor(vUv * 256.0));
    float g2 = hash21(floor(vUv * 64.0) + 17.0);
    float grain = mix(g1, g2, 0.45);

    fragColor = vec4(fall, grain, 0.0, 1.0);
}
"""
    }

    /** Called on the GL thread whenever undo/redo availability may have changed. */
    var onHistoryChanged: ((Boolean, Boolean) -> Unit)? = null

    // ---- GL objects -----------------------------------------------------------
    private var canvasFbo = 0
    private var canvasTex = 0

    private var brushProgram = 0
    private var quadProgram = 0
    private var checkerProgram = 0
    private var brushTexProgram = 0

    private var uBrushViewProj = -1
    private var uBrushColor = -1
    private var uBrushGrain = -1
    private var uBrushSampler = -1

    private var uQuadMatrix = -1
    private var uQuadSize = -1
    private var uQuadSampler = -1

    private var uCheckerMatrix = -1
    private var uCheckerSize = -1
    private var uCheckerCells = -1

    private var uGenMatrix = -1
    private var uGenSize = -1

    private var quadVbo = 0        // unit quad, [0,1]^2
    private var brushQuadVbo = 0   // dab quad, [-1,1]^2
    private var instanceVbo = 0    // dab instances

    private var brushTex = 0

    private var undoManager: UndoManager? = null

    private var strokeEraser = false

    // ---- dab queue (GL thread only) -------------------------------------------
    private var pending = FloatArray(STRIDE * 512)
    private var pendingCount = 0

    private val instanceScratch: FloatBuffer = ByteBuffer
        .allocateDirect(MAX_INSTANCES * STRIDE * 4)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()

    // ---- matrices ---------------------------------------------------------------
    /** Canvas pixels -> FBO NDC. y is flipped so that texture v grows with canvas y. */
    private val canvasOrtho = FloatArray(16)

    private val viewMatrix = FloatArray(16)

    /** [0,1]^2 -> NDC. */
    private val unitToNdc = FloatArray(16)

    init {
        canvasOrtho.fill(0f)
        canvasOrtho[0] = 2f / CANVAS_SIZE
        canvasOrtho[5] = 2f / CANVAS_SIZE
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
        generateBrushTexture()
        createCanvas()

        undoManager = UndoManager(CANVAS_SIZE, CANVAS_SIZE)
        pendingCount = 0
        notifyHistory()
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        camera.viewportWidth = width
        camera.viewportHeight = height
        GLES30.glViewport(0, 0, width, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        if (canvasFbo == 0 || canvasTex == 0) return
        drawPendingDabs()
        drawToScreen()
    }

    // =====================================================================
    // Commands (all called on the GL thread, via queueEvent)
    // =====================================================================

    /** Starts a stroke: flush what is queued, snapshot the canvas for undo, latch the eraser. */
    fun beginStroke() {
        drawPendingDabs()
        undoManager?.pushUndoSnapshot(canvasFbo)
        strokeEraser = brush.eraser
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

    fun undo() {
        drawPendingDabs()
        undoManager?.undo(canvasFbo)
        notifyHistory()
    }

    fun redo() {
        drawPendingDabs()
        undoManager?.redo(canvasFbo)
        notifyHistory()
    }

    fun clearCanvas() {
        drawPendingDabs()
        undoManager?.pushUndoSnapshot(canvasFbo)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, canvasFbo)
        GLES30.glViewport(0, 0, CANVAS_SIZE, CANVAS_SIZE)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glClearColor(0f, 0f, 0f, 0f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        notifyHistory()
    }

    /** Deletes every GL object this renderer owns. */
    fun releaseGl() {
        val mgr = undoManager
        if (mgr != null) {
            mgr.release()
            undoManager = null
        }
        for (p in intArrayOf(brushProgram, quadProgram, checkerProgram, brushTexProgram)) {
            if (p != 0) GLES30.glDeleteProgram(p)
        }
        brushProgram = 0
        quadProgram = 0
        checkerProgram = 0
        brushTexProgram = 0

        val buffers = intArrayOf(quadVbo, brushQuadVbo, instanceVbo)
        for (b in buffers) {
            if (b != 0) GLES30.glDeleteBuffers(1, intArrayOf(b), 0)
        }
        quadVbo = 0
        brushQuadVbo = 0
        instanceVbo = 0

        if (brushTex != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(brushTex), 0)
            brushTex = 0
        }
        if (canvasTex != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(canvasTex), 0)
            canvasTex = 0
        }
        if (canvasFbo != 0) {
            GLES30.glDeleteFramebuffers(1, intArrayOf(canvasFbo), 0)
            canvasFbo = 0
        }
        pendingCount = 0
    }

    private fun notifyHistory() {
        val mgr = undoManager
        onHistoryChanged?.invoke(mgr?.canUndo ?: false, mgr?.canRedo ?: false)
    }

    // =====================================================================
    // Setup
    // =====================================================================

    private fun buildPrograms() {
        brushProgram = linkProgram(BRUSH_VERTEX_SHADER, BRUSH_FRAGMENT_SHADER)
        quadProgram = linkProgram(QUAD_VERTEX_SHADER, QUAD_FRAGMENT_SHADER)
        checkerProgram = linkProgram(QUAD_VERTEX_SHADER, CHECKER_FRAGMENT_SHADER)
        brushTexProgram = linkProgram(QUAD_VERTEX_SHADER, BRUSH_TEX_FRAGMENT_SHADER)

        if (brushProgram != 0) {
            uBrushViewProj = GLES30.glGetUniformLocation(brushProgram, "uViewProj")
            uBrushColor = GLES30.glGetUniformLocation(brushProgram, "uColor")
            uBrushGrain = GLES30.glGetUniformLocation(brushProgram, "uGrain")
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
        if (brushTexProgram != 0) {
            uGenMatrix = GLES30.glGetUniformLocation(brushTexProgram, "uMatrix")
            uGenSize = GLES30.glGetUniformLocation(brushTexProgram, "uSize")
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

    /**
     * Draws the procedural brush stamp into a 256x256 texture:
     *  R = soft airbrush falloff, G = subtle grain.
     */
    private fun generateBrushTexture() {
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

        val fboIds = IntArray(1)
        GLES30.glGenFramebuffers(1, fboIds, 0)
        val genFbo = fboIds[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, genFbo)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
            GLES30.GL_TEXTURE_2D, brushTex, 0
        )

        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        if (status == GLES30.GL_FRAMEBUFFER_COMPLETE && brushTexProgram != 0) {
            GLES30.glViewport(0, 0, BRUSH_TEX_SIZE, BRUSH_TEX_SIZE)
            GLES30.glDisable(GLES30.GL_BLEND)
            GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
            GLES30.glUseProgram(brushTexProgram)
            GLES30.glUniformMatrix4fv(uGenMatrix, 1, false, unitToNdc, 0)
            GLES30.glUniform2f(uGenSize, 1f, 1f)
            drawUnitQuad()
        } else {
            Log.e(TAG, "Brush texture FBO not complete: 0x" + Integer.toHexString(status))
        }

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glDeleteFramebuffers(1, fboIds, 0)
    }

    /** Creates the 2048x2048 canvas texture + FBO and clears it to transparent. */
    private fun createCanvas() {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        canvasTex = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, canvasTex)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, CANVAS_SIZE, CANVAS_SIZE, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        GLES30.glGenFramebuffers(1, ids, 0)
        canvasFbo = ids[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, canvasFbo)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
            GLES30.GL_TEXTURE_2D, canvasTex, 0
        )

        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        if (status != GLES30.GL_FRAMEBUFFER_COMPLETE) {
            Log.e(TAG, "Canvas FBO not complete: 0x" + Integer.toHexString(status))
        }

        GLES30.glViewport(0, 0, CANVAS_SIZE, CANVAS_SIZE)
        GLES30.glClearColor(0f, 0f, 0f, 0f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
    }

    // =====================================================================
    // Brush rendering (into the canvas FBO)
    // =====================================================================

    private fun drawPendingDabs() {
        if (pendingCount == 0) return
        if (brushProgram == 0 || canvasFbo == 0) {
            pendingCount = 0
            return
        }

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, canvasFbo)
        GLES30.glViewport(0, 0, CANVAS_SIZE, CANVAS_SIZE)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glEnable(GLES30.GL_BLEND)

        if (strokeEraser) {
            // Destination-out: dst = dst * (1 - src.a)
            GLES30.glBlendFuncSeparate(
                GLES30.GL_ZERO, GLES30.GL_ONE_MINUS_SRC_ALPHA,
                GLES30.GL_ZERO, GLES30.GL_ONE_MINUS_SRC_ALPHA
            )
        } else {
            // Premultiplied source-over: dst = src + dst * (1 - src.a)
            GLES30.glBlendFuncSeparate(
                GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA,
                GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA
            )
        }

        val color = brush.color
        GLES30.glUseProgram(brushProgram)
        GLES30.glUniformMatrix4fv(uBrushViewProj, 1, false, canvasOrtho, 0)
        GLES30.glUniform3f(
            uBrushColor,
            Color.red(color) / 255f,
            Color.green(color) / 255f,
            Color.blue(color) / 255f
        )
        GLES30.glUniform1f(uBrushGrain, brush.grain)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, brushTex)
        GLES30.glUniform1i(uBrushSampler, 0)

        // Quad vertex attribute.
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, brushQuadVbo)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribDivisor(0, 0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, 0)

        // Per-instance attributes (divisor 1).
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

        var offset = 0
        while (offset < pendingCount) {
            val n = Math.min(MAX_INSTANCES, pendingCount - offset)
            instanceScratch.clear()
            instanceScratch.put(pending, offset * STRIDE, n * STRIDE)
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

        for (i in 1..5) GLES30.glDisableVertexAttribArray(i)
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        pendingCount = 0
    }

    // =====================================================================
    // Screen rendering
    // =====================================================================

    private fun drawToScreen() {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, camera.viewportWidth, camera.viewportHeight)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glClearColor(0.05f, 0.05f, 0.06f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)

        camera.buildViewMatrix(viewMatrix)

        // Checkerboard behind the (transparent) canvas.
        if (checkerProgram != 0) {
            GLES30.glUseProgram(checkerProgram)
            GLES30.glUniformMatrix4fv(uCheckerMatrix, 1, false, viewMatrix, 0)
            GLES30.glUniform2f(uCheckerSize, CANVAS_SIZE.toFloat(), CANVAS_SIZE.toFloat())
            GLES30.glUniform1f(uCheckerCells, CHECKER_CELLS)
            drawUnitQuad()
        }

        // The canvas itself, premultiplied source-over.
        if (quadProgram != 0 && canvasTex != 0) {
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFuncSeparate(
                GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA,
                GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA
            )
            GLES30.glUseProgram(quadProgram)
            GLES30.glUniformMatrix4fv(uQuadMatrix, 1, false, viewMatrix, 0)
            GLES30.glUniform2f(uQuadSize, CANVAS_SIZE.toFloat(), CANVAS_SIZE.toFloat())
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, canvasTex)
            GLES30.glUniform1i(uQuadSampler, 0)
            drawUnitQuad()
            GLES30.glDisable(GLES30.GL_BLEND)
        }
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
