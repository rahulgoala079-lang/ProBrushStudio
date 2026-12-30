package com.probrush.studio

import android.opengl.GLES30
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Layer-aware undo / redo history.
 *
 * Every history entry is one of three kinds:
 *  - [KIND_PIXELS]  a stroke or a clear on one layer: the entry owns a snapshot texture
 *                   of that layer taken before the change.
 *  - [KIND_ADDED]   a layer was added; undo removes it (its pixels are kept in a
 *                   snapshot so redo can bring it back).
 *  - [KIND_DELETED] a layer was deleted; the entry owns the snapshot of its pixels plus
 *                   its metadata, so undo can recreate it exactly.
 *
 * Snapshots are GPU textures the size of the canvas (captured with
 * `glCopyTexSubImage2D`, no CPU readback), restored with a full-screen blit.
 * The total number of live snapshot textures across both stacks is capped by
 * [maxSnapshots]; the oldest entries are dropped first.
 *
 * All methods must be called on the GL thread.
 */
class UndoManager(
    private val layers: LayerManager,
    private val width: Int,
    private val height: Int,
    private val maxSnapshots: Int = 8
) {

    companion object {
        private const val TAG = "UndoManager"

        private const val KIND_PIXELS = 0
        private const val KIND_ADDED = 1
        private const val KIND_DELETED = 2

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

    /** One undoable action. */
    private class Entry(
        var kind: Int,
        var layerId: Int,
        var snapshot: Int,
        var index: Int = 0,
        var name: String = "",
        var opacity: Float = 1f,
        var blend: BlendMode = BlendMode.NORMAL,
        var visible: Boolean = true,
        var alphaLock: Boolean = false,
        var clipped: Boolean = false
    )

    private val undoStack = ArrayDeque<Entry>()
    private val redoStack = ArrayDeque<Entry>()

    private var program = 0
    private var quadVbo = 0
    private var uMatrix = -1
    private var uTexture = -1
    private var ready = false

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

    /** Records that [layerId] is about to change (stroke or clear): snapshots it now. */
    fun pushPixels(layerId: Int) {
        val layer = layers.findById(layerId) ?: return
        if (layer.isBackground) return
        ensureInit()
        clearRedo()
        undoStack.addLast(Entry(KIND_PIXELS, layerId, capture(layer.fbo)))
        trim()
    }

    /** Records that a layer was just created at [index]. */
    fun pushLayerAdded(layerId: Int, index: Int) {
        clearRedo()
        undoStack.addLast(Entry(KIND_ADDED, layerId, 0, index))
        trim()
    }

    /** Records that [layerId] is about to be deleted: snapshots its pixels and metadata. */
    fun pushLayerDeleted(layerId: Int, index: Int) {
        val layer = layers.findById(layerId) ?: return
        if (layer.isBackground) return
        ensureInit()
        clearRedo()
        undoStack.addLast(
            Entry(
                kind = KIND_DELETED,
                layerId = layerId,
                snapshot = capture(layer.fbo),
                index = index,
                name = layer.name,
                opacity = layer.opacity,
                blend = layer.blendMode,
                visible = layer.isVisible,
                alphaLock = layer.alphaLock,
                clipped = layer.isClipped
            )
        )
        trim()
    }

    /**
     * Restores the layer to the snapshot of the newest pixel entry without touching the
     * stacks. QuickShape uses it to wipe the raw stroke before redrawing the snapped shape.
     */
    fun restoreTopPixels(): Boolean {
        val e = undoStack.lastOrNull() ?: return false
        if (e.kind != KIND_PIXELS || e.snapshot == 0) return false
        val layer = layers.findById(e.layerId) ?: return false
        restore(layer.fbo, e.snapshot)
        return true
    }

    /** Removes the newest pixel entry and its snapshot (used when a selection is cancelled). */
    fun dropTopPixels(): Boolean {
        val e = undoStack.lastOrNull() ?: return false
        if (e.kind != KIND_PIXELS) return false
        undoStack.removeLast()
        if (e.snapshot != 0) deleteTexture(e.snapshot)
        return true
    }

    /** Undoes the newest entry. Returns true when something was undone. */
    fun undo(): Boolean {
        if (undoStack.isEmpty()) return false
        ensureInit()
        val e = undoStack.removeLast()

        when (e.kind) {
            KIND_PIXELS -> {
                val layer = layers.findById(e.layerId)
                if (layer != null && e.snapshot != 0) {
                    val redoSnap = capture(layer.fbo)
                    restore(layer.fbo, e.snapshot)
                    deleteTexture(e.snapshot)
                    redoStack.addLast(Entry(KIND_PIXELS, e.layerId, redoSnap))
                } else if (e.snapshot != 0) {
                    deleteTexture(e.snapshot)
                }
            }
            KIND_ADDED -> {
                val layer = layers.findById(e.layerId)
                if (layer != null) {
                    val snap = capture(layer.fbo)
                    val idx = layers.indexOf(e.layerId)
                    redoStack.addLast(
                        Entry(
                            kind = KIND_ADDED,
                            layerId = e.layerId,
                            snapshot = snap,
                            index = idx,
                            name = layer.name,
                            opacity = layer.opacity,
                            blend = layer.blendMode,
                            visible = layer.isVisible,
                            alphaLock = layer.alphaLock,
                            clipped = layer.isClipped
                        )
                    )
                    layers.removeLayer(e.layerId)
                }
            }
            KIND_DELETED -> {
                val layer = layers.createLayer(
                    name = e.name,
                    index = e.index,
                    id = e.layerId,
                    opacity = e.opacity,
                    blend = e.blend,
                    visible = e.visible,
                    alphaLock = e.alphaLock,
                    clipped = e.clipped
                )
                restore(layer.fbo, e.snapshot)
                redoStack.addLast(e)
            }
        }
        trim()
        return true
    }

    /** Re-applies the newest undone entry. Returns true when something was redone. */
    fun redo(): Boolean {
        if (redoStack.isEmpty()) return false
        ensureInit()
        val e = redoStack.removeLast()

        when (e.kind) {
            KIND_PIXELS -> {
                val layer = layers.findById(e.layerId)
                if (layer != null && e.snapshot != 0) {
                    val undoSnap = capture(layer.fbo)
                    restore(layer.fbo, e.snapshot)
                    deleteTexture(e.snapshot)
                    undoStack.addLast(Entry(KIND_PIXELS, e.layerId, undoSnap))
                } else if (e.snapshot != 0) {
                    deleteTexture(e.snapshot)
                }
            }
            KIND_ADDED -> {
                val layer = layers.createLayer(
                    name = e.name,
                    index = e.index,
                    id = e.layerId,
                    opacity = e.opacity,
                    blend = e.blend,
                    visible = e.visible,
                    alphaLock = e.alphaLock,
                    clipped = e.clipped
                )
                restore(layer.fbo, e.snapshot)
                deleteTexture(e.snapshot)
                undoStack.addLast(Entry(KIND_ADDED, e.layerId, 0, e.index))
            }
            KIND_DELETED -> {
                val layer = layers.findById(e.layerId)
                if (layer != null) {
                    layers.removeLayer(e.layerId)
                    undoStack.addLast(e)
                }
            }
        }
        trim()
        return true
    }

    /** Deletes every snapshot texture and the copy program. */
    fun release() {
        while (undoStack.isNotEmpty()) {
            val e = undoStack.removeLast()
            if (e.snapshot != 0) deleteTexture(e.snapshot)
        }
        while (redoStack.isNotEmpty()) {
            val e = redoStack.removeLast()
            if (e.snapshot != 0) deleteTexture(e.snapshot)
        }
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

    private fun clearRedo() {
        while (redoStack.isNotEmpty()) {
            val e = redoStack.removeLast()
            if (e.snapshot != 0) deleteTexture(e.snapshot)
        }
    }

    /** Keeps the total number of live snapshot textures at or below [maxSnapshots]. */
    private fun trim() {
        while (countSnapshots() > maxSnapshots) {
            if (undoStack.isNotEmpty()) {
                val e = undoStack.removeFirst()
                if (e.snapshot != 0) deleteTexture(e.snapshot)
            } else if (redoStack.isNotEmpty()) {
                val e = redoStack.removeFirst()
                if (e.snapshot != 0) deleteTexture(e.snapshot)
            } else {
                break
            }
        }
    }

    private fun countSnapshots(): Int {
        var n = 0
        for (e in undoStack) if (e.snapshot != 0) n++
        for (e in redoStack) if (e.snapshot != 0) n++
        return n
    }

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

    /** GPU copy of a layer's framebuffer into a new snapshot texture. */
    private fun capture(layerFbo: Int): Int {
        val texture = createTexture()
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, layerFbo)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glCopyTexSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, 0, 0, width, height)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        return texture
    }

    /** Blits a snapshot texture back over a layer's framebuffer. */
    private fun restore(layerFbo: Int, snapshot: Int) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, layerFbo)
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
}
