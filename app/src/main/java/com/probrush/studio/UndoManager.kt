package com.probrush.studio

import android.opengl.GLES30
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Snapshot based undo / redo for the GPU canvas.
 *
 * Every snapshot is a GPU texture the size of the canvas. Capturing copies the canvas
 * framebuffer into a snapshot texture with `glCopyTexSubImage2D` (a pure GPU copy, no
 * CPU readback), and restoring blits that texture back into the canvas FBO with a
 * full-screen quad. All methods must be called on the GL thread.
 *
 * Memory: one snapshot is `width * height * 4` bytes (16 MB at 2048x2048), so the total
 * number of live snapshots across both stacks is capped by [maxSnapshots].
 */
class UndoManager(
    private val width: Int,
    private val height: Int,
    private val maxSnapshots: Int = 6
) {

    companion object {
        private const val TAG = "UndoManager"

        private const val VERTEX_SHADER = """#version 300 es
layout(location = 0) in vec2 aPos;
uniform mat4 uMatrix;
out vec2 vUv;
void main() {
    vUv = aPos;
    gl_Position = uMatrix * vec4(aPos, 0.0, 1.0);
}
"""

        private const val FRAGMENT_SHADER = """#version 300 es
precision mediump float;
in vec2 vUv;
uniform sampler2D uTexture;
out vec4 fragColor;
void main() {
    fragColor = texture(uTexture, vUv);
}
"""
    }

    private val undoStack = ArrayDeque<Int>()
    private val redoStack = ArrayDeque<Int>()

    private var program = 0
    private var quadVbo = 0
    private var uMatrix = -1
    private var uTexture = -1
    private var ready = false

    /** [0,1]^2 quad: two triangles, attribute 0. */
    private val unitQuad = floatArrayOf(
        0f, 0f, 1f, 0f, 0f, 1f,
        1f, 0f, 1f, 1f, 0f, 1f
    )

    /** [0,1]^2 -> NDC [-1,1]^2 (column major). */
    private val toNdc = floatArrayOf(
        2f, 0f, 0f, 0f,
        0f, 2f, 0f, 0f,
        0f, 0f, 1f, 0f,
        -1f, -1f, 0f, 1f
    )

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    // ---------------------------------------------------------------- public

    /** Saves the current canvas so the next edit can be undone. Clears the redo stack. */
    fun pushUndoSnapshot(canvasFbo: Int) {
        ensureInit()
        while (redoStack.isNotEmpty()) deleteTexture(redoStack.removeLast())
        undoStack.addLast(capture(canvasFbo))
        trim()
    }

    /** Restores the previous snapshot. Returns false when there is nothing to undo. */
    fun undo(canvasFbo: Int): Boolean {
        if (undoStack.isEmpty()) return false
        ensureInit()
        val snapshot = undoStack.removeLast()
        redoStack.addLast(capture(canvasFbo))
        restore(canvasFbo, snapshot)
        deleteTexture(snapshot)
        trim()
        return true
    }

    /** Re-applies the last undone snapshot. Returns false when there is nothing to redo. */
    fun redo(canvasFbo: Int): Boolean {
        if (redoStack.isEmpty()) return false
        ensureInit()
        val snapshot = redoStack.removeLast()
        undoStack.addLast(capture(canvasFbo))
        restore(canvasFbo, snapshot)
        deleteTexture(snapshot)
        trim()
        return true
    }

    /** Deletes every snapshot texture and the copy program. */
    fun release() {
        while (undoStack.isNotEmpty()) deleteTexture(undoStack.removeLast())
        while (redoStack.isNotEmpty()) deleteTexture(redoStack.removeLast())
        if (program != 0) {
            GLES30.glDeleteProgram(program)
            program = 0
        }
        if (quadVbo != 0) {
            GLES30.glDeleteBuffers(1, intArrayOf(quadVbo), 0)
            quadVbo = 0
        }
        ready = false
    }

    // ---------------------------------------------------------------- internals

    private fun ensureInit() {
        if (ready) return
        ready = true

        program = buildProgram()
        if (program == 0) {
            Log.e(TAG, "Copy shader could not be built; undo/redo will not draw.")
            return
        }
        uMatrix = GLES30.glGetUniformLocation(program, "uMatrix")
        uTexture = GLES30.glGetUniformLocation(program, "uTexture")

        val ids = IntArray(1)
        GLES30.glGenBuffers(1, ids, 0)
        quadVbo = ids[0]
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quadVbo)
        val buffer = ByteBuffer.allocateDirect(unitQuad.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
        buffer.put(unitQuad)
        buffer.flip()
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, unitQuad.size * 4, buffer, GLES30.GL_STATIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    private fun buildProgram(): Int {
        val vs = compileShader(GLES30.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
        if (vs == 0 || fs == 0) {
            if (vs != 0) GLES30.glDeleteShader(vs)
            if (fs != 0) GLES30.glDeleteShader(fs)
            return 0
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
            return 0
        }
        return p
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

    /** Allocates an empty snapshot texture of canvas size. */
    private fun createTexture(): Int {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ids[0])
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, width, height, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        return ids[0]
    }

    private fun deleteTexture(texture: Int) {
        GLES30.glDeleteTextures(1, intArrayOf(texture), 0)
    }

    /** GPU copy of the canvas framebuffer into a new snapshot texture. */
    private fun capture(canvasFbo: Int): Int {
        val texture = createTexture()
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, canvasFbo)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glCopyTexSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, 0, 0, width, height)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        return texture
    }

    /** Blits a snapshot texture back over the canvas framebuffer. */
    private fun restore(canvasFbo: Int, snapshot: Int) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, canvasFbo)
        GLES30.glViewport(0, 0, width, height)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)

        if (program != 0 && quadVbo != 0) {
            GLES30.glUseProgram(program)
            GLES30.glUniformMatrix4fv(uMatrix, 1, false, toNdc, 0)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, snapshot)
            GLES30.glUniform1i(uTexture, 0)

            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quadVbo)
            GLES30.glEnableVertexAttribArray(0)
            GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, 0)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 6)
            GLES30.glDisableVertexAttribArray(0)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        }

        GLES30.glEnable(GLES30.GL_BLEND)
    }

    /** Keeps the total number of live snapshot textures at or below [maxSnapshots]. */
    private fun trim() {
        while (undoStack.size + redoStack.size > maxSnapshots) {
            if (undoStack.size >= redoStack.size) {
                deleteTexture(undoStack.removeFirst())
            } else {
                deleteTexture(redoStack.removeFirst())
            }
        }
    }
}
