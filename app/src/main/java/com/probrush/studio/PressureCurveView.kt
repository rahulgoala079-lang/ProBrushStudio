package com.probrush.studio

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

/**
 * Interactive brush pressure / velocity response curve (180dp x 120dp).
 *
 * Three draggable control handles at x = 0.25 / 0.5 / 0.75 shape a smooth curve from
 * (0,0) to (1,1); the curve is baked into a 256-entry lookup table that
 * [StrokeInterpolator] applies to the stylus pressure (or the finger velocity fallback).
 */
class PressureCurveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    companion object {
        const val HANDLES = 3
        const val LUT_SIZE = 256
    }

    var onCurveChanged: (() -> Unit)? = null

    /** Y of the three handles (x is fixed at 0.25 / 0.5 / 0.75). */
    private val handleY = floatArrayOf(0.22f, 0.55f, 0.85f)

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
    private val path = Path()

    private var dragIndex = -1

    fun reset() {
        handleY[0] = 0.22f
        handleY[1] = 0.55f
        handleY[2] = 0.85f
        invalidate()
        onCurveChanged?.invoke()
    }

    /** Evaluates the curve at x in 0..1 (Catmull-Rom through the three handles). */
    fun evaluate(x: Float): Float {
        val xs = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)
        val ys = floatArrayOf(0f, handleY[0], handleY[1], handleY[2], 1f)
        val xc = x.coerceIn(0f, 1f)
        var seg = 0
        while (seg < 3 && xc > xs[seg + 1]) seg++
        val t = ((xc - xs[seg]) / (xs[seg + 1] - xs[seg])).coerceIn(0f, 1f)
        val y0 = ys[seg]
        val y1 = ys[seg + 1]
        val ym = if (seg > 0) ys[seg - 1] else y0 - (y1 - y0)
        val yp = if (seg + 2 < ys.size) ys[seg + 2] else y1 + (y1 - y0)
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

    /** Fills [out] with the 256-entry response curve. */
    fun buildLut(out: FloatArray) {
        for (i in 0 until LUT_SIZE) {
            out[i] = evaluate(i / (LUT_SIZE - 1f))
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val pad = 10f * density
        val left = pad
        val top = pad
        val right = width - pad
        val bottom = height - pad
        val w = right - left
        val h = bottom - top
        if (w <= 0f || h <= 0f) return

        for (i in 1..3) {
            val gx = left + w * i / 4f
            val gy = top + h * i / 4f
            canvas.drawLine(gx, top, gx, bottom, gridPaint)
            canvas.drawLine(left, gy, right, gy, gridPaint)
        }
        canvas.drawLine(left, bottom, right, top, diagPaint)

        path.reset()
        val steps = 64
        for (i in 0..steps) {
            val x = i / steps.toFloat()
            val y = evaluate(x)
            val px = left + x * w
            val py = bottom - y * h
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        canvas.drawPath(path, curvePaint)

        for (i in 0 until HANDLES) {
            val px = left + (0.25f * (i + 1)) * w
            val py = bottom - handleY[i] * h
            canvas.drawCircle(px, py, 5f * density, pointPaint)
            canvas.drawCircle(px, py, 5f * density, pointRingPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val pad = 10f * density
        val left = pad
        val top = pad
        val right = width - pad
        val bottom = height - pad
        val w = right - left
        val h = bottom - top

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                var best = -1
                var bestD = 26f * density
                for (i in 0 until HANDLES) {
                    val px = left + (0.25f * (i + 1)) * w
                    val py = bottom - handleY[i] * h
                    val d = kotlin.math.hypot(event.x - px, event.y - py)
                    if (d < bestD) {
                        bestD = d
                        best = i
                    }
                }
                dragIndex = best
                if (best >= 0) return true
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragIndex >= 0 && h > 0f) {
                    val y = ((bottom - event.y) / h).coerceIn(0f, 1f)
                    handleY[dragIndex] = y
                    invalidate()
                    onCurveChanged?.invoke()
                }
                return dragIndex >= 0
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val wasDragging = dragIndex >= 0
                dragIndex = -1
                return wasDragging
            }
        }
        return super.onTouchEvent(event)
    }
}
