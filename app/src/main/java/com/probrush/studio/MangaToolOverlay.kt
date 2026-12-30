package com.probrush.studio

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot

/**
 * Interactive placement overlay for the Manga Studio tools: the panel knife line, the
 * speed-line focal crosshair and the speech-bubble bounding circle, all in canvas
 * pixels.
 */
class MangaToolOverlay @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    companion object {
        const val MODE_NONE = 0
        const val MODE_KNIFE = 1
        const val MODE_POINT = 2
        const val MODE_BUBBLE = 3
    }

    var camera: Camera2D? = null
    var mode: Int = MODE_NONE

    var pointX = 0f
    var pointY = 0f
    var lineX1 = 0f
    var lineY1 = 0f
    var lineX2 = 0f
    var lineY2 = 0f
    var bubbleRadius = 0f

    var onPoint: ((Float, Float) -> Unit)? = null
    var onKnife: ((Float, Float, Float, Float) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = Color.parseColor("#FF0A84FF")
    }
    private val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        color = Color.parseColor("#FFFFD60A")
    }
    private val bubblePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = Color.parseColor("#FF0A84FF")
    }
    private val a = FloatArray(2)
    private val b = FloatArray(2)

    fun begin(kind: Int, cx: Float, cy: Float, radius: Float) {
        mode = kind
        pointX = cx
        pointY = cy
        bubbleRadius = radius
        lineX1 = cx
        lineY1 = cy
        lineX2 = cx
        lineY2 = cy
        visibility = VISIBLE
        invalidate()
    }

    fun end() {
        mode = MODE_NONE
        visibility = GONE
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cam = camera ?: return
        if (mode == MODE_NONE) return

        cam.canvasToScreen(pointX, pointY, a)
        val px = a[0]
        val py = a[1]

        if (mode == MODE_KNIFE) {
            cam.canvasToScreen(lineX1, lineY1, a)
            cam.canvasToScreen(lineX2, lineY2, b)
            canvas.drawLine(a[0], a[1], b[0], b[1], linePaint)
            return
        }
        // Crosshair.
        val arm = 22f * density
        canvas.drawLine(px - arm, py, px + arm, py, crossPaint)
        canvas.drawLine(px, py - arm, px, py + arm, crossPaint)
        canvas.drawCircle(px, py, 6f * density, crossPaint)
        if (mode == MODE_BUBBLE) {
            val r = bubbleRadius * cam.zoom
            canvas.drawCircle(px, py, r, bubblePaint)
            canvas.drawCircle(px, py, r * 0.78f, bubblePaint)
        }
        postInvalidateOnAnimation()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (mode == MODE_NONE) return false
        val cam = camera ?: return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cam.screenToCanvas(event.x, event.y, a)
                if (mode == MODE_KNIFE) {
                    lineX1 = a[0]
                    lineY1 = a[1]
                    lineX2 = a[0]
                    lineY2 = a[1]
                } else {
                    pointX = a[0]
                    pointY = a[1]
                    onPoint?.invoke(pointX, pointY)
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                cam.screenToCanvas(event.x, event.y, a)
                if (mode == MODE_KNIFE) {
                    lineX2 = a[0]
                    lineY2 = a[1]
                } else {
                    pointX = a[0]
                    pointY = a[1]
                    onPoint?.invoke(pointX, pointY)
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (mode == MODE_KNIFE && hypot(lineX2 - lineX1, lineY2 - lineY1) > 20f) {
                    onKnife?.invoke(lineX1, lineY1, lineX2, lineY2)
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
