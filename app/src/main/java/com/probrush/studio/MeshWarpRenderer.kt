package com.probrush.studio

import android.opengl.GLES30
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 4x4 (16-point) triangle-mesh warp used by the Transform bar's Distort and Warp
 * modes. The 16 control points live in canvas pixels; the renderer draws the floating
 * selection texture as a 3x3 cell mesh (18 triangles) so dragging a point bends the
 * artwork smoothly on the GPU.
 */
class MeshWarpRenderer {

    companion object {
        private const val TAG = "MeshWarp"
        const val GRID = 4
        const val POINTS = GRID * GRID
        private const val CELLS = GRID - 1
        private const val VERTEX_COUNT = CELLS * CELLS * 6
        private const val STRIDE_FLOATS = 4   // x, y, u, v

        private const val VERTEX_SHADER = """#version 300 es
layout(location = 0) in vec2 aPos;
layout(location = 1) in vec2 aUv;
uniform mat4 uMatrix;
out vec2 vUv;
void main() {
    vUv = aUv;
    gl_Position = uMatrix * vec4(aPos, 0.0, 1.0);
}
"""

        private const val FRAGMENT_SHADER = """#version 300 es
precision highp float;
in vec2 vUv;
uniform sampler2D uSrc;
out vec4 fragColor;
void main() {
    fragColor = texture(uSrc, vUv);
}
"""
    }

    /** 16 control points, x/y pairs in canvas pixels. */
    val points = FloatArray(POINTS * 2)

    var enabled = false

    private var program = 0
    private var vbo = 0
    private var uMatrix = -1
    private var uSrc = -1
    private val vertexData = FloatArray(VERTEX_COUNT * STRIDE_FLOATS)

    /** Fills the 4x4 grid by bilinear interpolation of a quad (TL, TR, BR, BL). */
    fun resetFromQuad(quad: FloatArray) {
        for (row in 0 until GRID) {
            val v = row / (GRID - 1f)
            for (col in 0 until GRID) {
                val u = col / (GRID - 1f)
                val tx = quad[0] + (quad[2] - quad[0]) * u
                val ty = quad[1] + (quad[3] - quad[1]) * u
                val bx = quad[6] + (quad[4] - quad[6]) * u
                val by = quad[7] + (quad[5] - quad[7]) * u
                val i = (row * GRID + col) * 2
                points[i] = tx + (bx - tx) * v
                points[i + 1] = ty + (by - ty) * v
            }
        }
    }

    private fun ensureProgram() {
        if (program != 0) return
        val vs = compile(GLES30.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fs = compile(GLES30.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
        if (vs == 0 || fs == 0) return
        val p = GLES30.glCreateProgram()
        GLES30.glAttachShader(p, vs)
        GLES30.glAttachShader(p, fs)
        GLES30.glLinkProgram(p)
        val status = IntArray(1)
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, status, 0)
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        if (status[0] == 0) {
            Log.e(TAG, "link failed: " + GLES30.glGetProgramInfoLog(p))
            GLES30.glDeleteProgram(p)
            return
        }
        program = p
        uMatrix = GLES30.glGetUniformLocation(p, "uMatrix")
        uSrc = GLES30.glGetUniformLocation(p, "uSrc")

        val ids = IntArray(1)
        GLES30.glGenBuffers(1, ids, 0)
        vbo = ids[0]
    }

    private fun compile(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        val status = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            Log.e(TAG, "shader failed: " + GLES30.glGetShaderInfoLog(shader))
            GLES30.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    /**
     * Draws the mesh into the bound framebuffer.
     * [uvRect] = original selection bounds (left, top, width, height) in canvas px.
     */
    fun draw(texture: Int, canvasOrtho: FloatArray, canvasW: Int, canvasH: Int, uvRect: FloatArray) {
        ensureProgram()
        if (program == 0 || vbo == 0) return

        // Build the triangle list: 9 cells, 2 triangles each.
        var o = 0
        for (row in 0 until CELLS) {
            for (col in 0 until CELLS) {
                val i00 = (row * GRID + col) * 2
                val i10 = (row * GRID + col + 1) * 2
                val i01 = ((row + 1) * GRID + col) * 2
                val i11 = ((row + 1) * GRID + col + 1) * 2
                val u0 = col / (GRID - 1f)
                val u1 = (col + 1) / (GRID - 1f)
                val v0 = row / (GRID - 1f)
                val v1 = (row + 1) / (GRID - 1f)

                fun put(pi: Int, u: Float, v: Float) {
                    vertexData[o++] = points[pi]
                    vertexData[o++] = points[pi + 1]
                    vertexData[o++] = (uvRect[0] + u * uvRect[2]) / canvasW
                    vertexData[o++] = (uvRect[1] + v * uvRect[3]) / canvasH
                }

                put(i00, u0, v0)
                put(i10, u1, v0)
                put(i11, u1, v1)
                put(i00, u0, v0)
                put(i11, u1, v1)
                put(i01, u0, v1)
            }
        }

        GLES30.glUseProgram(program)
        GLES30.glUniformMatrix4fv(uMatrix, 1, false, canvasOrtho, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glUniform1i(uSrc, 0)

        val buffer = ByteBuffer.allocateDirect(vertexData.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
        buffer.put(vertexData)
        buffer.flip()
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBufferData(
            GLES30.GL_ARRAY_BUFFER, vertexData.size * 4, buffer, GLES30.GL_DYNAMIC_DRAW
        )
        val stride = STRIDE_FLOATS * 4
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribDivisor(0, 0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, stride, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribDivisor(1, 0)
        GLES30.glVertexAttribPointer(1, 2, GLES30.GL_FLOAT, false, stride, 8)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, VERTEX_COUNT)
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(1)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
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
    }
}
