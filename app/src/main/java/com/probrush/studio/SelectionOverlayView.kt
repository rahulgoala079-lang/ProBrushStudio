package com.probrush.studio

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

/**
 * Overlay that draws the selection: animated marching-ants border, the blue transform
 * bounding box with 8 resize handles + a rotation handle, and the in-progress lasso /
 * rectangle marquee while the user is still dragging.
 */
class SelectionOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    /** The canvas view that owns the camera, the selection and the in-progress draft. */
    var source: CanvasGLSurfaceView? = null

    private val density = resources.displayMetrics.density
    private val handleSize = 12f * density
    private val handleRadius = 6f * density

    private val antsCyan = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.4f * density
        color = Color.parseColor("#FF38BDF8")
        pathEffect = DashPathEffect(floatArrayOf(9f * density, 7f * density), 0f)
    }
    private val antsWhite = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.4f * density
        color = Color.WHITE
        pathEffect = DashPathEffect(floatArrayOf(9f * density, 7f * density), 9f * density)
    }
    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        color = Color.parseColor("#FF38BDF8")
    }
    private val handleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }
    private val handleStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        color = Color.parseColor("#FF38BDF8")
    }
    private val draftPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = Color.parseColor("#FF38BDF8")
    }

    private val path = Path()
    private val screenPoint = FloatArray(2)
    private val handleCanvas = FloatArray(18)
    private val handleScreen = FloatArray(18)
    private val cornerScreen = FloatArray(8)
    private val rectF = RectF()

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val view = source ?: return
        val cam = view.camera
        val sel = view.selection

        // ---- in-progress draft -------------------------------------------------
        val draft = view.draftPoints
        val draftCount = view.draftCount
        val draftIsRect = view.draftIsRect
        if (draft.isNotEmpty() && draftCount >= 2) {
            path.reset()
            canvasToScreen(draft[0], draft[1], cam, screenPoint)
            path.moveTo(screenPoint[0], screenPoint[1])
            if (draftIsRect) {
                val l = minOf(draft[0], draft[(draftCount - 1) * 2])
                val r = maxOf(draft[0], draft[(draftCount - 1) * 2])
                val t = minOf(draft[1], draft[(draftCount - 1) * 2 + 1])
                val b = maxOf(draft[1], draft[(draftCount - 1) * 2 + 1])
                canvasToScreen(l, t, cam, screenPoint)
                path.moveTo(screenPoint[0], screenPoint[1])
                canvasToScreen(r, t, cam, screenPoint)
                path.lineTo(screenPoint[0], screenPoint[1])
                canvasToScreen(r, b, cam, screenPoint)
                path.lineTo(screenPoint[0], screenPoint[1])
                canvasToScreen(l, b, cam, screenPoint)
                path.lineTo(screenPoint[0], screenPoint[1])
                path.close()
            } else {
                for (i in 1 until draftCount) {
                    canvasToScreen(draft[i * 2], draft[i * 2 + 1], cam, screenPoint)
                    path.lineTo(screenPoint[0], screenPoint[1])
                }
                path.close()
            }
            canvas.drawPath(path, draftPaint)
        }

        if (!sel.active) return

        // ---- marching ants around the (transformed) outline --------------------
        path.reset()
        val tmp = FloatArray(2)
        for (i in 0 until sel.outlineCount) {
            sel.applyTransform(sel.outline[i * 2], sel.outline[i * 2 + 1], tmp)
            canvasToScreen(tmp[0], tmp[1], cam, screenPoint)
            if (i == 0) path.moveTo(screenPoint[0], screenPoint[1])
            else path.lineTo(screenPoint[0], screenPoint[1])
        }
        path.close()

        val phase = (System.currentTimeMillis() % 4000L).toFloat() / 4000f * 16f * density
        antsCyan.pathEffect = DashPathEffect(floatArrayOf(9f * density, 7f * density), phase)
        antsWhite.pathEffect = DashPathEffect(floatArrayOf(9f * density, 7f * density), phase + 9f * density)
        canvas.drawPath(path, antsCyan)
        canvas.drawPath(path, antsWhite)

        // ---- transform bounding box + handles ----------------------------------
        if (sel.transforming) {
            val corners = floatArrayOf(
                sel.left, sel.top, sel.right, sel.top,
                sel.right, sel.bottom, sel.left, sel.bottom
            )
            for (i in 0 until 4) {
                sel.applyTransform(corners[i * 2], corners[i * 2 + 1], tmp)
                canvasToScreen(tmp[0], tmp[1], cam, screenPoint)
                cornerScreen[i * 2] = screenPoint[0]
                cornerScreen[i * 2 + 1] = screenPoint[1]
            }
            path.reset()
            path.moveTo(cornerScreen[0], cornerScreen[1])
            path.lineTo(cornerScreen[2], cornerScreen[3])
            path.lineTo(cornerScreen[4], cornerScreen[5])
            path.lineTo(cornerScreen[6], cornerScreen[7])
            path.close()
            canvas.drawPath(path, boxPaint)

            sel.handlePositions(handleCanvas)
            for (i in 0 until 9) {
                canvasToScreen(handleCanvas[i * 2], handleCanvas[i * 2 + 1], cam, screenPoint)
                handleScreen[i * 2] = screenPoint[0]
                handleScreen[i * 2 + 1] = screenPoint[1]
            }
            // connector to the rotation handle
            canvas.drawLine(
                handleScreen[8], handleScreen[9],
                handleScreen[16], handleScreen[17], boxPaint
            )
            for (i in 0 until 8) {
                val hx = handleScreen[i * 2]
                val hy = handleScreen[i * 2 + 1]
                rectF.set(hx - handleSize / 2f, hy - handleSize / 2f, hx + handleSize / 2f, hy + handleSize / 2f)
                canvas.drawRoundRect(rectF, 3f * density, 3f * density, handleFill)
                canvas.drawRoundRect(rectF, 3f * density, 3f * density, handleStroke)
            }
            // rotation handle
            canvas.drawCircle(handleScreen[16], handleScreen[17], handleRadius, handleFill)
            canvas.drawCircle(handleScreen[16], handleScreen[17], handleRadius, handleStroke)

            // Distort / Warp: 4x4 control-point mesh over the floating selection.
            if (sel.warpMode != 0) {
                for (row in 0 until 4) {
                    for (col in 0 until 4) {
                        val idx = (row * 4 + col) * 2
                        canvasToScreen(sel.meshPoints[idx], sel.meshPoints[idx + 1], cam, screenPoint)
                        meshScreen[(row * 4 + col) * 2] = screenPoint[0]
                        meshScreen[(row * 4 + col) * 2 + 1] = screenPoint[1]
                    }
                }
                for (row in 0 until 4) {
                    for (col in 0 until 4) {
                        val i = (row * 4 + col) * 2
                        if (col < 3) {
                            val j = (row * 4 + col + 1) * 2
                            canvas.drawLine(meshScreen[i], meshScreen[i + 1], meshScreen[j], meshScreen[j + 1], meshPaint)
                        }
                        if (row < 3) {
                            val j = ((row + 1) * 4 + col) * 2
                            canvas.drawLine(meshScreen[i], meshScreen[i + 1], meshScreen[j], meshScreen[j + 1], meshPaint)
                        }
                    }
                }
                for (i in 0 until 16) {
                    val hx = meshScreen[i * 2]
                    val hy = meshScreen[i * 2 + 1]
                    val r = if (sel.warpMode == 1 && (i == 0 || i == 3 || i == 12 || i == 15)) {
                        handleRadius
                    } else {
                        handleRadius * 0.7f
                    }
                    canvas.drawCircle(hx, hy, r, handleFill)
                    canvas.drawCircle(hx, hy, r, handleStroke)
                }
            }
        }

        // Magnetic snap guides (golden lines across the canvas).
        if (view.snapGuideX >= 0f) {
            canvasToScreen(view.snapGuideX, 0f, cam, screenPoint)
            val x = screenPoint[0]
            canvasToScreen(view.snapGuideX, cam.canvasHeight, cam, screenPoint)
            canvas.drawLine(x, 0f, x, height.toFloat(), guidePaint)
        }
        if (view.snapGuideY >= 0f) {
            canvasToScreen(0f, view.snapGuideY, cam, screenPoint)
            val y = screenPoint[1]
            canvasToScreen(cam.canvasWidth, view.snapGuideY, cam, screenPoint)
            canvas.drawLine(0f, y, width.toFloat(), y, guidePaint)
        }

        // Keep the ants marching while a selection is on screen.
        postInvalidateOnAnimation()
    }

    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        color = android.graphics.Color.parseColor("#FFFFD60A")
    }

    private val meshScreen = FloatArray(32)
    private val meshPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
        color = android.graphics.Color.parseColor("#990A84FF")
    }

    private fun canvasToScreen(x: Float, y: Float, cam: Camera2D, out: FloatArray) {
        cam.canvasToScreen(x, y, out)
    }
}
