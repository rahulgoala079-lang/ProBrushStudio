package com.probrush.studio

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator

/**
 * Procreate-style eyedropper loupe.
 *
 * An 84dp dual-ring loupe that floats 60dp above the finger:
 *  - the thick 12dp outer ring shows the live sampled colour on its top half and the
 *    previous active colour on its bottom half, split by a 1.5dp hairline,
 *  - the centre shows a magnified patch of the canvas with a crosshair on the exact
 *    pixel being sampled.
 *
 * On release the loupe scales down over 150ms.
 */
class EyedropperOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private companion object {
        const val DIAMETER_DP = 84f
        const val RING_STROKE_DP = 12f
        const val OFFSET_DP = 60f
    }

    private val density = resources.displayMetrics.density
    private val outerRadius = DIAMETER_DP * 0.5f * density
    private val ringStroke = RING_STROKE_DP * density
    private val ringCenterRadius = outerRadius - ringStroke * 0.5f
    private val innerRadius = outerRadius - ringStroke
    private val offsetY = OFFSET_DP * density

    /** Live sampled colour (top half of the ring). */
    var sampledColor: Int = Color.WHITE
        set(value) {
            field = value
            if (shown) invalidate()
        }

    /** Previously active colour (bottom half of the ring). */
    var previousColor: Int = Color.BLACK
        set(value) {
            field = value
            if (shown) invalidate()
        }

    private var patch: Bitmap? = null
    private var shown = false
    private var touchX = 0f
    private var touchY = 0f
    private var scale = 1f
    private var alpha = 1f
    private var dismissAnimator: ValueAnimator? = null

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ringStroke
    }
    private val hairDark = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
        color = Color.argb(160, 0, 0, 0)
    }
    private val hairLight = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        color = Color.WHITE
    }
    private val patchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        isFilterBitmap = false
    }
    private val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = Color.WHITE
        strokeCap = Paint.Cap.ROUND
    }
    private val crossShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f * density
        color = Color.argb(150, 0, 0, 0)
        strokeCap = Paint.Cap.ROUND
    }
    private val clip = Path()
    private val rect = RectF()

    /** Shows the loupe above ([x], [y]) — the finger stays clear of the view. */
    fun show(x: Float, y: Float) {
        dismissAnimator?.cancel()
        touchX = x
        touchY = y
        if (!shown) {
            shown = true
            scale = 1f
            alpha = 1f
        }
        invalidate()
    }

    /** A new magnified patch for the centre of the loupe. */
    fun setPatch(bitmap: Bitmap) {
        patch = bitmap
        if (shown) invalidate()
    }

    /** Scales the loupe down and fades it out over 150ms. */
    fun dismiss() {
        if (!shown) return
        dismissAnimator?.cancel()
        val animator = ValueAnimator.ofFloat(0f, 1f)
        animator.duration = 150L
        animator.interpolator = DecelerateInterpolator()
        animator.addUpdateListener { animation ->
            val t = animation.animatedValue as Float
            scale = 1f - 0.35f * t
            alpha = 1f - t
            invalidate()
        }
        animator.start()
        dismissAnimator = animator
    }

    /** Immediately hides the loupe (used when the activity pauses). */
    fun hideNow() {
        dismissAnimator?.cancel()
        shown = false
        scale = 1f
        alpha = 1f
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!shown) return

        val cx = touchX
        val cy = touchY - offsetY

        canvas.save()
        canvas.scale(scale, scale, cx, cy)
        canvas.saveLayerAlpha(cx - outerRadius - 4f, cy - outerRadius - 4f,
            cx + outerRadius + 4f, cy + outerRadius + 4f, (alpha * 255f).toInt())

        // Dual-colour ring: top half sampled, bottom half previous.
        rect.set(
            cx - ringCenterRadius, cy - ringCenterRadius,
            cx + ringCenterRadius, cy + ringCenterRadius
        )
        ringPaint.color = sampledColor
        canvas.drawArc(rect, 180f, 180f, false, ringPaint)
        ringPaint.color = previousColor
        canvas.drawArc(rect, 0f, 180f, false, ringPaint)

        // Centre: magnified canvas patch, clipped to the inner disc.
        clip.reset()
        clip.addCircle(cx, cy, innerRadius, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clip)
        val bmp = patch
        if (bmp != null) {
            rect.set(cx - innerRadius, cy - innerRadius, cx + innerRadius, cy + innerRadius)
            canvas.drawBitmap(bmp, null, rect, patchPaint)
        } else {
            canvas.drawColor(sampledColor)
        }
        canvas.restore()

        // Hairline between the two halves.
        val lineHalf = ringCenterRadius + ringStroke * 0.5f
        canvas.drawLine(cx - lineHalf, cy, cx + lineHalf, cy, hairDark)
        canvas.drawLine(cx - lineHalf, cy, cx + lineHalf, cy, hairLight)

        // Crosshair on the sampled pixel.
        val arm = 7f * density
        canvas.drawLine(cx - arm, cy, cx + arm, cy, crossShadow)
        canvas.drawLine(cx, cy - arm, cx, cy + arm, crossShadow)
        canvas.drawLine(cx - arm, cy, cx + arm, cy, crossPaint)
        canvas.drawLine(cx, cy - arm, cx, cy + arm, crossPaint)

        canvas.restore()

        if (alpha <= 0f) {
            shown = false
            scale = 1f
            alpha = 1f
        }
        canvas.restore()
    }
}
