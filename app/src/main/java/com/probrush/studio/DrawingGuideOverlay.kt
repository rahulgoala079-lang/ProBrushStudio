package com.probrush.studio

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/** Non-destructive guide types drawn over the viewport. */
enum class GuideType(val label: String) {
    NONE("Off"),
    GRID("2D Grid"),
    ISOMETRIC("Isometric"),
    PERSPECTIVE("Perspective")
}

/**
 * Zoom-aware drawing guides: 2D grid, 30/150 degree isometric grid and 1-point
 * perspective with a draggable vanishing point. Everything is drawn in canvas
 * coordinates through the camera matrix, so the lines stay glued to the artwork while
 * panning, zooming and rotating — and they are a screen-space overlay, never part of a
 * layer FBO or the exported PNG.
 */
class DrawingGuideOverlay @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var camera: Camera2D? = null

    var type: GuideType = GuideType.NONE
        set(value) {
            field = value
            invalidate()
        }

    /** Grid / isometric spacing in canvas pixels. */
    var gridSize: Float = 256f
        set(value) {
            field = value.coerceIn(32f, 1024f)
            invalidate()
        }

    var opacity: Float = 0.55f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    var color: Int = Color.parseColor("#FF38BDF8")
        set(value) {
            field = value
            invalidate()
        }

    /** Vanishing point of the 1-point perspective guide (canvas pixels). */
    var vanishingX: Float = 1024f
    var vanishingY: Float = 1024f

    /** True while the guide editor is open: dragging moves the vanishing point. */
    var editable: Boolean = false

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val markerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val clipPath = Path()
    private val screenMatrix = Matrix()
    private val viewMatrix = FloatArray(16)
    private val screenPoint = FloatArray(2)
    private val canvasPoint = FloatArray(2)

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (type == GuideType.NONE) return
        val cam = camera ?: return
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val scale = cam.currentScale().coerceAtLeast(0.01f)
        paint.strokeWidth = 1.2f * density / scale
        paint.color = Color.argb(
            (opacity * 255f).toInt().coerceIn(0, 255),
            Color.red(color), Color.green(color), Color.blue(color)
        )

        // Canvas quad on screen, used as the clip region.
        clipPath.reset()
        cam.canvasToScreen(0f, 0f, screenPoint)
        clipPath.moveTo(screenPoint[0], screenPoint[1])
        cam.canvasToScreen(Camera2D.CANVAS_SIZE.toFloat(), 0f, screenPoint)
        clipPath.lineTo(screenPoint[0], screenPoint[1])
        cam.canvasToScreen(Camera2D.CANVAS_SIZE.toFloat(), Camera2D.CANVAS_SIZE.toFloat(), screenPoint)
        clipPath.lineTo(screenPoint[0], screenPoint[1])
        cam.canvasToScreen(0f, Camera2D.CANVAS_SIZE.toFloat(), screenPoint)
        clipPath.lineTo(screenPoint[0], screenPoint[1])
        clipPath.close()

        buildScreenMatrix(cam, w, h)

        canvas.save()
        canvas.clipPath(clipPath)
        canvas.concat(screenMatrix)

        when (type) {
            GuideType.GRID -> drawGrid(canvas)
            GuideType.ISOMETRIC -> drawIsometric(canvas)
            GuideType.PERSPECTIVE -> drawPerspective(canvas)
            GuideType.NONE -> Unit
        }

        canvas.restore()

        if (type == GuideType.PERSPECTIVE) drawVanishingPointMarker(canvas, cam)
    }

    /** canvas pixels -> screen pixels (camera view matrix + NDC to screen). */
    private fun buildScreenMatrix(cam: Camera2D, w: Float, h: Float) {
        cam.buildViewMatrix(viewMatrix)
        val w2 = w * 0.5f
        val h2 = h * 0.5f
        val a = viewMatrix[0] * w2
        val b = viewMatrix[4] * w2
        val c = viewMatrix[12] * w2 + w2
        val d = -viewMatrix[1] * h2
        val e = -viewMatrix[5] * h2
        val f = h2 - viewMatrix[13] * h2
        screenMatrix.setValues(floatArrayOf(a, b, c, d, e, f, 0f, 0f, 1f))
    }

    private fun drawGrid(canvas: Canvas) {
        val size = Camera2D.CANVAS_SIZE.toFloat()
        var x = 0f
        while (x <= size) {
            canvas.drawLine(x, 0f, x, size, paint)
            x += gridSize
        }
        var y = 0f
        while (y <= size) {
            canvas.drawLine(0f, y, size, y, paint)
            y += gridSize
        }
    }

    private fun drawIsometric(canvas: Canvas) {
        val size = Camera2D.CANVAS_SIZE.toFloat()
        val slope = tan(Math.toRadians(30.0)).toFloat()   // 0.577
        val span = size * slope
        var c = -span
        while (c <= size + span) {
            canvas.drawLine(0f, c, size, c + span, paint)
            canvas.drawLine(0f, c + span, size, c, paint)
            c += gridSize
        }
    }

    private fun drawPerspective(canvas: Canvas) {
        val reach = Camera2D.CANVAS_SIZE * 1.6f
        val rays = 32
        for (i in 0 until rays) {
            val a = i.toDouble() / rays * Math.PI * 2.0
            val ex = vanishingX + (cos(a) * reach).toFloat()
            val ey = vanishingY + (sin(a) * reach).toFloat()
            canvas.drawLine(vanishingX, vanishingY, ex, ey, paint)
        }
    }

    private fun drawVanishingPointMarker(canvas: Canvas, cam: Camera2D) {
        cam.canvasToScreen(vanishingX, vanishingY, screenPoint)
        val r = 9f * density
        markerPaint.strokeWidth = 2f * density
        markerPaint.color = Color.WHITE
        canvas.drawCircle(screenPoint[0], screenPoint[1], r, markerPaint)
        canvas.drawLine(screenPoint[0] - r * 1.6f, screenPoint[1], screenPoint[0] + r * 1.6f, screenPoint[1], markerPaint)
        canvas.drawLine(screenPoint[0], screenPoint[1] - r * 1.6f, screenPoint[0], screenPoint[1] + r * 1.6f, markerPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!editable || type != GuideType.PERSPECTIVE) return false
        val cam = camera ?: return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                cam.screenToCanvas(event.x, event.y, canvasPoint)
                vanishingX = canvasPoint[0].coerceIn(0f, Camera2D.CANVAS_SIZE.toFloat())
                vanishingY = canvasPoint[1].coerceIn(0f, Camera2D.CANVAS_SIZE.toFloat())
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> return true
        }
        return false
    }
}
