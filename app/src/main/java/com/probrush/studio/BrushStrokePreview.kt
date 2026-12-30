package com.probrush.studio

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * Live rendered curved-stroke thumbnail for a [BrushPreset] in the Brush Library.
 *
 * It walks a cubic Bezier the same way [StrokeInterpolator] walks a real stroke:
 * dabs every `spacing * size`, start/end taper, scatter, flow/opacity and a soft
 * blur for the airbrush / watercolour stamps.
 */
class BrushStrokePreview @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var preset: BrushPreset? = null
        set(value) {
            field = value
            invalidate()
        }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val random = Random(7)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val p = preset ?: return
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val x0 = w * 0.06f
        val y0 = h * 0.72f
        val x1 = w * 0.30f
        val y1 = h * 0.00f
        val x2 = w * 0.70f
        val y2 = h * 1.00f
        val x3 = w * 0.94f
        val y3 = h * 0.28f

        // Arc length of the preview curve.
        var total = 0f
        var lx = x0
        var ly = y0
        for (i in 1..120) {
            val t = i / 120f
            val x = bezier(x0, x1, x2, x3, t)
            val y = bezier(y0, y1, y2, y3, t)
            total += hypot(x - lx, y - ly)
            lx = x
            ly = y
        }
        if (total <= 0f) return

        val radius = (p.size * 0.5f * (h / 64f)).coerceIn(h * 0.07f, h * 0.44f)
        val spacing = max(0.7f, p.spacing * radius * 2f)

        paint.maskFilter = if (p.textureKind == BrushTextureKind.AIRBRUSH ||
            p.textureKind == BrushTextureKind.WATERCOLOR
        ) {
            BlurMaskFilter(radius * 0.55f, BlurMaskFilter.Blur.NORMAL)
        } else {
            null
        }

        var walked = 0f
        var residual = 0f
        var px = x0
        var py = y0
        val steps = 260

        for (i in 1..steps) {
            val t = i / steps.toFloat()
            val x = bezier(x0, x1, x2, x3, t)
            val y = bezier(y0, y1, y2, y3, t)
            val d = hypot(x - px, y - py)
            walked += d
            residual += d

            while (residual >= spacing) {
                residual -= spacing
                val fade = min(1f, walked / (total * 0.20f)) *
                    min(1f, (total - walked) / (total * 0.20f))
                val taper = 0.15f + 0.85f * fade.coerceIn(0f, 1f)

                val jitter = 1f + (random.nextFloat() * 2f - 1f) * p.scatter * 0.5f
                val r = max(0.5f, radius * taper * jitter)
                val grain = 1f - p.grain * 0.45f * random.nextFloat()
                val alpha = (p.flow * p.opacity * (0.55f + 0.45f * taper) * grain)
                    .coerceIn(0f, 1f)

                paint.color = Color.argb((alpha * 255f).toInt(), 236, 236, 240)
                canvas.drawCircle(x, y, r, paint)
            }
            px = x
            py = y
        }
    }

    private fun bezier(a: Float, b: Float, c: Float, d: Float, t: Float): Float {
        val u = 1f - t
        return u * u * u * a + 3f * u * u * t * b + 3f * u * t * t * c + t * t * t * d
    }
}
