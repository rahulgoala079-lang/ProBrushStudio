package com.probrush.studio

import android.graphics.Color

/**
 * Procreate-style ColorDrop: a scanline flood fill of the active layer's pixel buffer
 * with a configurable tolerance (threshold 0..1, default 35%).
 *
 * The fill blends towards the drop colour by how close a pixel is to the seed colour,
 * so anti-aliased lineart edges are filled softly without a white halo.
 */
class ColorDropManager {

    var threshold: Float = 0.35f

    var active = false

    /** True when the fill must stay inside existing pixels (layer alpha lock). */
    var alphaLock: Boolean = false

    private var origin: IntArray? = null
    private var width = 0
    private var height = 0

    fun setSource(pixels: IntArray, w: Int, h: Int) {
        origin = pixels
        width = w
        height = h
    }

    fun clearSource() {
        origin = null
    }

    /**
     * Flood-fills from ([seedX], [seedY]) with [color] on a copy of the source buffer.
     * Returns the filled pixels, or null when there is nothing to fill.
     */
    fun fill(seedX: Int, seedY: Int, color: Int): IntArray? {
        val src = origin ?: return null
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return null

        val sx = seedX.coerceIn(0, w - 1)
        val sy = seedY.coerceIn(0, h - 1)
        val seed = src[sy * w + sx]
        val tol = (threshold.coerceIn(0f, 1f) * 255f).toInt()
        val out = src.copyOf()
        if (seed == color) return out
        // Alpha lock: transparent areas are not paintable, so nothing can be filled.
        if (alphaLock && (seed ushr 24) == 0) return out

        val visited = BooleanArray(w * h)
        var stack = IntArray(1024)
        var sp = 0

        fun push(x: Int, y: Int) {
            if (sp + 2 > stack.size) stack = stack.copyOf(stack.size * 2)
            stack[sp++] = x
            stack[sp++] = y
        }

        fun matches(c: Int): Boolean {
            if (alphaLock && (c ushr 24) == 0) return false
            val da = kotlin.math.abs((c ushr 24 and 0xFF) - (seed ushr 24 and 0xFF))
            val dr = kotlin.math.abs((c ushr 16 and 0xFF) - (seed ushr 16 and 0xFF))
            val dg = kotlin.math.abs((c ushr 8 and 0xFF) - (seed ushr 8 and 0xFF))
            val db = kotlin.math.abs((c and 0xFF) - (seed and 0xFF))
            val d = maxOf(da, dr, dg, db)
            return d <= tol
        }

        /** Soft edge: fully matched pixels take the colour, edge pixels blend in. */
        fun fillPixel(index: Int) {
            val c = src[index]
            val da = kotlin.math.abs((c ushr 24 and 0xFF) - (seed ushr 24 and 0xFF))
            val dr = kotlin.math.abs((c ushr 16 and 0xFF) - (seed ushr 16 and 0xFF))
            val dg = kotlin.math.abs((c ushr 8 and 0xFF) - (seed ushr 8 and 0xFF))
            val db = kotlin.math.abs((c and 0xFF) - (seed and 0xFF))
            val d = maxOf(da, dr, dg, db)
            val t = 1f - d.toFloat() / (tol + 1).toFloat()
            if (t >= 0.999f) {
                out[index] = color
            } else {
                val a = (c ushr 24 and 0xFF).toFloat()
                val r = (c ushr 16 and 0xFF).toFloat()
                val g = (c ushr 8 and 0xFF).toFloat()
                val b = (c and 0xFF).toFloat()
                val ca = (color ushr 24 and 0xFF).toFloat()
                val cr = (color ushr 16 and 0xFF).toFloat()
                val cg = (color ushr 8 and 0xFF).toFloat()
                val cb = (color and 0xFF).toFloat()
                val na = (a + (ca - a) * t).toInt().coerceIn(0, 255)
                val nr = (r + (cr - r) * t).toInt().coerceIn(0, 255)
                val ng = (g + (cg - g) * t).toInt().coerceIn(0, 255)
                val nb = (b + (cb - b) * t).toInt().coerceIn(0, 255)
                out[index] = (na shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
        }

        push(sx, sy)
        while (sp > 0) {
            val y = stack[--sp]
            var x = stack[--sp]
            // walk left to the start of this span
            while (x > 0 && matches(src[y * w + x - 1]) && !visited[y * w + x - 1]) x--
            var spanAbove = false
            var spanBelow = false
            while (x < w && matches(src[y * w + x])) {
                val idx = y * w + x
                if (!visited[idx]) {
                    visited[idx] = true
                    fillPixel(idx)
                }
                if (y > 0) {
                    val upIdx = (y - 1) * w + x
                    val upMatch = !visited[upIdx] && matches(src[upIdx])
                    if (upMatch && !spanAbove) {
                        push(x, y - 1)
                        spanAbove = true
                    } else if (!upMatch) {
                        spanAbove = false
                    }
                }
                if (y < h - 1) {
                    val downIdx = (y + 1) * w + x
                    val downMatch = !visited[downIdx] && matches(src[downIdx])
                    if (downMatch && !spanBelow) {
                        push(x, y + 1)
                        spanBelow = true
                    } else if (!downMatch) {
                        spanBelow = false
                    }
                }
                x++
            }
        }
        return out
    }

    companion object {
        /** Default drop colour when nothing else is set. */
        val DEFAULT_COLOR = Color.BLACK
    }
}
