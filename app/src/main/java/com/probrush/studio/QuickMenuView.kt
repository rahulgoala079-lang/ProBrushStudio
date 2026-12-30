package com.probrush.studio

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Procreate-style radial QuickMenu: a 220dp translucent obsidian wheel with six
 * action slices. Tap a slice, or flick towards one and release; long-press a slice to
 * reassign its action.
 */
class QuickMenuView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    companion object {
        const val ACTION_FLIP = "Flip Horizontal"
        const val ACTION_CLEAR = "Clear Layer"
        const val ACTION_MERGE = "Merge Down"
        const val ACTION_NEW_LAYER = "New Layer"
        const val ACTION_DUPLICATE = "Copy / Duplicate"
        const val ACTION_RESET_VIEW = "Reset View"
        val ALL_ACTIONS = arrayOf(
            ACTION_FLIP, ACTION_CLEAR, ACTION_MERGE, ACTION_NEW_LAYER,
            ACTION_DUPLICATE, ACTION_RESET_VIEW
        )
        private const val SLICES = 6
    }

    /** Current slice actions (reassignable). */
    val actions: Array<String> = ALL_ACTIONS.copyOf()

    var onAction: ((String) -> Unit)? = null
    var onReassign: ((Int) -> Unit)? = null
    var onDismiss: (() -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val wheelRadius = 110f * density        // 220dp diameter
    private val sliceRadius = 34f * density
    private val ringRadius = 74f * density

    private var centerX = 0f
    private var centerY = 0f

    private val wheelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F21C1C1E")
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = Color.parseColor("#FF323236")
    }
    private val slicePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF26262C")
    }
    private val sliceActivePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF0A84FF")
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFECECF0")
        textSize = 9f * density
        textAlign = Paint.Align.CENTER
    }
    private val rectF = RectF()
    private val arrowPath = Path()

    private var downX = 0f
    private var downY = 0f
    private var hoverIndex = -1
    private val handler = Handler(Looper.getMainLooper())

    /** Long-press (700 ms, finger held still on a slice) opens the shortcut picker. */
    private val longPress = Runnable {
        val index = sliceAt(downX, downY)
        if (index >= 0) {
            onReassign?.invoke(index)
            dismiss()
        }
    }

    /** Movement beyond this many pixels cancels the long-press timer. */
    private val longPressSlop = 8f * density

    private val scaleSpring = SpringAnimation(this, SpringAnimation.SCALE_X, 1f).apply {
        setSpring(
            SpringForce()
                .setStiffness(SpringForce.STIFFNESS_MEDIUM)
                .setDampingRatio(SpringForce.DAMPING_RATIO_LOW_BOUNCY)
        )
        setMinimumVisibleChange(0.001f)
    }
    private val scaleSpringY = SpringAnimation(this, SpringAnimation.SCALE_Y, 1f).apply {
        setSpring(
            SpringForce()
                .setStiffness(SpringForce.STIFFNESS_MEDIUM)
                .setDampingRatio(SpringForce.DAMPING_RATIO_LOW_BOUNCY)
        )
        setMinimumVisibleChange(0.001f)
    }

    /** Shows the wheel at the exact centre of the root screen (ignores any tap point). */
    fun showCentered() {
        val w = if (width > 0) width.toFloat()
        else resources.displayMetrics.widthPixels.toFloat()
        val h = if (height > 0) height.toFloat()
        else resources.displayMetrics.heightPixels.toFloat()
        show(w * 0.5f, h * 0.5f)
    }

    /** Shows the wheel centred on ([cx], [cy]) in view coordinates. */
    fun show(cx: Float, cy: Float) {
        val w = width.toFloat()
        val h = height.toFloat()
        centerX = cx.coerceIn(wheelRadius, (w - wheelRadius).coerceAtLeast(wheelRadius))
        centerY = cy.coerceIn(wheelRadius, (h - wheelRadius).coerceAtLeast(wheelRadius))
        if (w <= 0f) {
            centerX = cx
            centerY = cy
        }
        pivotX = centerX
        pivotY = centerY
        scaleX = 0.75f
        scaleY = 0.75f
        alpha = 0f
        visibility = VISIBLE
        animate().alpha(1f).setDuration(140L).start()
        try {
            scaleSpring.start()
            scaleSpringY.start()
        } catch (e: Exception) {
            scaleX = 1f
            scaleY = 1f
        }
        invalidate()
    }

    fun dismiss() {
        handler.removeCallbacks(longPress)
        visibility = GONE
        hoverIndex = -1
    }

    private fun sliceCenter(i: Int, out: FloatArray) {
        val angle = Math.toRadians(-90.0 + i * 60.0)
        out[0] = centerX + (cos(angle) * ringRadius).toFloat()
        out[1] = centerY + (sin(angle) * ringRadius).toFloat()
    }

    private fun sliceAt(x: Float, y: Float): Int {
        val p = FloatArray(2)
        for (i in 0 until SLICES) {
            sliceCenter(i, p)
            if (hypot(x - p[0], y - p[1]) <= sliceRadius * 1.25f) return i
        }
        return -1
    }

    /** Flick direction: the slice the finger points at from the centre. */
    private fun sliceByDirection(x: Float, y: Float): Int {
        val dx = x - centerX
        val dy = y - centerY
        if (hypot(dx, dy) < ringRadius * 0.35f) return -1
        val deg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble()))
        var best = -1
        var bestDiff = 360f
        for (i in 0 until SLICES) {
            val target = -90.0 + i * 60.0
            var diff = Math.abs(((deg - target + 540.0) % 360.0) - 180.0).toFloat()
            if (diff < bestDiff) {
                bestDiff = diff
                best = i
            }
        }
        return if (bestDiff <= 30f) best else -1
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawCircle(centerX, centerY, wheelRadius, wheelPaint)
        canvas.drawCircle(centerX, centerY, wheelRadius, borderPaint)

        val p = FloatArray(2)
        for (i in 0 until SLICES) {
            sliceCenter(i, p)
            val hovered = i == hoverIndex
            val radius = if (hovered) sliceRadius * 1.08f else sliceRadius
            canvas.drawCircle(p[0], p[1], radius, if (hovered) sliceActivePaint else slicePaint)
            canvas.drawCircle(p[0], p[1], radius, borderPaint)
            // Label: first word(s), wrapped to two lines.
            val label = actions[i]
            val parts = label.split(" ")
            val line1 = parts.getOrElse(0) { "" }
            val line2 = parts.drop(1).joinToString(" ")
            canvas.drawText(line1, p[0], p[1] + (if (line2.isEmpty()) 3f else -2f) * density, labelPaint)
            if (line2.isNotEmpty()) {
                canvas.drawText(line2, p[0], p[1] + 9f * density, labelPaint)
            }
        }
        // Centre dot
        canvas.drawCircle(centerX, centerY, 8f * density, slicePaint)
        canvas.drawCircle(centerX, centerY, 8f * density, borderPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                hoverIndex = sliceAt(event.x, event.y)
                handler.removeCallbacks(longPress)
                // Only a finger that lands on a slice and stays still can open the picker.
                if (hoverIndex >= 0) handler.postDelayed(longPress, 700L)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                // Any real movement cancels the long-press timer, so sweeping around
                // the wheel never triggers the QuickMenu Shortcut modal.
                if (hypot(event.x - downX, event.y - downY) > longPressSlop) {
                    handler.removeCallbacks(longPress)
                }
                var idx = sliceAt(event.x, event.y)
                if (idx < 0) idx = sliceByDirection(event.x, event.y)
                if (idx != hoverIndex) {
                    hoverIndex = idx
                    if (idx >= 0) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                handler.removeCallbacks(longPress)
                var index = hoverIndex
                if (index < 0) index = sliceAt(event.x, event.y)
                if (index < 0) index = sliceByDirection(event.x, event.y)
                if (index >= 0) {
                    val action = actions[index]
                    dismiss()
                    onAction?.invoke(action)
                } else if (hypot(event.x - centerX, event.y - centerY) > wheelRadius) {
                    dismiss()
                    onDismiss?.invoke()
                }
                hoverIndex = -1
                invalidate()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longPress)
                hoverIndex = -1
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        handler.removeCallbacks(longPress)
    }
}
