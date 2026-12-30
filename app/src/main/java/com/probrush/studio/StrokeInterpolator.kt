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

/** The active painting tool. */
enum class ToolMode {
    BRUSH,
    SMUDGE,
    ERASER,
    SELECTION
}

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

    /** Random position offset of a dab (scatter), as a fraction of its radius. */
    @Volatile var scatter: Float = 0.12f

    /** Random dab rotation, 0..1 (1 = fully random). */
    @Volatile var rotationJitter: Float = 1f

    /** Fixed rotation of the stamp in radians (chisel angle). */
    @Volatile var angle: Float = 0f

    /** Strength of the procedural grain, 0..1. */
    @Volatile var grain: Float = 0.35f

    /** Watercolour wet-edge darkening, 0..1. */
    @Volatile var wetEdge: Float = 0f

    /** Stroke stabilizer strength, 0 = raw input, 1 = ultra smooth. */
    @Volatile var streamline: Float = 0.15f

    /** Start / end taper amount, 0..1. */
    @Volatile var taper: Float = 0.5f

    /** How strongly pressure shrinks the dab radius, 0..1. */
    @Volatile var pressureSize: Float = 0.45f

    /** How strongly pressure fades the dab alpha, 0..1. */
    @Volatile var pressureOpacity: Float = 0.65f

    /** Procedural stamp texture ([BrushTextureKind]). */
    @Volatile var textureKind: Int = BrushTextureKind.AIRBRUSH

    /** Stamp edge hardness used when the texture is generated, 0..1. */
    @Volatile var hardness: Float = 0.4f

    /** Whether the pressure (stylus or velocity) modulates size and alpha. */
    @Volatile var pressureEnabled: Boolean = true

    /** 256-entry pressure response curve (null = linear). */
    @Volatile var pressureCurve: FloatArray? = null

    /** Maps a raw 0..1 pressure through the response curve. */
    fun mapPressure(pressure: Float): Float {
        val lut = pressureCurve ?: return pressure
        if (lut.size < 2) return pressure
        val x = pressure.coerceIn(0f, 1f) * (lut.size - 1)
        val i = x.toInt().coerceIn(0, lut.size - 2)
        val f = x - i
        return lut[i] + (lut[i + 1] - lut[i]) * f
    }

    /** Active tool: paint, smudge (drag colour along the stroke) or erase. */
    @Volatile var tool: ToolMode = ToolMode.BRUSH

    /** ARGB colour of the brush. */
    @Volatile var color: Int = Color.BLACK

    /** Copies every brush parameter of [preset] into this settings object. */
    /** Custom stamp bitmap for [BrushTextureKind.CUSTOM] brushes. */
    @Volatile var customStamp: android.graphics.Bitmap? = null

    /** Live motion filter baseline of the active brush (stage 1), 0..1. */
    @Volatile var motionFilter: Float = 0.35f

    /** Live stabilizer level from the HUD button: 0 off, 0.35 soft, 0.70 inking, 0.95 max. */
    @Volatile var stabilizerLevel: Float = 0.35f

    /** Wet Mix: blends the canvas colour under the tip into the brush colour (0..1). */
    @Volatile var dilution: Float = 0f

    /** Wet Mix charge: how quickly the paint load depletes over a stroke (0..1). */
    @Volatile var charge: Float = 0f

    /** Dual brush secondary texture: 0 = none, 1 paper, 2 canvas, 3 splatter, 4 halftone. */
    @Volatile var dualBrush: Int = 0

    /** Bundled 512x512 shape / grain asset names (assets/brushes/...). */
    @Volatile var assetShape: String? = null
    @Volatile var assetGrain: String? = null

    fun applyPreset(preset: BrushPreset) {
        size = preset.size
        opacity = preset.opacity
        flow = preset.flow
        spacing = preset.spacing
        scatter = preset.scatter
        rotationJitter = preset.rotationJitter
        angle = preset.angle
        grain = preset.grain
        wetEdge = preset.wetEdge
        streamline = preset.streamline
        taper = preset.taper
        pressureSize = preset.pressureSize
        pressureOpacity = preset.pressureOpacity
        textureKind = preset.textureKind
        hardness = preset.hardness
        customStamp = preset.stampBitmap
        assetShape = preset.assetShape
        assetGrain = preset.assetGrain
        motionFilter = preset.motionFilter
    }
}

/**
 * Turns a stream of touch samples into evenly spaced brush dabs.
 *
 *  - **Streamline stabilizer**: every incoming sample is pulled through an EMA
 *    ("string pull") whose strength is [BrushSettings.streamline]: 0 is raw input,
 *    1 is a very smooth calligraphy line (alpha = 1 - 0.92 * streamline). When the
 *    stroke ends the stabilizer is run forward a few steps so the line reaches the
 *    last real sample.
 *  - **Catmull-Rom spline**: the segment between two smoothed points is sampled with
 *    its two outer neighbours as control points.
 *  - **Spacing walker**: dabs are dropped every `spacing * brushSize` pixels of path
 *    length, carrying the leftover distance across segments.
 *  - **Taper**: the first dabs ramp from 0.15x to full size, and on finger lift a
 *    short flick of shrinking dabs tapers the end.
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
        private const val TAPER_START = 0.15f
    }

    /** Called with a ready-to-upload batch of dab instances; the array is reused after the call. */
    var onDabs: ((FloatArray, Int) -> Unit)? = null

    /** QuickShape turns this off so the snapped geometry is not smoothed or shortened. */
    var bypassStabilizer: Boolean = false

    /** Last few input points (at most 4), kept as Catmull-Rom control points. */
    private val pts = ArrayList<StrokePoint>(4)
    private var active = false

    /** Distance already travelled toward the next dab. */
    private var residual = 0f

    /** Total path length walked so far (drives the start taper). */
    private var walked = 0f

    // ---- streamline stabilizer --------------------------------------------------
    private var smoothX = 0f
    private var smoothY = 0f
    private var rawX = 0f
    private var rawY = 0f
    private var rawPressure = 0.5f

    // ---- tail state (drives the end taper) ---------------------------------------
    private var lastX = 0f
    private var lastY = 0f
    private var lastPressure = 0.5f
    private var dirX = 0f
    private var dirY = 0f

    private val random = Random(System.nanoTime())

    private var batch = FloatArray(STRIDE * 256)
    private var batchCount = 0

    /** Starts a stroke with the touch-down sample and drops the first dab there. */
    fun begin(x: Float, y: Float, pressure: Float) {
        pts.clear()
        pts.add(StrokePoint(x, y, pressure))
        active = true
        residual = 0f
        walked = 0f
        batchCount = 0

        smoothX = x
        smoothY = y
        rawX = x
        rawY = y
        rawPressure = pressure

        lastX = x
        lastY = y
        lastPressure = pressure
        dirX = 0f
        dirY = 0f

        writeDab(x, y, pressure)
        flush()
    }

    /** Adds an input sample (stabilized) and emits the dabs of the completed spline segment. */
    fun addPoint(x: Float, y: Float, pressure: Float) {
        if (!active) {
            begin(x, y, pressure)
            return
        }
        rawX = x
        rawY = y
        rawPressure = pressure

        // EMA string-pull stabilizer.
        val streamline = if (bypassStabilizer) 0f else settings.streamline.coerceIn(0f, 1f)
        val alpha = 1f - streamline * 0.92f
        smoothX += (x - smoothX) * alpha
        smoothY += (y - smoothY) * alpha

        pushPoint(smoothX, smoothY, pressure)
    }

    /** Flushes the tail, tapers the end and closes the stroke. */
    fun end() {
        if (!active) return

        // Let the stabilizer catch up with the last real sample.
        val streamline = if (bypassStabilizer) 0f else settings.streamline.coerceIn(0f, 1f)
        if (streamline > 0.01f) {
            val alpha = 1f - streamline * 0.92f
            for (i in 0 until 6) {
                smoothX += (rawX - smoothX) * alpha
                smoothY += (rawY - smoothY) * alpha
                pushPoint(smoothX, smoothY, rawPressure)
            }
        }

        val n = pts.size
        if (n >= 2) {
            val p1 = pts[n - 2]
            val p2 = pts[n - 1]
            val p0 = if (n >= 3) pts[n - 3] else p1
            emitCatmull(p0, p1, p2, p2)
        }

        // End taper: a short flick of shrinking dabs in the direction of travel.
        val taper = settings.taper.coerceIn(0f, 1f)
        if (taper > 0.01f && (dirX != 0f || dirY != 0f)) {
            val length = settings.size * 1.5f * taper
            val steps = 5
            for (i in 1..steps) {
                val t = i.toFloat() / steps
                val scale = TAPER_START + (1f - TAPER_START) * (1f - t)
                writeDab(
                    lastX + dirX * length * t,
                    lastY + dirY * length * t,
                    lastPressure,
                    scale
                )
            }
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

    private fun pushPoint(x: Float, y: Float, pressure: Float) {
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

        val segX = x1 - x0
        val segY = y1 - y0

        while (residual + remaining >= spacingPx) {
            val need = spacingPx - residual
            pos += need
            remaining -= need
            walked += need

            val t = pos / dist
            lastX = x0 + segX * t
            lastY = y0 + segY * t
            lastPressure = p0 + (p1 - p0) * t
            if (dist > 0.0001f) {
                dirX = segX / dist
                dirY = segY / dist
            }

            writeDab(lastX, lastY, lastPressure)
            residual = 0f
        }
        residual += remaining
        walked += remaining
    }

    // ---------------------------------------------------------------- dabs

    /**
     * Appends one dab instance. [sizeScale] < 0 means "use the start taper ramp",
     * a value >= 0 overrides the taper (used by the end flick).
     */
    private fun writeDab(x: Float, y: Float, pressure: Float, sizeScale: Float = -1f) {
        val p = if (settings.pressureEnabled) {
            settings.mapPressure(pressure.coerceIn(0.05f, 1f)).coerceIn(0.05f, 1f)
        } else 1f
        val size = settings.size

        var scale = sizeScale
        if (scale < 0f) {
            scale = 1f
            val taper = settings.taper.coerceIn(0f, 1f)
            if (taper > 0.001f) {
                val startLen = (size * 1.8f * taper).coerceAtLeast(1f)
                val t = (walked / startLen).coerceIn(0f, 1f)
                scale = TAPER_START + (1f - TAPER_START) * t
            }
        }

        val pressureScale = 1f - settings.pressureSize.coerceIn(0f, 1f) * (1f - p)
        val radius = 0.5f * size * scale * pressureScale
        val chargeFactor = if (settings.charge <= 0.001f) 1f else {
            (1f - settings.charge * (walked / (size * 30f))).coerceIn(0.05f, 1f)
        }
        val alpha = when (settings.tool) {
            ToolMode.SMUDGE -> {
                // In Smudge mode the opacity slider is the smudge "pull" strength.
                (settings.opacity * (0.6f + 0.4f * p)).coerceIn(0f, 1f)
            }
            ToolMode.ERASER -> {
                // Eraser: the opacity slider is the erase strength. Flow, grain and
                // pressure must not weaken it, otherwise 100% leaves a ghost line.
                settings.opacity.coerceIn(0f, 1f)
            }
            else -> {
                (chargeFactor * settings.opacity * settings.flow *
                    (1f - settings.pressureOpacity.coerceIn(0f, 1f) * (1f - p))).coerceIn(0f, 1f)
            }
        }

        // Scatter: random offset of the dab.
        val jr = radius * settings.scatter.coerceIn(0f, 1f)
        val jx = x + (random.nextFloat() * 2f - 1f) * jr
        val jy = y + (random.nextFloat() * 2f - 1f) * jr

        // Brush angle plus random rotation.
        val rot = settings.angle + random.nextFloat() * TWO_PI * settings.rotationJitter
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
