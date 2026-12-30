package com.probrush.studio

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

/** Translucent 16:9 viewfinder border with a "CAM" badge shown while Camera Track is on. */
class CameraFrameOverlay @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val density = resources.displayMetrics.density
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = Color.parseColor("#B30A84FF")
    }
    private val dimPaint = Paint().apply { color = 0x55000000 }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CC0A84FF")
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 11f * density
        isFakeBoldText = true
    }
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        // 16:9 frame fitted inside the viewport, inset 8dp.
        val inset = 8f * density
        val availW = w - inset * 2f
        val availH = h - inset * 2f
        var fw = availW
        var fh = fw * 9f / 16f
        if (fh > availH) {
            fh = availH
            fw = fh * 16f / 9f
        }
        val left = (w - fw) * 0.5f
        val top = (h - fh) * 0.5f
        rect.set(left, top, left + fw, top + fh)
        // Dim outside the viewfinder.
        canvas.drawRect(0f, 0f, w, rect.top, dimPaint)
        canvas.drawRect(0f, rect.bottom, w, h, dimPaint)
        canvas.drawRect(0f, rect.top, rect.left, rect.bottom, dimPaint)
        canvas.drawRect(rect.right, rect.top, w, rect.bottom, dimPaint)
        canvas.drawRect(rect, borderPaint)
        // "CAM" badge in the top-left corner of the frame.
        val bw = 38f * density
        val bh = 18f * density
        val badge = RectF(rect.left + 8f * density, rect.top + 8f * density,
            rect.left + 8f * density + bw, rect.top + 8f * density + bh)
        canvas.drawRoundRect(badge, 6f * density, 6f * density, badgePaint)
        canvas.drawText("CAM", badge.left + 8f * density, badge.centerY() + 4f * density, textPaint)
        postInvalidateOnAnimation()
    }
}
