package com.probrush.studio

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/**
 * HSV colour wheel: hue around the rim, saturation from the centre outward.
 * Brightness is driven separately (the dialog's brightness slider).
 */
class ColorWheelView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var hue: Float = 0f
        set(value) {
            field = ((value % 360f) + 360f) % 360f
            invalidate()
        }

    var saturation: Float = 1f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    var brightness: Float = 1f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    var onColorChanged: ((Int) -> Unit)? = null

    private val wheelPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val markerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
        color = Color.WHITE
    }

    private var sweepShader: SweepGradient? = null
    private var radialShader: RadialGradient? = null

    /** Current ARGB colour. */
    fun color(): Int = Color.HSVToColor(floatArrayOf(hue, saturation, brightness))

    /** Sets hue and saturation without touching brightness. */
    fun setHueSat(h: Float, s: Float) {
        hue = h
        saturation = s
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val cx = w / 2f
        val cy = h / 2f
        val r = min(cx, cy) - MARKER_PAD
        if (r <= 0f) return

        sweepShader = SweepGradient(
            cx, cy,
            intArrayOf(
                Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN,
                Color.BLUE, Color.MAGENTA, Color.RED
            ),
            null
        )
        radialShader = RadialGradient(
            cx, cy, r,
            intArrayOf(Color.WHITE, Color.TRANSPARENT),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val r = min(cx, cy) - MARKER_PAD
        if (r <= 0f) return

        wheelPaint.shader = sweepShader
        canvas.drawCircle(cx, cy, r, wheelPaint)

        wheelPaint.shader = radialShader
        canvas.drawCircle(cx, cy, r, wheelPaint)

        wheelPaint.shader = null

        if (brightness < 1f) {
            shadePaint.color = Color.argb(((1f - brightness) * 255f).toInt(), 0, 0, 0)
            canvas.drawCircle(cx, cy, r, shadePaint)
        }

        val angle = Math.toRadians(hue.toDouble())
        val mx = cx + (cos(angle) * saturation * r).toFloat()
        val my = cy + (sin(angle) * saturation * r).toFloat()
        canvas.drawCircle(mx, my, 12f, markerPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                val cx = width / 2f
                val cy = height / 2f
                val r = min(cx, cy) - MARKER_PAD
                if (r <= 0f) return true

                val dx = event.x - cx
                val dy = event.y - cy
                val d = hypot(dx, dy)

                // Ignore a touch that starts well outside the wheel.
                if (event.actionMasked == MotionEvent.ACTION_DOWN && d > r * 1.2f) return true

                hue = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
                saturation = (d / r).coerceIn(0f, 1f)
                onColorChanged?.invoke(color())
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private companion object {
        const val MARKER_PAD = 8f
    }
}
