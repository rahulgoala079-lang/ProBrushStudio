package com.probrush.studio

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

/**
 * Transparent overlay that shows the live HUD feedback while a slider is dragged:
 *  - brush size: a translucent ring at the screen centre (the real on-screen brush
 *    diameter) with a "24% · 31 px" label
 *  - brush opacity: a small pill with the percentage
 *
 * It never consumes touch events.
 */
class BrushPreviewView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private companion object {
        const val MODE_NONE = 0
        const val MODE_RING = 1
        const val MODE_LABEL = 2
    }

    private var mode = MODE_NONE
    private var radius = 0f
    private var label = ""
    private var centerX = 0f
    private var centerY = 0f

    private val density = resources.displayMetrics.density

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(46, 255, 255, 255)
    }

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
        color = Color.WHITE
    }

    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6f * density
        color = Color.argb(90, 0, 0, 0)
    }

    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xE61C1C1E.toInt()
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 15f * density
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    private val pillRect = RectF()

    /** Shows the brush-size ring centred on the screen. */
    fun showRing(radiusPx: Float, text: String) {
        radius = radiusPx
        label = text
        mode = MODE_RING
        invalidate()
    }

    /** Shows only a percentage pill (opacity slider). */
    fun showLabel(text: String) {
        label = text
        mode = MODE_LABEL
        invalidate()
    }

    fun hide() {
        if (mode == MODE_NONE) return
        mode = MODE_NONE
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        centerX = w / 2f
        centerY = h / 2f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (mode == MODE_NONE) return

        if (mode == MODE_RING && radius > 0f) {
            canvas.drawCircle(centerX, centerY, radius, fillPaint)
            canvas.drawCircle(centerX, centerY, radius, shadowPaint)
            canvas.drawCircle(centerX, centerY, radius, strokePaint)
        }

        // Label pill below the ring (or at the centre for the opacity readout).
        val baseY = if (mode == MODE_RING) centerY + radius + 34f * density else centerY
        val textWidth = textPaint.measureText(label)
        val padH = 14f * density
        val padV = 7f * density
        pillRect.set(
            centerX - textWidth / 2f - padH,
            baseY - textPaint.textSize / 2f - padV,
            centerX + textWidth / 2f + padH,
            baseY + textPaint.textSize / 2f + padV
        )
        canvas.drawRoundRect(pillRect, pillRect.height() / 2f, pillRect.height() / 2f, pillPaint)
        val baseline = baseY + textPaint.textSize / 2f - textPaint.descent()
        canvas.drawText(label, centerX, baseline, textPaint)
    }
}
