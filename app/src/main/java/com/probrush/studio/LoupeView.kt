package com.probrush.studio

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View

/**
 * Procreate-style eyedropper loupe: a ring that follows the finger while picking a
 * colour. Its top half shows the colour under the finger, the bottom half the
 * previously active colour.
 */
class LoupeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private val radius = 52f * density
    private val ringWidth = 3f * density

    private var shown = false
    private var centerX = 0f
    private var centerY = 0f

    var newColor: Int = Color.WHITE
        set(value) {
            field = value
            if (shown) invalidate()
        }

    var previousColor: Int = Color.BLACK
        set(value) {
            field = value
            if (shown) invalidate()
        }

    private val topPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bottomPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ringWidth
        color = Color.WHITE
    }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6f * density
        color = Color.argb(110, 0, 0, 0)
    }
    private val clip = Path()

    fun show(x: Float, y: Float) {
        centerX = x
        centerY = y
        if (!shown) {
            shown = true
        }
        invalidate()
    }

    fun hide() {
        if (!shown) return
        shown = false
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!shown) return

        clip.reset()
        clip.addCircle(centerX, centerY, radius, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clip)

        topPaint.color = newColor
        canvas.drawRect(centerX - radius, centerY - radius, centerX + radius, centerY, topPaint)
        bottomPaint.color = previousColor
        canvas.drawRect(centerX - radius, centerY, centerX + radius, centerY + radius, bottomPaint)

        canvas.restore()

        canvas.drawCircle(centerX, centerY, radius, shadowPaint)
        canvas.drawCircle(centerX, centerY, radius, ringPaint)
        canvas.drawLine(centerX - radius, centerY, centerX + radius, centerY, ringPaint)
    }
}
