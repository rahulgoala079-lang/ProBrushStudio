package com.probrush.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce

/**
 * Procreate-style animation frame strip: 44dp square thumbnails with a spring-animated
 * blue selection ring, a hold-duration badge, and finger scrubbing that previews frames
 * as the finger slides across the strip.
 */
class AnimationTimelineView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    class Frame(
        val layerId: Int,
        val thumb: Bitmap?,
        val hold: Int,
        val active: Boolean,
        val pinned: Boolean,
        val keyframe: Boolean = false
    )

    /** One parallel track lane in Multi-Track view. */
    class Lane(val name: String, val frames: List<Frame>)

    var lanes: List<Lane> = emptyList()
    var onLaneTap: ((Int, Int) -> Unit)? = null
    private val laneLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF8E8E93")
        textSize = 9f * resources.displayMetrics.density
    }

    var onFrameTap: ((Int) -> Unit)? = null
    var onFrameLongPress: ((Int) -> Unit)? = null
    var onFrameScrub: ((Int) -> Unit)? = null

    private var frames: List<Frame> = emptyList()
    private var scrollX = 0f

    private val density = resources.displayMetrics.density
    private val itemSize = 44f * density
    private val gap = 6f * density
    private val corner = 8f * density
    private val slop = 8f * density

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FF1B1B21") }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = Color.parseColor("#FF3A3A40")
    }
    private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = Color.parseColor("#FF0A84FF")
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CC0A84FF")
    }
    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 8f * density
        textAlign = Paint.Align.CENTER
    }
    private val pinPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFFFD54A") }
    private val keyframePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFFFD54A") }
    private val keyframePath = android.graphics.Path()
    private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val rect = RectF()

    // spring-animated selection ring
    private val ringHolder = FloatValueHolder(1f)
    private var ringScale = 1f
    private val ringSpring: SpringAnimation = SpringAnimation(ringHolder).apply {
        setSpring(
            SpringForce()
                .setStiffness(SpringForce.STIFFNESS_MEDIUM)
                .setDampingRatio(SpringForce.DAMPING_RATIO_LOW_BOUNCY)
        )
        setMinimumVisibleChange(0.001f)
        addUpdateListener { _, value, _ ->
            ringScale = value
            invalidate()
        }
    }

    // touch state
    private var downX = 0f
    private var dragging = false
    private var lastIndex = -1
    private val longPress = Runnable {
        if (!dragging) {
            val index = indexAt(downX)
            if (index >= 0) onFrameLongPress?.invoke(index)
        }
    }

    private fun itemWidth(): Float = itemSize + gap

    private fun indexAt(x: Float): Int {
        if (frames.isEmpty()) return -1
        val contentX = x + scrollX
        val index = (contentX / itemWidth()).toInt()
        return index.coerceIn(0, frames.size - 1)
    }

    /** Replaces the parallel track lanes (Multi-Track view); pass empty to go single-row. */
    fun applyLanes(list: List<Lane>) {
        lanes = list
        invalidate()
    }

    /** Replaces the frame list; the active frame pulses its selection ring. */
    fun setFrames(list: List<Frame>) {
        val previouslyActive = frames.indexOfFirst { it.active }
        frames = list
        val activeIndex = list.indexOfFirst { it.active }
        if (activeIndex >= 0 && activeIndex != previouslyActive) {
            try {
                ringHolder.value = 1.22f
                ringSpring.animateToFinalPosition(1f)
            } catch (e: Exception) {
                ringScale = 1f
            }
        }
        keepActiveVisible(activeIndex)
        invalidate()
    }

    private fun keepActiveVisible(activeIndex: Int) {
        if (activeIndex < 0 || width == 0) return
        val left = activeIndex * itemWidth()
        val right = left + itemSize
        val viewLeft = scrollX
        val viewRight = scrollX + width
        if (left < viewLeft) scrollX = left
        else if (right > viewRight) scrollX = right - width
        scrollX = scrollX.coerceIn(0f, maxScroll())
    }

    private fun maxScroll(): Float {
        val n = if (lanes.isNotEmpty()) {
            lanes.maxOfOrNull { it.frames.size } ?: 0
        } else {
            frames.size
        }
        return (n * itemWidth() - gap - width).coerceAtLeast(0f)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (lanes.isNotEmpty()) {
            drawLanes(canvas)
            return
        }
        for (i in frames.indices) {
            val frame = frames[i]
            val x = i * itemWidth() - scrollX
            if (x + itemSize < 0f || x > width) continue
            val top = (height - itemSize) * 0.5f
            rect.set(x, top, x + itemSize, top + itemSize)
            canvas.drawRoundRect(rect, corner, corner, bgPaint)

            val bmp = frame.thumb
            if (bmp != null) {
                canvas.save()
                canvas.clipRect(rect)
                val side = minOf(bmp.width, bmp.height).toFloat()
                val src = android.graphics.Rect(
                    ((bmp.width - side) * 0.5f).toInt(),
                    ((bmp.height - side) * 0.5f).toInt(),
                    ((bmp.width + side) * 0.5f).toInt(),
                    ((bmp.height + side) * 0.5f).toInt()
                )
                canvas.drawBitmap(bmp, src, rect, imagePaint)
                canvas.restore()
            }
            canvas.drawRoundRect(rect, corner, corner, borderPaint)

            if (frame.active) {
                // spring-animated selection ring
                val inset = (1f - ringScale) * itemSize * 0.25f
                rect.inset(inset, inset)
                canvas.drawRoundRect(rect, corner, corner, activePaint)
                rect.inset(-inset, -inset)
            }

            if (frame.hold > 1) {
                val bw = 16f * density
                val bh = 11f * density
                rect.set(x + itemSize - bw, top + itemSize - bh, x + itemSize, top + itemSize)
                canvas.drawRoundRect(rect, 3f * density, 3f * density, badgePaint)
                canvas.drawText(
                    "\u00D7" + frame.hold,
                    rect.centerX(),
                    rect.centerY() + 3f * density,
                    badgeTextPaint
                )
            }
            if (frame.pinned) {
                canvas.drawCircle(x + 6f * density, top + 6f * density, 2.5f * density, pinPaint)
            }
            if (frame.keyframe) {
                // Keyframe diamond marker (top-left corner).
                val cx = x + 9f * density
                val cy = top + 9f * density
                val r = 4.5f * density
                keyframePath.reset()
                keyframePath.moveTo(cx, cy - r)
                keyframePath.lineTo(cx + r, cy)
                keyframePath.lineTo(cx, cy + r)
                keyframePath.lineTo(cx - r, cy)
                keyframePath.close()
                canvas.drawPath(keyframePath, keyframePaint)
            }
        }
    }

    /** Draws up to 4 stacked lanes with aligned frame columns (shared scroll). */
    private fun drawLanes(canvas: Canvas) {
        val count = lanes.size.coerceAtLeast(1)
        val laneH = height.toFloat() / count
        val item = minOf(itemSize, laneH - 8f * density)
        val top0 = 4f * density
        for (l in lanes.indices) {
            val lane = lanes[l]
            val laneTop = l * laneH
            canvas.drawLine(0f, laneTop, width.toFloat(), laneTop, borderPaint)
            canvas.drawText(
                lane.name,
                4f * density,
                laneTop + laneH - 3f * density,
                laneLabelPaint
            )
            for (i in lane.frames.indices) {
                val frame = lane.frames[i]
                val x = i * itemWidth() - scrollX
                if (x + item < 0f || x > width) continue
                val top = laneTop + top0
                rect.set(x, top, x + item, top + item)
                canvas.drawRoundRect(rect, corner, corner, bgPaint)
                val bmp = frame.thumb
                if (bmp != null) {
                    canvas.save()
                    canvas.clipRect(rect)
                    val side = minOf(bmp.width, bmp.height).toFloat()
                    val src = android.graphics.Rect(
                        ((bmp.width - side) * 0.5f).toInt(),
                        ((bmp.height - side) * 0.5f).toInt(),
                        ((bmp.width + side) * 0.5f).toInt(),
                        ((bmp.height + side) * 0.5f).toInt()
                    )
                    canvas.drawBitmap(bmp, src, rect, imagePaint)
                    canvas.restore()
                }
                canvas.drawRoundRect(rect, corner, corner, borderPaint)
                if (frame.active) {
                    rect.inset(2f * density, 2f * density)
                    canvas.drawRoundRect(rect, corner, corner, activePaint)
                    rect.inset(-2f * density, -2f * density)
                }
                if (frame.keyframe) {
                    val cx = x + 8f * density
                    val cy = top + 8f * density
                    val r = 4f * density
                    keyframePath.reset()
                    keyframePath.moveTo(cx, cy - r)
                    keyframePath.lineTo(cx + r, cy)
                    keyframePath.lineTo(cx, cy + r)
                    keyframePath.lineTo(cx - r, cy)
                    keyframePath.close()
                    canvas.drawPath(keyframePath, keyframePaint)
                }
            }
        }
    }

    private fun laneIndexAt(y: Float): Int {
        if (lanes.isEmpty()) return -1
        val laneH = height.toFloat() / lanes.size
        return (y / laneH).toInt().coerceIn(0, lanes.size - 1)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (lanes.isNotEmpty()) {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    dragging = false
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (kotlin.math.abs(event.x - downX) > slop) dragging = true
                    if (dragging) {
                        scrollX = (scrollX - (event.x - downX)).coerceIn(0f, maxScroll())
                        downX = event.x
                        invalidate()
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragging) {
                        val lane = laneIndexAt(event.y)
                        val idx = indexAt(event.x)
                        if (lane >= 0 && idx >= 0 && idx < lanes[lane].frames.size) {
                            onLaneTap?.invoke(lane, idx)
                        }
                    }
                    dragging = false
                    return true
                }
            }
            return true
        }
        if (frames.isEmpty()) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                dragging = false
                lastIndex = indexAt(event.x)
                removeCallbacks(longPress)
                postDelayed(longPress, 420L)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (kotlin.math.abs(event.x - downX) > slop) {
                    dragging = true
                    removeCallbacks(longPress)
                }
                if (dragging) {
                    val index = indexAt(event.x)
                    if (index != lastIndex && index >= 0) {
                        lastIndex = index
                        onFrameScrub?.invoke(index)
                    }
                    // auto-scroll when the finger reaches the edges
                    val edge = 24f * density
                    if (event.x < edge) scrollX = (scrollX - 10f * density).coerceIn(0f, maxScroll())
                    else if (event.x > width - edge) {
                        scrollX = (scrollX + 10f * density).coerceIn(0f, maxScroll())
                    }
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                if (!dragging) {
                    val index = indexAt(event.x)
                    if (index >= 0) onFrameTap?.invoke(index)
                }
                dragging = false
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                dragging = false
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(longPress)
        ringSpring.cancel()
    }
}
