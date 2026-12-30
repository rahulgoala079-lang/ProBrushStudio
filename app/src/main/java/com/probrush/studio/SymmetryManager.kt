package com.probrush.studio

import kotlin.math.cos
import kotlin.math.sin

/** Symmetry modes offered in the Canvas Actions popover. */
enum class SymmetryMode(val label: String, val copies: Int) {
    OFF("Off", 1),
    VERTICAL("Vertical Mirror", 2),
    HORIZONTAL("Horizontal Mirror", 2),
    QUADRANT("Quadrant", 4),
    RADIAL("Radial / Kaleidoscope", 8)
}

/**
 * Symmetry state for the painting engine.
 *
 * [mode] decides how many copies of every brush dab are drawn and where they go
 * (mirrored across the canvas centre lines, or rotated around the canvas centre for
 * the 8-way kaleidoscope). [buildGuideLines] produces the guide geometry drawn over
 * the canvas viewport — the guides are a screen-space overlay and never touch the
 * layer FBOs or the exported PNG.
 */
class SymmetryManager {

    var mode: SymmetryMode = SymmetryMode.OFF

    /** Number of dab instances one dab expands to (1 when symmetry is off). */
    val copies: Int get() = mode.copies

    /**
     * Fills [out] with line endpoints (canvas pixels, x0,y0,x1,y1 per line) for the
     * active mode and returns the number of floats written.
     */
    fun buildGuideLines(out: FloatArray): Int {
        val half = CANVAS * 0.5f
        var n = 0
        fun line(x0: Float, y0: Float, x1: Float, y1: Float) {
            if (n + 4 <= out.size) {
                out[n++] = x0
                out[n++] = y0
                out[n++] = x1
                out[n++] = y1
            }
        }

        when (mode) {
            SymmetryMode.OFF -> return 0
            SymmetryMode.VERTICAL -> line(half, 0f, half, CANVAS)
            SymmetryMode.HORIZONTAL -> line(0f, half, CANVAS, half)
            SymmetryMode.QUADRANT -> {
                line(half, 0f, half, CANVAS)
                line(0f, half, CANVAS, half)
            }
            SymmetryMode.RADIAL -> {
                val reach = CANVAS * 1.2f
                for (k in 0 until 4) {
                    val a = k * (Math.PI / 4.0)
                    val dx = cos(a).toFloat() * reach
                    val dy = sin(a).toFloat() * reach
                    line(half - dx, half - dy, half + dx, half + dy)
                }
            }
        }
        return n
    }

    companion object {
        const val CANVAS = 2048f
    }
}
