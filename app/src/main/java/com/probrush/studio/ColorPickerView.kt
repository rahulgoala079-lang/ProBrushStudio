package com.probrush.studio

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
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
import kotlin.math.sqrt

/**
 * Procreate-style colour picker: an outer hue ring around an inner saturation /
 * brightness disc. Dragging on the ring changes the hue; dragging inside the disc
 * changes saturation (distance from the centre) and brightness (vertical position).
 */
class ColorPickerView @JvmOverloads constructor(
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

    /** Harmony mode: draw linked reticle dots for the harmony hue offsets. */
    var harmonyMode: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    /** Harmony hue offsets in degrees (e.g. 180 for complementary). */
    var harmonyOffsets: FloatArray = floatArrayOf(180f)
        set(value) {
            field = value
            invalidate()
        }

    private val density = resources.displayMetrics.density
    private val ringWidth = 16f * density
    private val gap = 5f * density

    private var centerX = 0f
    private var centerY = 0f
    private var ringRadius = 0f
    private var discRadius = 0f

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val discPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val markerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
        color = Color.WHITE
    }
    private val markerShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4.5f * density
        color = Color.argb(120, 0, 0, 0)
    }

    private var ringShader: SweepGradient? = null
    private var discShader: RadialGradient? = null
    private var shadeShader: LinearGradient? = null
    private var discHue = -1f

    /** 0 = ring, 1 = disc */
    private var dragZone = 1

    fun color(): Int = Color.HSVToColor(floatArrayOf(hue, saturation, brightness))

    fun setColor(argb: Int) {
        val hsv = FloatArray(3)
        Color.colorToHSV(argb, hsv)
        hue = hsv[0]
        saturation = hsv[1]
        brightness = hsv[2]
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        centerX = w / 2f
        centerY = h / 2f
        ringRadius = min(centerX, centerY) - ringWidth / 2f - 1f
        discRadius = ringRadius - ringWidth / 2f - gap
        if (ringRadius <= 0f || discRadius <= 0f) return

        ringShader = SweepGradient(
            centerX, centerY,
            intArrayOf(
                Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN,
                Color.BLUE, Color.MAGENTA, Color.RED
            ),
            null
        )
        shadeShader = LinearGradient(
            centerX, centerY - discRadius, centerX, centerY + discRadius,
            intArrayOf(Color.TRANSPARENT, Color.BLACK), null, Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (ringRadius <= 0f || discRadius <= 0f) return

        // Hue ring.
        ringPaint.strokeWidth = ringWidth
        ringPaint.shader = ringShader
        canvas.drawCircle(centerX, centerY, ringRadius, ringPaint)

        // Saturation / brightness disc for the current hue.
        if (discHue != hue || discShader == null) {
            discHue = hue
            discShader = RadialGradient(
                centerX, centerY, discRadius,
                intArrayOf(Color.WHITE, Color.HSVToColor(floatArrayOf(hue, 1f, 1f))),
                floatArrayOf(0f, 1f), Shader.TileMode.CLAMP
            )
        }
        discPaint.shader = discShader
        canvas.drawCircle(centerX, centerY, discRadius, discPaint)
        shadePaint.shader = shadeShader
        canvas.drawCircle(centerX, centerY, discRadius, shadePaint)

        // Hue marker on the ring.
        val hx = centerX + cos(Math.toRadians(hue.toDouble())).toFloat() * ringRadius
        val hy = centerY + sin(Math.toRadians(hue.toDouble())).toFloat() * ringRadius
        canvas.drawCircle(hx, hy, ringWidth / 2f, markerShadow)
        canvas.drawCircle(hx, hy, ringWidth / 2f, markerPaint)

        // Harmony reticle dots on the ring.
        if (harmonyMode) {
            for (off in harmonyOffsets) {
                val hh = ((hue + off) % 360f + 360f) % 360f
                val ox = centerX + cos(Math.toRadians(hh.toDouble())).toFloat() * ringRadius
                val oy = centerY + sin(Math.toRadians(hh.toDouble())).toFloat() * ringRadius
                canvas.drawCircle(ox, oy, ringWidth * 0.36f, markerShadow)
                canvas.drawCircle(ox, oy, ringWidth * 0.36f, markerPaint)
            }
        }

        // Saturation / brightness marker inside the disc.
        val r = saturation * discRadius
        val my = centerY + (1f - 2f * brightness) * discRadius
        val dy = my - centerY
        val dx = sqrt(kotlin.math.max(0f, r * r - dy * dy))
        val mx = centerX + dx
        canvas.drawCircle(mx, my, 7f * density, markerShadow)
        canvas.drawCircle(mx, my, 7f * density, markerPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (discRadius <= 0f) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val d = hypot(event.x - centerX, event.y - centerY)
                dragZone = if (d >= discRadius + gap / 2f) 0 else 1
                applyTouch(event.x, event.y)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                applyTouch(event.x, event.y)
                return true
            }
            MotionEvent.ACTION_UP -> {
                performClick()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun applyTouch(x: Float, y: Float) {
        if (dragZone == 0) {
            val deg = Math.toDegrees(atan2((y - centerY).toDouble(), (x - centerX).toDouble()))
            hue = deg.toFloat()
        } else {
            val d = hypot(x - centerX, y - centerY)
            saturation = (d / discRadius).coerceIn(0f, 1f)
            brightness = (1f - (y - (centerY - discRadius)) / (2f * discRadius)).coerceIn(0f, 1f)
        }
        onColorChanged?.invoke(color())
    }
}
