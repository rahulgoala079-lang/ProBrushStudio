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
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Floating Reference Companion card.
 *
 * A draggable, resizable dark card with two modes:
 *  - CANVAS: live mini overview of the whole artwork (bitmap pushed by the renderer).
 *  - IMAGE:  a reference photo with pinch-zoom / pan inside the card and a tap
 *            eyedropper that reports the pixel colour under the finger.
 *
 * Everything (title bar, mode pill, close button, content, resize grip) is drawn by
 * this view; touches are handled by hit-testing the regions.
 */
class ReferenceWindowView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    companion object {
        const val MODE_CANVAS = 0
        const val MODE_IMAGE = 1
        const val DRAG_NONE = 0
        const val DRAG_MOVE = 1
        const val DRAG_RESIZE = 2
        const val DRAG_CONTENT = 3
        const val DRAG_CLOSE = 4
        const val DRAG_MODE = 5
    }

    var mode: Int = MODE_CANVAS
        set(value) {
            field = value
            invalidate()
        }

    var canvasBitmap: Bitmap? = null
        set(value) {
            field = value
            invalidate()
        }

    var imageBitmap: Bitmap? = null
        set(value) {
            field = value
            resetImageTransform()
            invalidate()
        }

    var onClose: (() -> Unit)? = null
    var onPickImage: (() -> Unit)? = null
    var onColorPicked: ((Int) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val cardRadius = 16f * density
    private val titleHeight = 30f * density

    private var cardX = -1f
    private var cardY = -1f
    private var cardW = 210f * density
    private var cardH = 250f * density

    // image pan / zoom inside the content rect
    private var imgScale = 1f
    private var imgTx = 0f
    private var imgTy = 0f

    private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F21E1E20") }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = Color.parseColor("#FF2C2C2E")
    }
    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFECECF0")
        textSize = 10f * density
    }
    private val dimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#99ECECF0")
        textSize = 10f * density
        textAlign = Paint.Align.CENTER
    }
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#333A7BD5") }
    private val pillTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF4DA3FF")
        textSize = 9f * density
        textAlign = Paint.Align.CENTER
    }
    private val closePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * density
        color = Color.parseColor("#FFECECF0")
    }
    private val gripPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
        color = Color.parseColor("#66ECECF0")
    }
    private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val contentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FF16161A") }

    private val rectF = RectF()
    private val contentRect = RectF()
    private val closeCenter = FloatArray(2)
    private val pillRect = RectF()
    private val gripRect = RectF()

    // touch state
    private var dragMode = DRAG_NONE
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var startCardX = 0f
    private var startCardY = 0f
    private var startCardW = 0f
    private var startCardH = 0f
    private var pinchStartDist = 0f
    private var pinchStartScale = 1f
    private var downTime = 0L
    private var moved = false

    private val slop = 8f * density

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (cardX < 0f) {
            cardX = (w - cardW - 12f * density).coerceAtLeast(8f * density)
            cardY = 96f * density
        }
    }

    fun toggleMode() {
        mode = if (mode == MODE_CANVAS) MODE_IMAGE else MODE_CANVAS
    }

    private fun resetImageTransform() {
        imgScale = 1f
        imgTx = 0f
        imgTy = 0f
    }

    private fun layoutRegions() {
        closeCenter[0] = cardX + cardW - 16f * density
        closeCenter[1] = cardY + titleHeight * 0.5f
        pillRect.set(cardX + 78f * density, cardY + 6f * density, cardX + 78f * density + 54f * density, cardY + titleHeight - 6f * density)
        contentRect.set(cardX + 8f * density, cardY + titleHeight, cardX + cardW - 8f * density, cardY + cardH - 8f * density)
        gripRect.set(cardX + cardW - 26f * density, cardY + cardH - 26f * density, cardX + cardW, cardY + cardH)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (cardX < 0f) return
        layoutRegions()

        // card
        rectF.set(cardX, cardY, cardX + cardW, cardY + cardH)
        canvas.drawRoundRect(rectF, cardRadius, cardRadius, cardPaint)
        canvas.drawRoundRect(rectF, cardRadius, cardRadius, borderPaint)

        // title
        val title = if (mode == MODE_CANVAS) "Reference · Canvas" else "Reference · Image"
        canvas.drawText(title, cardX + 10f * density, cardY + titleHeight * 0.68f, titlePaint)

        // mode pill
        canvas.drawRoundRect(pillRect, 8f * density, 8f * density, pillPaint)
        canvas.drawText(
            if (mode == MODE_CANVAS) "Canvas" else "Image",
            pillRect.centerX(),
            pillRect.centerY() + 3f * density,
            pillTextPaint
        )

        // close ✕
        val cr = 4.5f * density
        canvas.drawLine(closeCenter[0] - cr, closeCenter[1] - cr, closeCenter[0] + cr, closeCenter[1] + cr, closePaint)
        canvas.drawLine(closeCenter[0] - cr, closeCenter[1] + cr, closeCenter[0] + cr, closeCenter[1] - cr, closePaint)

        // content
        canvas.save()
        canvas.clipRect(contentRect)
        canvas.drawRect(contentRect, contentPaint)
        if (mode == MODE_CANVAS) {
            val bmp = canvasBitmap
            if (bmp != null) {
                val side = min(contentRect.width(), contentRect.height())
                val left = contentRect.centerX() - side * 0.5f
                val top = contentRect.centerY() - side * 0.5f
                rectF.set(left, top, left + side, top + side)
                canvas.drawBitmap(bmp, null, rectF, imagePaint)
            } else {
                canvas.drawText("Live canvas overview", contentRect.centerX(), contentRect.centerY(), dimPaint)
            }
        } else {
            val bmp = imageBitmap
            if (bmp != null) {
                val left = contentRect.left + imgTx
                val top = contentRect.top + imgTy
                rectF.set(left, top, left + bmp.width * imgScale, top + bmp.height * imgScale)
                canvas.drawBitmap(bmp, null, rectF, imagePaint)
            } else {
                canvas.drawText("Tap to pick a photo", contentRect.centerX(), contentRect.centerY(), dimPaint)
            }
        }
        canvas.restore()

        // resize grip (three diagonal lines in the corner)
        val gx = cardX + cardW - 6f * density
        val gy = cardY + cardH - 6f * density
        for (i in 0..2) {
            val off = (i + 1) * 5f * density
            canvas.drawLine(gx - off, gy, gx, gy - off, gripPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (cardX < 0f) return false
        layoutRegions()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                lastX = event.x
                lastY = event.y
                downTime = System.currentTimeMillis()
                moved = false
                dragMode = when {
                    hypot(event.x - closeCenter[0], event.y - closeCenter[1]) <= 18f * density -> DRAG_CLOSE
                    pillRect.contains(event.x, event.y) -> DRAG_MODE
                    gripRect.contains(event.x, event.y) -> DRAG_RESIZE
                    event.y >= cardY && event.y <= cardY + titleHeight &&
                        event.x >= cardX && event.x <= cardX + cardW -> DRAG_MOVE
                    contentRect.contains(event.x, event.y) -> DRAG_CONTENT
                    else -> DRAG_NONE
                }
                startCardX = cardX
                startCardY = cardY
                startCardW = cardW
                startCardH = cardH
                return dragMode != DRAG_NONE
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (dragMode == DRAG_CONTENT && event.pointerCount >= 2) {
                    pinchStartDist = hypot(event.getX(1) - event.getX(0), event.getY(1) - event.getY(0))
                    pinchStartScale = imgScale
                    moved = true
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (hypot(event.x - downX, event.y - downY) > slop) moved = true
                when (dragMode) {
                    DRAG_MOVE -> {
                        cardX = (startCardX + event.x - downX).coerceIn(-cardW * 0.5f, width - 40f * density)
                        cardY = (startCardY + event.y - downY).coerceIn(0f, height - 60f * density)
                        invalidate()
                    }
                    DRAG_RESIZE -> {
                        cardW = (startCardW + event.x - downX).coerceIn(140f * density, width * 0.7f)
                        cardH = (startCardH + event.y - downY).coerceIn(160f * density, height * 0.7f)
                        invalidate()
                    }
                    DRAG_CONTENT -> {
                        if (event.pointerCount >= 2) {
                            val d = hypot(event.getX(1) - event.getX(0), event.getY(1) - event.getY(0))
                            if (pinchStartDist > 1f) {
                                imgScale = (pinchStartScale * d / pinchStartDist).coerceIn(0.2f, 12f)
                            }
                        } else if (mode == MODE_IMAGE) {
                            imgTx += event.x - lastX
                            imgTy += event.y - lastY
                        }
                        lastX = event.x
                        lastY = event.y
                        invalidate()
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                val quickTap = !moved && System.currentTimeMillis() - downTime < 300
                when (dragMode) {
                    DRAG_CLOSE -> onClose?.invoke()
                    DRAG_MODE -> {
                        if (mode == MODE_CANVAS) {
                            mode = MODE_IMAGE
                            if (imageBitmap == null) onPickImage?.invoke()
                        } else {
                            mode = MODE_CANVAS
                        }
                    }
                    DRAG_CONTENT -> if (quickTap && mode == MODE_IMAGE) sampleColor(event.x, event.y)
                    else -> Unit
                }
                dragMode = DRAG_NONE
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                dragMode = DRAG_NONE
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    /** Eyedropper: reads the pixel of the reference photo under the finger. */
    private fun sampleColor(sx: Float, sy: Float) {
        val bmp = imageBitmap ?: return
        val px = ((sx - contentRect.left - imgTx) / imgScale).toInt()
        val py = ((sy - contentRect.top - imgTy) / imgScale).toInt()
        if (px < 0 || py < 0 || px >= bmp.width || py >= bmp.height) return
        val c = bmp.getPixel(px, py)
        onColorPicked?.invoke(c)
    }

}
