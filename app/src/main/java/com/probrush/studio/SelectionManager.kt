package com.probrush.studio

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** How the user draws a selection. */
enum class SelectionMode(val label: String) {
    FREEHAND("Lasso"),
    RECTANGLE("Rect"),
    ALL("All"),
    MAGIC_WAND("Wand")
}

/**
 * Selection state: the closed polygon in canvas pixels, its bounding box, and the live
 * transform (move / scale / rotate / flip) applied to the lifted pixels.
 */
class SelectionManager {

    companion object {
        /**
         * Scanline flood fill of the contiguous colour region under (sx, sy).
         * Returns an 8-bit coverage mask (0..255), feathered and optionally inverted.
         */
        fun wandMask(
            pixels: IntArray,
            w: Int,
            h: Int,
            sx: Int,
            sy: Int,
            threshold: Float,
            feather: Float,
            invert: Boolean
        ): ByteArray? {
            if (w <= 0 || h <= 0 || pixels.size < w * h) return null
            val seed = pixels[sy * w + sx]
            val tol = (threshold.coerceIn(0f, 1f) * 255f).toInt()
            val mask = ByteArray(w * h)
            val visited = BooleanArray(w * h)
            val stack = IntArray(1 shl 16)
            var sp = 0
            fun push(x: Int, y: Int) {
                if (sp + 2 > stack.size) return
                stack[sp++] = x
                stack[sp++] = y
            }
            fun match(c: Int): Boolean {
                val dr = kotlin.math.abs(((c shr 16) and 0xFF) - ((seed shr 16) and 0xFF))
                val dg = kotlin.math.abs(((c shr 8) and 0xFF) - ((seed shr 8) and 0xFF))
                val db = kotlin.math.abs((c and 0xFF) - (seed and 0xFF))
                val da = kotlin.math.abs(((c ushr 24) and 0xFF) - ((seed ushr 24) and 0xFF))
                return maxOf(dr, dg, db, da) <= tol
            }
            push(sx, sy)
            while (sp > 0) {
                val y = stack[--sp]
                var x = stack[--sp]
                while (x > 0 && match(pixels[y * w + x - 1]) && !visited[y * w + x - 1]) x--
                var spanUp = false
                var spanDown = false
                while (x < w && match(pixels[y * w + x]) && !visited[y * w + x]) {
                    visited[y * w + x] = true
                    mask[y * w + x] = 255.toByte()
                    if (y > 0) {
                        val up = match(pixels[(y - 1) * w + x]) && !visited[(y - 1) * w + x]
                        if (up && !spanUp) {
                            push(x, y - 1)
                            spanUp = true
                        } else if (!up) spanUp = false
                    }
                    if (y < h - 1) {
                        val dn = match(pixels[(y + 1) * w + x]) && !visited[(y + 1) * w + x]
                        if (dn && !spanDown) {
                            push(x, y + 1)
                            spanDown = true
                        } else if (!dn) spanDown = false
                    }
                    x++
                }
            }
            if (feather > 0.001f) featherMask(mask, w, h, (feather.coerceIn(0f, 1f) * 24f).toInt())
            if (invert) {
                for (i in mask.indices) mask[i] = (255 - (mask[i].toInt() and 0xFF)).toByte()
            }
            return mask
        }

        /** Box blur of an 8-bit mask (soft edges). */
        fun featherMask(mask: ByteArray, w: Int, h: Int, radius: Int) {
            if (radius <= 0) return
            val tmp = ByteArray(mask.size)
            for (y in 0 until h) {
                var sum = 0
                for (x in -radius..radius) {
                    sum += mask[y * w + x.coerceIn(0, w - 1)].toInt() and 0xFF
                }
                val span = radius * 2 + 1
                for (x in 0 until w) {
                    tmp[y * w + x] = (sum / span).toByte()
                    val outIdx = (x - radius).coerceIn(0, w - 1)
                    val inIdx = (x + radius + 1).coerceIn(0, w - 1)
                    sum += (mask[y * w + inIdx].toInt() and 0xFF) -
                        (mask[y * w + outIdx].toInt() and 0xFF)
                }
            }
            for (x in 0 until w) {
                var sum = 0
                for (y in -radius..radius) {
                    sum += tmp[y.coerceIn(0, h - 1) * w + x].toInt() and 0xFF
                }
                val span = radius * 2 + 1
                for (y in 0 until h) {
                    mask[y * w + x] = (sum / span).toByte()
                    val outIdx = (y - radius).coerceIn(0, h - 1)
                    val inIdx = (y + radius + 1).coerceIn(0, h - 1)
                    sum += (tmp[inIdx * w + x].toInt() and 0xFF) -
                        (tmp[outIdx * w + x].toInt() and 0xFF)
                }
            }
        }
    }

    companion object {
        const val HIT_NONE = 0
        const val HIT_INSIDE = 1
        const val HIT_HANDLE_FIRST = 2      // 2..5 corners, 6..9 edges, 10 rotation
        const val HIT_ROTATE = 10
    }

    var mode: SelectionMode = SelectionMode.FREEHAND

    /** A selection exists (polygon + lifted pixels). */
    var active = false

    /** The bounding box + handles are shown and the selection can be transformed. */
    var transforming = false

    /** Closed polygon outline in canvas pixels (x,y pairs). */
    var outline = FloatArray(0)
    var outlineCount = 0

    /** Bounding box of the untransformed selection. */
    var left = 0f
    var top = 0f
    var right = 0f
    var bottom = 0f

    /** Live transform. */
    var translateX = 0f
    var translateY = 0f
    var scale = 1f
    var rotation = 0f
    var flipH = false
    var flipV = false

    /** 0 = Uniform (matrix), 1 = Distort (4 corners), 2 = Warp (16-point mesh). */
    var warpMode = 0

    /** Colour Fill mode: a closed lasso / rectangle selection is filled immediately. */
    var colorFill: Boolean = false

    /** Magic wand tolerance, 0..1. */
    var threshold: Float = 0.25f

    /** Feather the selection mask edges, 0..1 (0 = hard edge). */
    var feather: Float = 0f

    /** Last mask used (for Invert Selection). */
    var lastMask: ByteArray? = null

    /** 16 control points (x/y pairs) of the warp mesh in canvas pixels. */
    val meshPoints = FloatArray(32)

    /** Transformed quad corners TL, TR, BR, BL in canvas pixels (distort handles). */
    val meshCorners = FloatArray(8)

    val centerX: Float get() = (left + right) * 0.5f
    val centerY: Float get() = (top + bottom) * 0.5f
    val width: Float get() = right - left
    val height: Float get() = bottom - top

    /** Canvas position of transformed corner [i] (0 TL, 1 TR, 2 BR, 3 BL). */
    fun cornerPosition(i: Int, out: FloatArray) {
        val bx = if (i == 0 || i == 3) left else right
        val by = if (i < 2) top else bottom
        val dx = (bx - centerX) * scale * (if (flipH) -1f else 1f)
        val dy = (by - centerY) * scale * (if (flipV) -1f else 1f)
        val c = kotlin.math.cos(rotation)
        val s = kotlin.math.sin(rotation)
        out[0] = centerX + translateX + dx * c - dy * s
        out[1] = centerY + translateY + dx * s + dy * c
    }

    /** Rebuilds the 4x4 mesh from the current transformed bounding box. */
    fun resetMeshFromTransform() {
        val tmp = FloatArray(2)
        for (i in 0 until 4) {
            cornerPosition(i, tmp)
            meshCorners[i * 2] = tmp[0]
            meshCorners[i * 2 + 1] = tmp[1]
        }
        for (row in 0 until 4) {
            val v = row / 3f
            for (col in 0 until 4) {
                val u = col / 3f
                val tx = meshCorners[0] + (meshCorners[2] - meshCorners[0]) * u
                val ty = meshCorners[1] + (meshCorners[3] - meshCorners[1]) * u
                val bx = meshCorners[6] + (meshCorners[4] - meshCorners[6]) * u
                val by = meshCorners[7] + (meshCorners[5] - meshCorners[7]) * u
                val idx = (row * 4 + col) * 2
                meshPoints[idx] = tx + (bx - tx) * v
                meshPoints[idx + 1] = ty + (by - ty) * v
            }
        }
    }

    fun setPolygon(points: FloatArray, count: Int) {
        if (count < 3) return
        outline = points.copyOf(count * 2)
        outlineCount = count
        computeBounds()
        resetTransform()
        active = true
        transforming = true
    }

    fun setRect(l: Float, t: Float, r: Float, b: Float) {
        val x0 = min(l, r)
        val x1 = max(l, r)
        val y0 = min(t, b)
        val y1 = max(t, b)
        if (x1 - x0 < 2f || y1 - y0 < 2f) return
        outline = floatArrayOf(x0, y0, x1, y0, x1, y1, x0, y1)
        outlineCount = 4
        computeBounds()
        resetTransform()
        active = true
        transforming = true
    }

    private fun computeBounds() {
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (i in 0 until outlineCount) {
            val x = outline[i * 2]
            val y = outline[i * 2 + 1]
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
        }
        left = minX
        top = minY
        right = maxX
        bottom = maxY
    }

    fun resetTransform() {
        translateX = 0f
        translateY = 0f
        scale = 1f
        rotation = 0f
        flipH = false
        flipV = false
    }

    fun reset() {
        active = false
        transforming = false
        outlineCount = 0
        outline = FloatArray(0)
        resetTransform()
    }

    /** Transforms an untransformed canvas point into its current (transformed) position. */
    fun applyTransform(x: Float, y: Float, out: FloatArray) {
        var dx = x - centerX
        var dy = y - centerY
        if (flipH) dx = -dx
        if (flipV) dy = -dy
        dx *= scale
        dy *= scale
        val c = cos(rotation)
        val s = sin(rotation)
        out[0] = centerX + translateX + dx * c - dy * s
        out[1] = centerY + translateY + dx * s + dy * c
    }

    /** Inverse of [applyTransform]: a current canvas point back into the original space. */
    fun inverseTransform(x: Float, y: Float, out: FloatArray) {
        var dx = x - centerX - translateX
        var dy = y - centerY - translateY
        val c = cos(-rotation)
        val s = sin(-rotation)
        var rx = dx * c - dy * s
        var ry = dx * s + dy * c
        val inv = if (scale > 0.0001f) 1f / scale else 1f
        rx *= inv
        ry *= inv
        if (flipH) rx = -rx
        if (flipV) ry = -ry
        out[0] = centerX + rx
        out[1] = centerY + ry
    }

    /**
     * The 8 resize handles (4 corners, 4 edge midpoints) and the rotation handle in
     * current canvas coordinates: 9 points, x,y pairs.
     */
    fun handlePositions(out: FloatArray) {
        val src = floatArrayOf(
            left, top, right, top, right, bottom, left, bottom,       // corners
            centerX, top, right, centerY, centerX, bottom, left, centerY, // edges
            centerX, top - max(24f, height * 0.18f)                    // rotation
        )
        val tmp = FloatArray(2)
        for (i in 0 until 9) {
            applyTransform(src[i * 2], src[i * 2 + 1], tmp)
            out[i * 2] = tmp[0]
            out[i * 2 + 1] = tmp[1]
        }
    }

    /**
     * Hit test in canvas coordinates: 1 = inside the box (move), 2..9 = a resize handle,
     * 10 = the rotation handle, 0 = nothing.
     */
    fun hitTest(x: Float, y: Float, radius: Float): Int {
        if (!transforming) return HIT_NONE
        val handles = FloatArray(18)
        handlePositions(handles)
        for (i in 8 downTo 0) {
            val hx = handles[i * 2]
            val hy = handles[i * 2 + 1]
            if (hypot(x - hx, y - hy) <= radius) {
                return if (i == 8) HIT_ROTATE else HIT_HANDLE_FIRST + i
            }
        }
        val inv = FloatArray(2)
        inverseTransform(x, y, inv)
        if (inv[0] >= left && inv[0] <= right && inv[1] >= top && inv[1] <= bottom) {
            return HIT_INSIDE
        }
        return HIT_NONE
    }

    /** Angle of the point around the selection centre (radians). */
    fun angleTo(x: Float, y: Float): Float {
        return atan2((y - centerY - translateY).toDouble(), (x - centerX - translateX).toDouble()).toFloat()
    }

    /** Distance of the point from the selection centre. */
    fun distanceTo(x: Float, y: Float): Float {
        return hypot(x - centerX - translateX, y - centerY - translateY)
    }

    /** True when the point is outside the canvas (used to ignore stray taps). */
    fun insideCanvas(x: Float, y: Float): Boolean =
        abs(x) <= Camera2D.CANVAS_SIZE && abs(y) <= Camera2D.CANVAS_SIZE
}
