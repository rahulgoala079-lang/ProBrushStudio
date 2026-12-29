package com.probrush.studio

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.max

/**
 * Procreate-style vertical slider: a slim track, a tapered lens thumb and a value in
 * 0..1 (1 at the top). Used for brush size and brush opacity in the left capsule.
 */
class ProSlider @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var value: Float = 0.5f
        set(v) {
            field = v.coerceIn(0f, 1f)
            invalidate()
        }

    /** Fires continuously while dragging (and on setValue via drag). */
    var onValueChanged: ((Float) -> Unit)? = null

    /** Fires true when the drag starts and false when the finger lifts. */
    var onTrackingChanged: ((Boolean) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val trackWidth = 3f * density
    private val thumbWidth = 15f * density
    private val thumbHeight = 24f * density
    private val endPad = 14f * density

    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF3A3A3C.toInt()
        style = Paint.Style.FILL
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF8E8E93.toInt()
        style = Paint.Style.FILL
    }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        style = Paint.Style.FILL
    }

    private val thumbPath = Path()
    private var tracking = false

    private fun topY(): Float = endPad
    private fun bottomY(): Float = max(endPad + 1f, height - endPad)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val top = topY()
        val bottom = bottomY()

        canvas.drawRoundRect(
            cx - trackWidth / 2f, top, cx + trackWidth / 2f, bottom,
            trackWidth / 2f, trackWidth / 2f, trackPaint
        )

        val y = bottom - (bottom - top) * value
        canvas.drawRoundRect(
            cx - trackWidth / 2f, y, cx + trackWidth / 2f, bottom,
            trackWidth / 2f, trackWidth / 2f, fillPaint
        )

        // Tapered lens thumb.
        val hw = thumbWidth / 2f
        val hh = thumbHeight / 2f
        thumbPath.reset()
        thumbPath.moveTo(cx, y - hh)
        thumbPath.cubicTo(cx + hw, y - hh * 0.45f, cx + hw, y + hh * 0.45f, cx, y + hh)
        thumbPath.cubicTo(cx - hw, y + hh * 0.45f, cx - hw, y - hh * 0.45f, cx, y - hh)
        thumbPath.close()
        canvas.drawPath(thumbPath, thumbPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                tracking = true
                onTrackingChanged?.invoke(true)
                updateFromTouch(event.y)
            }
            MotionEvent.ACTION_MOVE -> if (tracking) updateFromTouch(event.y)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (tracking) {
                    tracking = false
                    onTrackingChanged?.invoke(false)
                    performClick()
                }
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun updateFromTouch(touchY: Float) {
        val top = topY()
        val bottom = bottomY()
        val v = 1f - (touchY - top) / (bottom - top)
        value = v
        onValueChanged?.invoke(value)
    }
}
