package com.probrush.studio

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Interactive Crop & Resize overlay: a crop rectangle with draggable corner and edge
 * handles drawn over the canvas, with a dimmed surround. The rectangle is in canvas
 * pixels and is clamped to 256..4096 px.
 */
class CropResizeOverlay @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    companion object {
        const val MIN_SIZE = 256f
        const val MAX_SIZE = 4096f
        private const val HIT_NONE = -1
        private const val HIT_TL = 0
        private const val HIT_TR = 1
        private const val HIT_BR = 2
        private const val HIT_BL = 3
        private const val HIT_LEFT = 4
        private const val HIT_RIGHT = 5
        private const val HIT_TOP = 6
        private const val HIT_BOTTOM = 7
    }

    var camera: Camera2D? = null
    var active: Boolean = false

    var left = 0f
    var top = 0f
    var right = 0f
    var bottom = 0f

    /** Fired whenever the crop rectangle changes (canvas pixels). */
    var onRectChanged: ((Float, Float, Float, Float) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val dimPaint = Paint().apply { color = 0x99000000.toInt() }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = Color.parseColor("#FF0A84FF")
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = 0x55FFFFFF
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val handleStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        color = Color.parseColor("#FF0A84FF")
    }
    private val rectF = RectF()
    private val screen = FloatArray(2)
    private val corners = FloatArray(16)   // 8 screen points: TL TR BR BL + edge mids
    private var dragHandle = HIT_NONE

    fun begin(canvasW: Float, canvasH: Float) {
        left = 0f
        top = 0f
        right = canvasW
        bottom = canvasH
        active = true
        visibility = VISIBLE
        onRectChanged?.invoke(left, top, right, bottom)
        invalidate()
    }

    fun end() {
        active = false
        dragHandle = HIT_NONE
        visibility = GONE
    }

    /** Crop rect in canvas pixels: [left, top, right, bottom]. */
    fun rect(): FloatArray = floatArrayOf(left, top, right, bottom)

    private fun updateScreenPoints(cam: Camera2D) {
        // TL, TR, BR, BL
        cam.canvasToScreen(left, top, screen); corners[0] = screen[0]; corners[1] = screen[1]
        cam.canvasToScreen(right, top, screen); corners[2] = screen[0]; corners[3] = screen[1]
        cam.canvasToScreen(right, bottom, screen); corners[4] = screen[0]; corners[5] = screen[1]
        cam.canvasToScreen(left, bottom, screen); corners[6] = screen[0]; corners[7] = screen[1]
        // edge mids: left, right, top, bottom
        cam.canvasToScreen(left, (top + bottom) * 0.5f, screen)
        corners[8] = screen[0]; corners[9] = screen[1]
        cam.canvasToScreen(right, (top + bottom) * 0.5f, screen)
        corners[10] = screen[0]; corners[11] = screen[1]
        cam.canvasToScreen((left + right) * 0.5f, top, screen)
        corners[12] = screen[0]; corners[13] = screen[1]
        cam.canvasToScreen((left + right) * 0.5f, bottom, screen)
        corners[14] = screen[0]; corners[15] = screen[1]
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!active) return
        val cam = camera ?: return
        updateScreenPoints(cam)

        // Dim the four bands outside the crop rectangle.
        val vw = width.toFloat()
        val vh = height.toFloat()
        canvas.drawRect(0f, 0f, vw, corners[1], dimPaint)
        canvas.drawRect(0f, corners[7], vw, vh, dimPaint)
        canvas.drawRect(0f, corners[1], corners[0], corners[7], dimPaint)
        canvas.drawRect(corners[2], corners[3], vw, corners[5], dimPaint)

        // Crop border
        canvas.drawLine(corners[0], corners[1], corners[2], corners[3], borderPaint)
        canvas.drawLine(corners[2], corners[3], corners[4], corners[5], borderPaint)
        canvas.drawLine(corners[4], corners[5], corners[6], corners[7], borderPaint)
        canvas.drawLine(corners[6], corners[7], corners[0], corners[1], borderPaint)

        // Rule of thirds guides
        for (i in 1..2) {
            val fx = i / 3f
            val gx1 = corners[0] + (corners[2] - corners[0]) * fx
            val gy1 = corners[1] + (corners[3] - corners[1]) * fx
            val gx2 = corners[6] + (corners[4] - corners[6]) * fx
            val gy2 = corners[7] + (corners[5] - corners[7]) * fx
            canvas.drawLine(gx1, gy1, gx2, gy2, gridPaint)
            val hx1 = corners[0] + (corners[6] - corners[0]) * fx
            val hy1 = corners[1] + (corners[7] - corners[1]) * fx
            val hx2 = corners[2] + (corners[4] - corners[2]) * fx
            val hy2 = corners[3] + (corners[5] - corners[3]) * fx
            canvas.drawLine(hx1, hy1, hx2, hy2, gridPaint)
        }

        // Handles
        val r = 9f * density
        for (i in 0 until 8) {
            val hx = corners[i * 2]
            val hy = corners[i * 2 + 1]
            canvas.drawCircle(hx, hy, r, handlePaint)
            canvas.drawCircle(hx, hy, r, handleStroke)
        }
        postInvalidateOnAnimation()
    }

    private fun hitTest(x: Float, y: Float): Int {
        var best = HIT_NONE
        var bestD = 30f * density
        for (i in 0 until 8) {
            val d = hypot(x - corners[i * 2], y - corners[i * 2 + 1])
            if (d < bestD) {
                bestD = d
                best = i
            }
        }
        return best
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!active) return false
        val cam = camera ?: return false
        updateScreenPoints(cam)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragHandle = hitTest(event.x, event.y)
                return dragHandle != HIT_NONE
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragHandle == HIT_NONE) return false
                cam.screenToCanvas(event.x, event.y, screen)
                val cx = screen[0]
                val cy = screen[1]
                when (dragHandle) {
                    HIT_TL -> { left = cx; top = cy }
                    HIT_TR -> { right = cx; top = cy }
                    HIT_BR -> { right = cx; bottom = cy }
                    HIT_BL -> { left = cx; bottom = cy }
                    HIT_LEFT -> left = cx
                    HIT_RIGHT -> right = cx
                    HIT_TOP -> top = cy
                    HIT_BOTTOM -> bottom = cy
                }
                clampRect(cam)
                onRectChanged?.invoke(left, top, right, bottom)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragHandle = HIT_NONE
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun clampRect(cam: Camera2D) {
        val maxW = cam.canvasWidth
        val maxH = cam.canvasHeight
        left = left.coerceIn(0f, maxW - MIN_SIZE)
        right = right.coerceIn(left + MIN_SIZE, maxW)
        top = top.coerceIn(0f, maxH - MIN_SIZE)
        bottom = bottom.coerceIn(top + MIN_SIZE, maxH)
        if (right - left > MAX_SIZE) right = left + MAX_SIZE
        if (bottom - top > MAX_SIZE) bottom = top + MAX_SIZE
        if (abs(right - left) < MIN_SIZE) right = left + MIN_SIZE
        if (abs(bottom - top) < MIN_SIZE) bottom = top + MIN_SIZE
    }
}
