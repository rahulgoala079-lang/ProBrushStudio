package com.probrush.studio

import android.graphics.Color
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * One raw input sample in canvas space (canvas pixels, y grows downward).
 * [pressure] is 0..1 — either the stylus pressure or a velocity-derived value.
 */
class StrokePoint(val x: Float, val y: Float, val pressure: Float)

/**
 * Live brush parameters. Written on the UI thread by the HUD and read on the GL
 * thread by the renderer, so every field is volatile.
 */
class BrushSettings {
    /** Brush diameter in canvas pixels. */
    @Volatile var size: Float = 32f

    /** Maximum stroke alpha, 0..1. */
    @Volatile var opacity: Float = 1f

    /** Per-dab alpha, 0..1. */
    @Volatile var flow: Float = 0.55f

    /** Distance between dabs as a fraction of the brush diameter. */
    @Volatile var spacing: Float = 0.09f

    /** Random position offset of a dab, as a fraction of its radius. */
    @Volatile var jitter: Float = 0.12f

    /** Random dab rotation, 0..1 (1 = fully random). */
    @Volatile var rotationJitter: Float = 1f

    /** Strength of the procedural grain, 0..1. */
    @Volatile var grain: Float = 0.35f

    /** Whether the pressure (stylus or velocity) modulates size and alpha. */
    @Volatile var pressureEnabled: Boolean = true

    /** When true dabs erase instead of paint. */
    @Volatile var eraser: Boolean = false

    /** ARGB colour of the brush. */
    @Volatile var color: Int = Color.BLACK
}

/**
 * Turns a stream of touch samples into evenly spaced brush dabs.
 *
 * The path between samples is a uniform Catmull-Rom spline: when a new point arrives
 * the segment between the two previous points is sampled (its two outer neighbours
 * are the spline's control points), and dabs are dropped whenever the distance walked
 * since the previous dab reaches `spacing * brushSize`.
 *
 * Output is the flat instance array consumed by the instanced brush shader:
 * `[x, y, radius, rotation, alpha, seed, 0, 0]` — 8 floats per dab.
 */
class StrokeInterpolator(private val settings: BrushSettings) {

    companion object {
        /** Floats per dab instance. Must match the vertex attribute layout. */
        const val STRIDE = 8
        private const val TWO_PI = 6.2831855f
        private const val MIN_SPACING_PX = 0.5f
    }

    /** Called with a ready-to-upload batch of dab instances; the array is reused after the call. */
    var onDabs: ((FloatArray, Int) -> Unit)? = null

    /** Last few input points (at most 4), kept as Catmull-Rom control points. */
    private val pts = ArrayList<StrokePoint>(4)
    private var active = false

    /** Distance already travelled toward the next dab. */
    private var residual = 0f

    private val random = Random(System.nanoTime())

    private var batch = FloatArray(STRIDE * 256)
    private var batchCount = 0

    /** Starts a stroke with the touch-down sample and drops the first dab there. */
    fun begin(x: Float, y: Float, pressure: Float) {
        pts.clear()
        pts.add(StrokePoint(x, y, pressure))
        active = true
        residual = 0f
        batchCount = 0
        writeDab(x, y, pressure)
        flush()
    }

    /** Adds an input sample and emits the dabs of the spline segment it completes. */
    fun addPoint(x: Float, y: Float, pressure: Float) {
        if (!active) {
            begin(x, y, pressure)
            return
        }
        val last = pts[pts.size - 1]
        if (hypot(x - last.x, y - last.y) < 0.05f) return

        pts.add(StrokePoint(x, y, pressure))
        val n = pts.size
        if (n >= 3) {
            // Segment p1 -> p2 with p0 and p3 as its Catmull-Rom neighbours.
            val p1 = pts[n - 3]
            val p2 = pts[n - 2]
            val p0 = if (n >= 4) pts[n - 4] else p1
            val p3 = pts[n - 1]
            emitCatmull(p0, p1, p2, p3)
            if (n > 4) pts.removeAt(0)
        }
        flush()
    }

    /** Flushes the tail segment (control points duplicated) and ends the stroke. */
    fun end() {
        if (!active) return
        val n = pts.size
        if (n >= 2) {
            val p1 = pts[n - 2]
            val p2 = pts[n - 1]
            val p0 = if (n >= 3) pts[n - 3] else p1
            emitCatmull(p0, p1, p2, p2)
        }
        flush()
        active = false
        pts.clear()
    }

    /** Drops the stroke without emitting the tail. */
    fun cancel() {
        active = false
        pts.clear()
        batchCount = 0
    }

    // ---------------------------------------------------------------- spline

    /** Samples the Catmull-Rom segment p1 -> p2 and walks dabs along it. */
    private fun emitCatmull(p0: StrokePoint, p1: StrokePoint, p2: StrokePoint, p3: StrokePoint) {
        val chord = hypot(p2.x - p1.x, p2.y - p1.y)
        if (chord < 0.0001f) return

        val steps = max(2, min(48, ceil(chord / 1.5f).toInt()))
        var px = p1.x
        var py = p1.y
        var pp = p1.pressure

        for (i in 1..steps) {
            val t = i.toFloat() / steps
            val x = catmull(p0.x, p1.x, p2.x, p3.x, t)
            val y = catmull(p0.y, p1.y, p2.y, p3.y, t)
            val pr = catmull(p0.pressure, p1.pressure, p2.pressure, p3.pressure, t)
                .coerceIn(0f, 1f)
            val d = hypot(x - px, y - py)
            if (d > 0f) walk(px, py, pp, x, y, pr, d)
            px = x
            py = y
            pp = pr
        }
    }

    /** Uniform Catmull-Rom basis (tension 0.5). */
    private fun catmull(p0: Float, p1: Float, p2: Float, p3: Float, t: Float): Float {
        val t2 = t * t
        val t3 = t2 * t
        return 0.5f * (2f * p1 +
            (-p0 + p2) * t +
            (2f * p0 - 5f * p1 + 4f * p2 - p3) * t2 +
            (-p0 + 3f * p1 - 3f * p2 + p3) * t3)
    }

    /**
     * Walks the straight piece (x0,y0)->(x1,y1) of length [dist] and drops a dab every
     * `spacing * size` pixels, carrying the leftover distance into the next piece so
     * the spacing stays even across spline segments.
     */
    private fun walk(
        x0: Float, y0: Float, p0: Float,
        x1: Float, y1: Float, p1: Float,
        dist: Float
    ) {
        val spacingPx = max(MIN_SPACING_PX, settings.spacing * settings.size)
        var pos = 0f
        var remaining = dist

        while (residual + remaining >= spacingPx) {
            val need = spacingPx - residual
            pos += need
            remaining -= need
            val t = pos / dist
            writeDab(
                x0 + (x1 - x0) * t,
                y0 + (y1 - y0) * t,
                p0 + (p1 - p0) * t
            )
            residual = 0f
        }
        residual += remaining
    }

    // ---------------------------------------------------------------- dabs

    /** Appends one dab instance (jitter, rotation, pressure-scaled radius and alpha). */
    private fun writeDab(x: Float, y: Float, pressure: Float) {
        val p = if (settings.pressureEnabled) pressure.coerceIn(0.05f, 1f) else 1f
        val radius = 0.5f * settings.size * (0.55f + 0.45f * p)

        val jr = radius * settings.jitter
        val jx = x + (random.nextFloat() * 2f - 1f) * jr
        val jy = y + (random.nextFloat() * 2f - 1f) * jr
        val rot = random.nextFloat() * TWO_PI * settings.rotationJitter
        val alpha = (settings.opacity * settings.flow * (0.35f + 0.65f * p)).coerceIn(0f, 1f)
        val seed = random.nextFloat()

        if ((batchCount + 1) * STRIDE > batch.size) {
            batch = batch.copyOf(batch.size * 2)
        }
        val o = batchCount * STRIDE
        batch[o] = jx
        batch[o + 1] = jy
        batch[o + 2] = radius
        batch[o + 3] = rot
        batch[o + 4] = alpha
        batch[o + 5] = seed
        batch[o + 6] = 0f
        batch[o + 7] = 0f
        batchCount++
    }

    private fun flush() {
        if (batchCount > 0) {
            onDabs?.invoke(batch, batchCount)
            batchCount = 0
        }
    }
}
