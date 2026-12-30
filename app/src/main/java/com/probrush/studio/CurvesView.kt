package com.probrush.studio

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

/**
 * Interactive 256-step RGB tone curve editor.
 *
 * Four channels (RGB master, Red, Green, Blue); each holds up to five draggable
 * control points (plus the implicit (0,0) and (1,1) anchors). Tapping the graph adds a
 * point, dragging moves it, and the resulting 256-entry LUT is pushed to the renderer
 * as a 256x1 RGBA8 texture.
 */
class CurvesView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    companion object {
        const val MAX_POINTS = 5
        const val CHANNELS = 4      // 0 RGB, 1 R, 2 G, 3 B
    }

    /** Fired whenever the curve changes (live preview). */
    var onCurveChanged: (() -> Unit)? = null

    var channel: Int = 0
        set(value) {
            field = value.coerceIn(0, CHANNELS - 1)
            invalidate()
        }

    /** Control points per channel: [channel][i * 2] = x, [i * 2 + 1] = y (0..1). */
    private val points = Array(CHANNELS) { FloatArray(MAX_POINTS * 2) }
    private val counts = IntArray(CHANNELS)

    private val density = resources.displayMetrics.density
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = Color.parseColor("#22FFFFFF")
    }
    private val diagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = Color.parseColor("#33FFFFFF")
    }
    private val curvePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
        color = Color.parseColor("#FF0A84FF")
    }
    private val pointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val pointRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        color = Color.parseColor("#FF0A84FF")
    }
    private val curvePath = Path()

    private var dragIndex = -1
    private val graph = android.graphics.RectF()

    init {
        reset()
    }

    fun reset() {
        for (c in 0 until CHANNELS) {
            counts[c] = 0
            points[c].fill(0f)
        }
        dragIndex = -1
        invalidate()
        onCurveChanged?.invoke()
    }

    fun resetChannel() {
        counts[channel] = 0
        points[channel].fill(0f)
        invalidate()
        onCurveChanged?.invoke()
    }

    private fun layoutGraph() {
        val pad = 14f * density
        graph.set(pad, pad, width - pad, height - pad)
    }

    /** Evaluates the curve of [channelIndex] at x in 0..1 (monotone Catmull-Rom). */
    fun evaluate(channelIndex: Int, x: Float): Float {
        val n = counts[channelIndex]
        if (n == 0) return x.coerceIn(0f, 1f)
        val pts = points[channelIndex]
        // Build the full list with the implicit endpoints.
        val xs = FloatArray(n + 2)
        val ys = FloatArray(n + 2)
        xs[0] = 0f
        ys[0] = 0f
        for (i in 0 until n) {
            xs[i + 1] = pts[i * 2]
            ys[i + 1] = pts[i * 2 + 1]
        }
        xs[n + 1] = 1f
        ys[n + 1] = 1f

        val xc = x.coerceIn(0f, 1f)
        var seg = 0
        while (seg < xs.size - 2 && xc > xs[seg + 1]) seg++
        val x0 = xs[seg]
        val x1 = xs[seg + 1]
        val t = if (x1 - x0 < 0.0001f) 0f else ((xc - x0) / (x1 - x0)).coerceIn(0f, 1f)
        val y0 = ys[seg]
        val y1 = ys[seg + 1]
        val ym = if (seg > 0) ys[seg - 1] else y0 - (y1 - y0)
        val yp = if (seg + 2 < ys.size) ys[seg + 2] else y1 + (y1 - y0)
        // Catmull-Rom through (y0, y1) with neighbours ym, yp.
        val t2 = t * t
        val t3 = t2 * t
        val v = 0.5f * (
            2f * y0 +
                (-ym + y1) * t +
                (2f * ym - 5f * y0 + 4f * y1 - yp) * t2 +
                (-ym + 3f * y0 - 3f * y1 + yp) * t3
            )
        return v.coerceIn(0f, 1f)
    }

    /** Builds the 256-entry RGBA LUT (master curve applied first, then per channel). */
    fun buildLut(out: ByteArray) {
        for (i in 0 until 256) {
            val x = i / 255f
            val m = evaluate(0, x)
            val r = evaluate(1, m)
            val g = evaluate(2, m)
            val b = evaluate(3, m)
            out[i * 4] = (r * 255f).toInt().coerceIn(0, 255).toByte()
            out[i * 4 + 1] = (g * 255f).toInt().coerceIn(0, 255).toByte()
            out[i * 4 + 2] = (b * 255f).toInt().coerceIn(0, 255).toByte()
            out[i * 4 + 3] = 255.toByte()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        layoutGraph()
        val w = graph.width()
        val h = graph.height()

        // grid
        for (i in 1..3) {
            val gx = graph.left + w * i / 4f
            val gy = graph.top + h * i / 4f
            canvas.drawLine(gx, graph.top, gx, graph.bottom, gridPaint)
            canvas.drawLine(graph.left, gy, graph.right, gy, gridPaint)
        }
        canvas.drawLine(graph.left, graph.bottom, graph.right, graph.top, diagPaint)

        // curve
        curvePath.reset()
        val steps = 64
        for (i in 0..steps) {
            val x = i / steps.toFloat()
            val y = evaluate(channel, x)
            val px = graph.left + x * w
            val py = graph.bottom - y * h
            if (i == 0) curvePath.moveTo(px, py) else curvePath.lineTo(px, py)
        }
        curvePaint.color = when (channel) {
            1 -> Color.parseColor("#FFFF5A5A")
            2 -> Color.parseColor("#FF30D158")
            3 -> Color.parseColor("#FF4DA3FF")
            else -> Color.parseColor("#FF0A84FF")
        }
        canvas.drawPath(curvePath, curvePaint)

        // control points
        val pts = points[channel]
        for (i in 0 until counts[channel]) {
            val px = graph.left + pts[i * 2] * w
            val py = graph.bottom - pts[i * 2 + 1] * h
            canvas.drawCircle(px, py, 5f * density, pointPaint)
            canvas.drawCircle(px, py, 5f * density, pointRingPaint)
        }
    }

    private fun toNorm(x: Float, y: Float, out: FloatArray) {
        val w = graph.width().coerceAtLeast(1f)
        val h = graph.height().coerceAtLeast(1f)
        out[0] = ((x - graph.left) / w).coerceIn(0f, 1f)
        out[1] = (1f - (y - graph.top) / h).coerceIn(0f, 1f)
    }

    private fun findPoint(x: Float, y: Float): Int {
        val pts = points[channel]
        val w = graph.width()
        val h = graph.height()
        val hit = 22f * density
        var best = -1
        var bestD = hit
        for (i in 0 until counts[channel]) {
            val px = graph.left + pts[i * 2] * w
            val py = graph.bottom - pts[i * 2 + 1] * h
            val d = kotlin.math.hypot(x - px, y - py)
            if (d < bestD) {
                bestD = d
                best = i
            }
        }
        return best
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        layoutGraph()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragIndex = findPoint(event.x, event.y)
                if (dragIndex < 0 && counts[channel] < MAX_POINTS) {
                    // Tap on the graph adds a new control point.
                    val norm = FloatArray(2)
                    toNorm(event.x, event.y, norm)
                    val n = counts[channel]
                    val pts = points[channel]
                    var insert = n
                    for (i in 0 until n) {
                        if (pts[i * 2] > norm[0]) {
                            insert = i
                            break
                        }
                    }
                    for (i in n downTo insert + 1) {
                        pts[i * 2] = pts[(i - 1) * 2]
                        pts[i * 2 + 1] = pts[(i - 1) * 2 + 1]
                    }
                    pts[insert * 2] = norm[0]
                    pts[insert * 2 + 1] = norm[1]
                    counts[channel] = n + 1
                    dragIndex = insert
                    invalidate()
                    onCurveChanged?.invoke()
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragIndex >= 0 && dragIndex < counts[channel]) {
                    val norm = FloatArray(2)
                    toNorm(event.x, event.y, norm)
                    val pts = points[channel]
                    // Keep the points ordered along x so the curve stays a function.
                    val minX = if (dragIndex > 0) pts[(dragIndex - 1) * 2] + 0.01f else 0f
                    val maxX = if (dragIndex < counts[channel] - 1) pts[(dragIndex + 1) * 2] - 0.01f else 1f
                    pts[dragIndex * 2] = norm[0].coerceIn(minX, maxX.coerceAtLeast(minX))
                    pts[dragIndex * 2 + 1] = norm[1]
                    invalidate()
                    onCurveChanged?.invoke()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragIndex = -1
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
