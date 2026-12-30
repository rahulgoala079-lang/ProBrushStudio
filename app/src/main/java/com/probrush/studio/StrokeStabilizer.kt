package com.probrush.studio

import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.max

/**
 * Procreate-style live stroke stabilisation, applied to every incoming touch sample
 * before the Catmull-Rom interpolation:
 *
 *  1. **Velocity-adaptive One-Euro filter** — removes high-frequency finger tremor at
 *     slow speeds while staying lag-free on fast sweeps.
 *  2. **Virtual pull-string (lazy brush)** — the nib only advances once the finger has
 *     pulled a taut string of radius R, killing sharp kinks and wobbly corners.
 *  3. **Moving-window smoothing** — a 4-point centripetal window removes polygonal
 *     segments before the spline is built.
 *
 * On [finish] the remaining string distance is caught up smoothly so the stroke ends
 * exactly under the lift point.
 */
class StrokeStabilizer {

    /** Stage 1 amount 0..1 (0 = raw input). */
    var motionFilter: Float = 0.35f

    /** Stage 2 string radius in canvas pixels (0 disables the pull-string). */
    var ropeRadius: Float = 0f

    /** Stage 3 window strength 0..1. */
    var windowSmooth: Float = 0.55f

    private var started = false
    private var lastTime = 0L

    // Stage 1: one-euro filter state
    private var fx = 0f
    private var fy = 0f
    private var dx = 0f
    private var dy = 0f

    // Stage 2: nib (pull-string)
    private var nx = 0f
    private var ny = 0f

    // Stage 3: sliding 4-point window
    private val winX = FloatArray(4)
    private val winY = FloatArray(4)
    private var winCount = 0
    private var winHead = 0

    private val out = FloatArray(2)

    fun begin(x: Float, y: Float, timeMs: Long) {
        started = true
        lastTime = timeMs
        fx = x
        fy = y
        dx = 0f
        dy = 0f
        nx = x
        ny = y
        winCount = 0
        winHead = 0
        pushWindow(x, y)
    }

    private fun pushWindow(x: Float, y: Float) {
        winX[winHead] = x
        winY[winHead] = y
        winHead = (winHead + 1) % 4
        if (winCount < 4) winCount++
    }

    /** Processes one raw touch sample and returns the stabilised nib position. */
    fun process(x: Float, y: Float, timeMs: Long): FloatArray {
        if (!started) {
            begin(x, y, timeMs)
            out[0] = x
            out[1] = y
            return out
        }

        // ---- Stage 1: velocity-adaptive one-euro filter -------------------------
        val amount = motionFilter.coerceIn(0f, 1f)
        if (amount <= 0.001f) {
            fx = x
            fy = y
        } else {
            val dt = ((timeMs - lastTime) / 1000f).coerceIn(0.0005f, 0.1f)
            lastTime = timeMs
            val rawDx = (x - fx) / dt
            val rawDy = (y - fy) / dt
            val dAlpha = 1f / (1f + 1f / (2f * PI.toFloat() * 1.2f * dt))
            dx += dAlpha * (rawDx - dx)
            dy += dAlpha * (rawDy - dy)
            val speed = hypot(dx, dy)
            val minCutoff = (1.6f - 1.15f * amount).coerceAtLeast(0.25f)
            val beta = 0.004f + 0.05f * amount
            val cutoff = minCutoff + beta * speed
            val tau = 1f / (2f * PI.toFloat() * cutoff)
            val alpha = 1f / (1f + tau / dt)
            fx += alpha * (x - fx)
            fy += alpha * (y - fy)
        }

        // ---- Stage 2: pull-string (lazy brush) ----------------------------------
        if (ropeRadius > 0.001f) {
            val vx = fx - nx
            val vy = fy - ny
            val d = hypot(vx, vy)
            if (d > ropeRadius) {
                nx = fx - (vx / d) * ropeRadius
                ny = fy - (vy / d) * ropeRadius
            }
        } else {
            nx = fx
            ny = fy
        }

        // ---- Stage 3: moving-window smoothing -----------------------------------
        pushWindow(nx, ny)
        val w = windowSmooth.coerceIn(0f, 1f)
        if (winCount >= 2 && w > 0.001f) {
            var sx = 0f
            var sy = 0f
            var sw = 0f
            for (i in 0 until winCount) {
                val idx = (winHead - 1 - i + 4) % 4
                val weight = 1f - i * 0.25f * w
                sx += winX[idx] * weight
                sy += winY[idx] * weight
                sw += weight
            }
            if (sw > 0f) {
                out[0] = sx / sw
                out[1] = sy / sw
                return out
            }
        }
        out[0] = nx
        out[1] = ny
        return out
    }

    /**
     * Catch-up on finger lift: returns a short tail (flattened x,y pairs) that walks
     * the nib from its current position to the lift point.
     */
    fun finish(x: Float, y: Float): FloatArray {
        if (!started) return FloatArray(0)
        started = false
        val steps = 4
        val tail = FloatArray(steps * 2)
        for (i in 1..steps) {
            val t = i / steps.toFloat()
            tail[(i - 1) * 2] = nx + (x - nx) * t
            tail[(i - 1) * 2 + 1] = ny + (y - ny) * t
        }
        return tail
    }
}
