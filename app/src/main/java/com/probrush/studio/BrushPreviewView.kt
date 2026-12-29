package com.probrush.studio

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View

/**
 * Transparent overlay that draws the live brush-size preview circle while the
 * size slider is being dragged. It never consumes touch events.
 */
class BrushPreviewView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var shown = false
    private var radius = 0f
    private var centerX = 0f
    private var centerY = 0f

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(46, 255, 255, 255)
    }

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f
        color = Color.WHITE
    }

    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6f
        color = Color.argb(90, 0, 0, 0)
    }

    /** Shows the circle of [radius] screen pixels centred on ([x], [y]). */
    fun show(radius: Float, x: Float, y: Float) {
        this.radius = radius
        centerX = x
        centerY = y
        shown = true
        invalidate()
    }

    fun hide() {
        if (!shown) return
        shown = false
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!shown || radius <= 0f) return
        canvas.drawCircle(centerX, centerY, radius, fillPaint)
        canvas.drawCircle(centerX, centerY, radius, shadowPaint)
        canvas.drawCircle(centerX, centerY, radius, strokePaint)
    }
}
