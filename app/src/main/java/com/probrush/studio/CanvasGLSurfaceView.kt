package com.probrush.studio

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.animation.OvershootInterpolator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 2D camera for the canvas: an orthographic view centred on [centerX]/[centerY]
 * (canvas pixels), scaled by [zoom] and rotated by [rotation] (radians).
 *
 * Canvas -> screen:   screen = screenCentre + R(rotation) * (canvas - centre) * scale
 * where scale = fitScale * zoom.
 *
 * All fields are volatile because the UI thread moves the camera and reads it back
 * for unprojection while the GL thread builds the view matrix from it.
 */
class Camera2D {

    companion object {
        /** Canvas edge in pixels. */
        const val CANVAS_SIZE = 2048
        const val MIN_ZOOM = 0.25f
        const val MAX_ZOOM = 24f
    }

    @Volatile var canvasWidth: Float = CANVAS_SIZE.toFloat()
    @Volatile var canvasHeight: Float = CANVAS_SIZE.toFloat()
    @Volatile var centerX: Float = CANVAS_SIZE * 0.5f
    @Volatile var centerY: Float = CANVAS_SIZE * 0.5f
    @Volatile var zoom: Float = 1f
    @Volatile var rotation: Float = 0f
    @Volatile var viewportWidth: Int = 1
    @Volatile var viewportHeight: Int = 1

    private val tmpA = FloatArray(16)
    private val tmpB = FloatArray(16)
    private val ndcFromScreen = FloatArray(16)
    private val inverse = FloatArray(16)
    private val scratch = FloatArray(16)
    private val anchor = FloatArray(2)

    /** Scale that makes the whole canvas fit the viewport at zoom = 1. */
    fun fitScale(): Float =
        min(viewportWidth.toFloat() / canvasWidth, viewportHeight.toFloat() / canvasHeight)

    /** Canvas pixels -> screen pixels. */
    fun currentScale(): Float = fitScale() * zoom

    /** Puts the whole canvas in view, unrotated. */
    fun reset() {
        centerX = canvasWidth * 0.5f
        centerY = canvasHeight * 0.5f
        zoom = 1f
        rotation = 0f
    }

    /**
     * Builds the 4x4 matrix that maps canvas pixels to NDC (y flipped for the screen).
     * This is the matrix the screen quad is drawn with.
     */
    @Synchronized
    fun buildViewMatrix(out: FloatArray) {
        val s = currentScale()

        // Screen pixels: T(screen centre) * R * S * T(-camera centre)
        Matrix.setIdentityM(tmpA, 0)
        Matrix.translateM(tmpA, 0, viewportWidth * 0.5f, viewportHeight * 0.5f, 0f)
        Matrix.rotateM(tmpA, 0, rotation * 180f / PI.toFloat(), 0f, 0f, 1f)
        Matrix.scaleM(tmpA, 0, s, s, 1f)
        Matrix.translateM(tmpA, 0, -centerX, -centerY, 0f)

        // Screen pixels -> NDC (x right, y down -> NDC y up).
        ndcFromScreen.fill(0f)
        ndcFromScreen[0] = 2f / viewportWidth
        ndcFromScreen[5] = -2f / viewportHeight
        ndcFromScreen[10] = 1f
        ndcFromScreen[12] = -1f
        ndcFromScreen[13] = 1f
        ndcFromScreen[15] = 1f

        Matrix.multiplyMM(out, 0, ndcFromScreen, 0, tmpA, 0)
    }

    /**
     * Inverse-matrix mapping from screen coordinates to canvas coordinates.
     * The result is written to [out] as `[canvasX, canvasY]`.
     */
    @Synchronized
    fun screenToCanvas(screenX: Float, screenY: Float, out: FloatArray) {
        buildViewMatrix(scratch)
        if (!Matrix.invertM(inverse, 0, scratch, 0)) {
            out[0] = centerX
            out[1] = centerY
            return
        }
        val ndcX = screenX / viewportWidth * 2f - 1f
        val ndcY = 1f - screenY / viewportHeight * 2f
        out[0] = inverse[0] * ndcX + inverse[4] * ndcY + inverse[12]
        out[1] = inverse[1] * ndcX + inverse[5] * ndcY + inverse[13]
    }

    /** Maps a canvas pixel position to screen pixels (used by the selection overlay). */
    @Synchronized
    fun canvasToScreen(canvasX: Float, canvasY: Float, out: FloatArray) {
        buildViewMatrix(scratch)
        val nx = scratch[0] * canvasX + scratch[4] * canvasY + scratch[12]
        val ny = scratch[1] * canvasX + scratch[5] * canvasY + scratch[13]
        out[0] = (nx + 1f) * 0.5f * viewportWidth
        out[1] = (1f - ny) * 0.5f * viewportHeight
    }

    /**
     * Applies a two-finger transform around a focal point.
     *
     * The canvas point that sat under [prevFocalX]/[prevFocalY] is kept under
     * [focalX]/[focalY] after zooming by [zoomFactor] and rotating by [angleDelta].
     */
    @Synchronized
    fun applyGesture(
        prevFocalX: Float,
        prevFocalY: Float,
        focalX: Float,
        focalY: Float,
        zoomFactor: Float,
        angleDelta: Float
    ) {
        screenToCanvas(prevFocalX, prevFocalY, anchor)

        val newZoom = (zoom * zoomFactor).coerceIn(MIN_ZOOM, MAX_ZOOM)
        val newRotation = rotation + angleDelta
        val s = fitScale() * newZoom

        // Where the anchor must sit relative to the screen centre now.
        val px = focalX - viewportWidth * 0.5f
        val py = focalY - viewportHeight * 0.5f
        val c = cos(newRotation)
        val sn = sin(newRotation)
        // R(-rotation) * p
        val rx = c * px + sn * py
        val ry = -sn * px + c * py

        zoom = newZoom
        rotation = newRotation
        centerX = anchor[0] - rx / s
        centerY = anchor[1] - ry / s
    }
}

/**
 * Full-screen OpenGL ES 3.0 surface that owns the touch / gesture handling.
 *
 *  - One finger draws. Input is read with historical samples and pressure, mapped to
 *    canvas space through the camera's inverse matrix, and turned into dabs by
 *    [StrokeInterpolator].
 *  - Two fingers pan, pinch-zoom and rotate around the focal point.
 *  - Two-finger tap = undo, three-finger tap = redo.
 *
 * All OpenGL work is handed to the render thread with `queueEvent`.
 */
class CanvasGLSurfaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : GLSurfaceView(context, attrs) {

    private companion object {
        const val MODE_NONE = 0
        const val MODE_PENDING = 1   // one finger down, not yet a stroke
        const val MODE_DRAW = 2
        const val MODE_GESTURE = 3
        const val MODE_EYEDROPPER = 4
        const val MODE_SHAPE_EDIT = 5
        const val MODE_SELECT_DRAFT = 6
        const val MODE_SELECT_TRANSFORM = 7
        const val MODE_LIQUIFY = 8
        const val QUICK_SHAPE_HOLD_MS = 350L
        const val MAX_STROKE_POINTS = 4000

        const val TAP_TIMEOUT_MS = 350L
        const val EYEDROPPER_LONG_PRESS_MS = 350L
    }

    val camera = Camera2D()
    val brush = BrushSettings()
    private var renderer = CanvasRenderer(camera, brush)
    private val assetLoader = BrushAssetLoader(context)
    private val interpolator = StrokeInterpolator(brush)

    /** Notified on the UI thread whenever undo/redo availability changes. */
    var onHistoryChanged: ((Boolean, Boolean) -> Unit)? = null

    /** Notified on the UI thread with a top-first layer snapshot after every change. */
    var onLayersChanged: ((List<LayerInfo>) -> Unit)? = null

    /** Notified on the UI thread with a fresh layer thumbnail (after a stroke ends). */
    var onThumbnail: ((Int, Bitmap) -> Unit)? = null

    /** Fired on the UI thread when a stroke starts (the HUD fades out). */
    var onStrokeStart: (() -> Unit)? = null

    /** Fired on the UI thread when the stroke ends (the HUD fades back in). */
    var onStrokeEnd: (() -> Unit)? = null

    /** Fired on the UI thread with the colour picked by the eyedropper. */
    var onColorPicked: ((Int) -> Unit)? = null

    /** Fired on the UI thread when the eyedropper touch has finished. */
    var onEyedropperFinished: (() -> Unit)? = null

    /** Fired on the UI thread with the finger position while the eyedropper is active. */
    var onEyedropperMove: ((Float, Float) -> Unit)? = null

    /** Fired on the UI thread when the eyedropper is triggered (button or long-press). */
    var onEyedropperStart: (() -> Unit)? = null

    /** Fired on the UI thread with the magnified patch around the eyedropper point. */
    var onLoupePatch: ((Bitmap) -> Unit)? = null

    /** Fired on the UI thread with the exported PNG bitmap. */
    var onExportReady: ((Bitmap) -> Unit)? = null

    /** Fired on the UI thread after a two-finger (undo) or three-finger (redo) tap. */
    var onQuickHistory: ((Boolean) -> Unit)? = null

    /** Fired on the UI thread with the QuickShape banner text ("Line Created", ...). */
    var onQuickShape: ((String) -> Unit)? = null

    /** Brush ASMR: stroke speed (0..1) and whether the brush is a textured medium. */
    var onBrushScratch: ((Float, Boolean) -> Unit)? = null

    /** Fired on the UI thread when four fingers tap the canvas (radial QuickMenu). */
    var onQuickMenu: ((Float, Float) -> Unit)? = null

    /** Fired on the UI thread when four fingers tap the canvas (full-screen mode). */
    var onFullScreenTap: (() -> Unit)? = null

    /** Magnetic guide lines shown by the selection overlay (canvas pixels, -1 = none). */
    var snapGuideX: Float = -1f
    var snapGuideY: Float = -1f

    /** Fired on the UI thread whenever the selection state / transform changes. */
    var onSelectionChanged: (() -> Unit)? = null

    /** Selection state (polygon, bounds, live transform). */
    val selection = SelectionManager()

    /** Fired on the UI thread with a fresh 256x256 overview of the artwork. */
    var onReferenceBitmap: ((Bitmap) -> Unit)? = null

    /** Fired on the UI thread with a 720x720 time-lapse keyframe. */
    var onTimeLapseFrame: ((Bitmap) -> Unit)? = null

    /** Fired on the UI thread with every layer bitmap + thumbnail for a project save. */
    var onProjectCaptured: ((List<LayerSaveData>, Bitmap, Int) -> Unit)? = null

    /** Fired on the UI thread with a 64x64 white-backed animation frame thumbnail. */
    var onFrameThumbnail: ((Int, Bitmap) -> Unit)? = null

    /** Fired on the UI thread with the active layer pixels for a ColorDrop fill. */
    var onColorDropPixels: ((IntArray, Int, Int) -> Unit)? = null

    // ---- text tool transform -------------------------------------------------
    /** True while the text tool owns the canvas touches. */
    var textEditing: Boolean = false
    var textCenterX: Float = 0f
    var textCenterY: Float = 0f
    var textScale: Float = 1f
    var textRotation: Float = 0f

    /** Fired on the UI thread whenever the text transform changes. */
    var onTextTransform: (() -> Unit)? = null

    private var textTouchMode = 0
    private var textLastX = 0f
    private var textLastY = 0f
    private var textStartDist = 0f
    private var textStartAngle = 0f
    private var textStartScale = 1f
    private var textStartRotation = 0f

    /** Liquify warp state (mode, size, strength, active). */
    val liquify = LiquifyManager()

    private var liqLastX = 0f
    private var liqLastY = 0f

    var draftPoints = FloatArray(0)
    var draftCount = 0
    var draftIsRect = false

    private var dragHandle = 0
    private var dragStartX = 0f
    private var dragStartY = 0f
    private var dragStartTx = 0f
    private var dragStartTy = 0f
    private var dragStartScale = 1f
    private var dragStartRotation = 0f
    private var dragStartDist = 1f
    private var dragStartAngle = 0f
    private var pinchPrevDist = 0f
    private var pinchPrevAngle = 0f
    private val selMatrix = FloatArray(16)

    /** When true a single-finger touch on the canvas picks a colour instead of painting. */
    var eyedropperMode: Boolean = false

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val canvasPoint = FloatArray(2)

    // ---- touch state (UI thread) ---------------------------------------------
    private var mode = MODE_NONE
    private var downTime = 0L
    private var downX = 0f
    private var downY = 0f
    private var downPressure = 0.5f
    private var maxPointers = 1
    private var gestureMoved = false

    /** Long-press (350ms, no movement) on the canvas starts the eyedropper. */
    private val longPressRunnable = Runnable {
        if (mode == MODE_PENDING) {
            mode = MODE_EYEDROPPER
            eyedropperMode = true
            pickColorAt(downX, downY)
            onEyedropperStart?.invoke()
        }
    }

    // ---- QuickShape -------------------------------------------------------------
    private val strokePoints = ArrayList<Float>(512)
    private var shapeKind: QuickShapeKind = QuickShapeKind.LINE
    private var shapeStartX = 0f
    private var shapeStartY = 0f
    private var shapeEndX = 0f
    private var shapeEndY = 0f
    private var shapeCtrlX = 0f
    private var shapeCtrlY = 0f
    private var angleSnapActive = false

    private val quickShapeRunnable = Runnable {
        if (mode == MODE_DRAW) triggerQuickShape()
    }

    // ---- pinch-to-fit -----------------------------------------------------------
    private var gestureStartZoom = 1f
    private var fitAnimator: ValueAnimator? = null
    private var fitSpring: androidx.dynamicanimation.animation.SpringAnimation? = null
    private var flingAnimator: ValueAnimator? = null

    // gesture velocity tracking for camera momentum
    private var gestureVelX = 0f
    private var gestureVelY = 0f
    private var lastGestureTime = 0L

    // Choreographer-synced render requests (one render per vsync)
    private val choreographer = android.view.Choreographer.getInstance()
    private var renderScheduled = false
    private val vsyncCallback = android.view.Choreographer.FrameCallback {
        renderScheduled = false
        requestRender()
    }

    // ---- gesture baseline ------------------------------------------------------
    private var gestureValid = false
    private var gFocalX = 0f
    private var gFocalY = 0f
    private var gDist = 1f
    private var gAngle = 0f

    // ---- velocity-derived pressure --------------------------------------------
    private var lastMoveTime = 0L
    private var lastMoveX = 0f
    private var lastMoveY = 0f
    private var velocityPressure = 0.6f


    init {
        setEGLContextClientVersion(3)
        setPreserveEGLContextOnPause(true)
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY

        interpolator.onDabs = { data, count ->
            val copy = FloatArray(count * StrokeInterpolator.STRIDE)
            System.arraycopy(data, 0, copy, 0, copy.size)
            queueEvent { renderer.submitDabs(copy, count) }
        }
        wireRendererCallbacks()
    }

    /** Re-attaches the renderer -> view callbacks (also after a canvas-size change). */
    private fun wireRendererCallbacks() {
        // Bundled 512x512 brush shape / grain assets (assets/brushes/...).
        renderer.assetBitmapLoader = { path ->
            if (path.startsWith("shapes/")) assetLoader.loadShape(path.removePrefix("shapes/"))
            else assetLoader.loadGrain(path.removePrefix("grains/"))
        }
        renderer.onHistoryChanged = { canUndo, canRedo ->
            post { onHistoryChanged?.invoke(canUndo, canRedo) }
        }

        renderer.onLayersChanged = { list ->
            post { onLayersChanged?.invoke(list) }
        }
        renderer.onThumbnail = { layerId, bitmap ->
            post { onThumbnail?.invoke(layerId, bitmap) }
        }
        renderer.onReferenceBitmap = { bitmap ->
            post { onReferenceBitmap?.invoke(bitmap) }
        }
        renderer.onTimeLapseFrame = { bitmap ->
            post { onTimeLapseFrame?.invoke(bitmap) }
        }
        renderer.onColorPicked = { color ->
            post { onColorPicked?.invoke(color) }
        }
        renderer.onExportReady = { bitmap ->
            post { onExportReady?.invoke(bitmap) }
        }
        renderer.onLoupePatch = { patch ->
            post { onLoupePatch?.invoke(patch) }
        }
        renderer.onProjectCaptured = { list, thumb, activeIndex ->
            post { onProjectCaptured?.invoke(list, thumb, activeIndex) }
        }
        renderer.onColorDropPixels = { pixels, w, h ->
            post { onColorDropPixels?.invoke(pixels, w, h) }
        }
        renderer.onFrameThumbnail = { layerId, bitmap ->
            post { onFrameThumbnail?.invoke(layerId, bitmap) }
        }
    }

    // =====================================================================
    // Public commands
    // =====================================================================

    fun undo() {
        queueEvent {
            renderer.undo()
            requestRender()
        }
        requestRender()
    }

    fun redo() {
        queueEvent {
            renderer.redo()
            requestRender()
        }
        requestRender()
    }

    fun clearCanvas() {
        queueEvent {
            renderer.clearActiveLayer()
            requestRender()
        }
        requestRender()
    }

    // ---- layer commands (all run on the GL thread) ------------------------------

    fun addLayer() {
        queueEvent {
            renderer.addLayer()
            requestRender()
        }
        requestRender()
    }

    fun deleteLayer(id: Int) {
        queueEvent {
            renderer.deleteLayer(id)
            requestRender()
        }
        requestRender()
    }

    fun duplicateLayer(id: Int) {
        queueEvent {
            renderer.duplicateLayer(id)
            requestRender()
        }
        requestRender()
    }

    fun clearLayer(id: Int) {
        queueEvent {
            renderer.clearLayer(id)
            requestRender()
        }
        requestRender()
    }

    fun moveLayerUp(id: Int) = moveLayer(id, 1)

    fun moveLayerDown(id: Int) = moveLayer(id, -1)

    private fun moveLayer(id: Int, delta: Int) {
        queueEvent {
            renderer.moveLayer(id, delta)
            requestRender()
        }
        requestRender()
    }

    fun setActiveLayer(id: Int) {
        queueEvent {
            renderer.setActiveLayer(id)
            requestRender()
        }
        requestRender()
    }

    fun setLayerOpacity(id: Int, opacity: Float) {
        queueEvent {
            renderer.setLayerOpacity(id, opacity)
            requestRender()
        }
    }

    fun setLayerBlendMode(id: Int, mode: BlendMode) {
        queueEvent {
            renderer.setLayerBlendMode(id, mode)
            requestRender()
        }
    }

    fun setLayerVisible(id: Int, visible: Boolean) {
        queueEvent {
            renderer.setLayerVisible(id, visible)
            requestRender()
        }
    }

    fun setLayerAlphaLock(id: Int, lock: Boolean) {
        queueEvent { renderer.setLayerAlphaLock(id, lock) }
    }

    fun setLayerClipped(id: Int, clipped: Boolean) {
        queueEvent {
            renderer.setLayerClipped(id, clipped)
            requestRender()
        }
    }

    fun setCanvasBackgroundColor(color: Int) {
        bgColorCache = color
        queueEvent {
            renderer.setBackgroundColor(color)
            requestRender()
        }
    }

    /** Last background colour applied through [setBackgroundColor]. */
    private var bgColorCache: Int = android.graphics.Color.WHITE

    fun backgroundLayerColor(): Int = bgColorCache

    fun setBackgroundVisible(visible: Boolean) {
        queueEvent {
            renderer.setBackgroundVisible(visible)
            requestRender()
        }
    }

    fun requestThumbnail(layerId: Int) {
        queueEvent { renderer.requestThumbnail(layerId) }
    }

    fun release() {
        queueEvent { renderer.releaseGl() }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val first = camera.viewportWidth <= 1
        camera.viewportWidth = w
        camera.viewportHeight = h
        if (first) camera.reset()
    }

    // =====================================================================
    // Touch handling
    // =====================================================================

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (inputLocked) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> onDown(event)
            MotionEvent.ACTION_POINTER_DOWN -> onPointerDown(event)
            MotionEvent.ACTION_MOVE -> onMove(event)
            MotionEvent.ACTION_POINTER_UP -> onPointerUp(event)
            MotionEvent.ACTION_UP -> onUp(event)
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPressRunnable)
                interpolator.cancel()
                mode = MODE_NONE
            }
        }
        return true
    }

    private fun onDown(event: MotionEvent) {
        fitAnimator?.cancel()
        removeCallbacks(quickShapeRunnable)
        if (textEditing) {
            handleTextTouch(event)
            return
        }
        if (liquify.active) {
            mode = MODE_LIQUIFY
            camera.screenToCanvas(event.x, event.y, canvasPoint)
            liqLastX = canvasPoint[0]
            liqLastY = canvasPoint[1]
            queueEvent {
                renderer.liquifyDab(
                    canvasPoint[0], canvasPoint[1], canvasPoint[0], canvasPoint[1],
                    liquify.radiusPx(), liquify.strength, liquify.mode.id
                )
            }
            requestRender()
            return
        }
        if (brush.tool == ToolMode.SELECTION) {
            onDownSelection(event)
            return
        }
        if (eyedropperMode) {
            mode = MODE_EYEDROPPER
            pickColorAt(event.x, event.y)
            return
        }
        downTime = event.eventTime
        downX = event.x
        downY = event.y
        downPressure = event.pressure
        maxPointers = 1
        gestureMoved = false
        gestureValid = false
        lastMoveTime = 0L
        velocityPressure = 0.6f
        mode = MODE_PENDING
        removeCallbacks(longPressRunnable)
        postDelayed(longPressRunnable, EYEDROPPER_LONG_PRESS_MS)
    }

    private fun onPointerDown(event: MotionEvent) {
        removeCallbacks(longPressRunnable)
        removeCallbacks(quickShapeRunnable)
        if (mode == MODE_SELECT_TRANSFORM) {
            pinchPrevDist = 0f
            return
        }
        maxPointers = max(maxPointers, event.pointerCount)
        if (mode != MODE_GESTURE) {
            gestureStartZoom = camera.zoom
            gestureVelX = 0f
            gestureVelY = 0f
            lastGestureTime = 0L
        }

        if (mode == MODE_SHAPE_EDIT) {
            // Second finger while editing a QuickShape line: snap the angle to 15 degrees.
            angleSnapActive = true
            if (shapeKind == QuickShapeKind.LINE) redrawShapeLine() else if (shapeKind == QuickShapeKind.ARC) redrawShapeArc()
            return
        }

        when (mode) {
            MODE_PENDING -> {
                // A second finger arrived before the first one drew anything:
                // this is a gesture, not a stroke.
                mode = MODE_GESTURE
            }
            MODE_DRAW -> {
                finishStroke()
                mode = MODE_GESTURE
            }
        }
        sampleGesture(event, -1)
    }

    private fun onMove(event: MotionEvent) {
        if (mode == MODE_LIQUIFY) {
            camera.screenToCanvas(event.x, event.y, canvasPoint)
            val radius = liquify.radiusPx()
            val dx = canvasPoint[0] - liqLastX
            val dy = canvasPoint[1] - liqLastY
            if (hypot(dx, dy) > radius * 0.2f) {
                val px = canvasPoint[0]
                val py = canvasPoint[1]
                val lx = liqLastX
                val ly = liqLastY
                queueEvent {
                    renderer.liquifyDab(px, py, lx, ly, radius, liquify.strength, liquify.mode.id)
                }
                liqLastX = px
                liqLastY = py
                requestRender()
            }
            return
        }
        if (mode == MODE_SELECT_DRAFT || mode == MODE_SELECT_TRANSFORM) {
            onMoveSelection(event)
            return
        }
        when (mode) {
            MODE_PENDING -> {
                if (hypot(event.x - downX, event.y - downY) <= touchSlop) return
                removeCallbacks(longPressRunnable)
                beginStroke()
                handleDrawMove(event)
            }
            MODE_DRAW -> {
                if (event.pointerCount > 1) {
                    finishStroke()
                    mode = MODE_GESTURE
                    sampleGesture(event, -1)
                    return
                }
                handleDrawMove(event)
            }
            MODE_GESTURE -> {
                if (event.pointerCount >= 2) applyGestureMove(event)
            }
            MODE_EYEDROPPER -> pickColorAt(event.x, event.y)
            MODE_SHAPE_EDIT -> {
                if (shapeKind == QuickShapeKind.LINE) {
                    camera.screenToCanvas(event.x, event.y, canvasPoint)
                    shapeEndX = canvasPoint[0]
                    shapeEndY = canvasPoint[1]
                    redrawShapeLine()
                } else if (shapeKind == QuickShapeKind.ARC) {
                    camera.screenToCanvas(event.x, event.y, canvasPoint)
                    shapeEndX = canvasPoint[0]
                    shapeEndY = canvasPoint[1]
                    redrawShapeArc()
                }
            }
        }
    }

    // =====================================================================
    // QuickShape
    // =====================================================================

    /** Recognises the held stroke and replaces it with the snapped geometry. */
    private fun triggerQuickShape() {
        val n = strokePoints.size / 2
        if (n < 4) return
        val pts = strokePoints.toFloatArray()
        val result = QuickShapeDetector.detect(pts, n) ?: return

        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        onQuickShape?.invoke(result.kind.banner)

        interpolator.cancel()
        shapeKind = result.kind
        shapeStartX = pts[0]
        shapeStartY = pts[1]
        shapeEndX = pts[(n - 1) * 2]
        shapeEndY = pts[(n - 1) * 2 + 1]
        mode = MODE_SHAPE_EDIT

        if (result.kind == QuickShapeKind.ARC) {
            // Control point so the live Bezier passes through the bulge point.
            val mid = (result.count / 2) * 2
            shapeCtrlX = 2f * result.points[mid] - 0.5f * (shapeStartX + shapeEndX)
            shapeCtrlY = 2f * result.points[mid + 1] - 0.5f * (shapeStartY + shapeEndY)
        }
        if (result.kind == QuickShapeKind.LINE) {
            redrawShapeLine()
        } else {
            drawShape(result)
        }
        requestRender()
    }

    /** Redraws the QuickShape arc (quadratic Bezier) to the current finger position. */
    private fun redrawShapeArc() {
        val samples = 32
        val curve = QuickShapeDetector.sampleBezier(
            shapeStartX, shapeStartY, shapeCtrlX, shapeCtrlY, shapeEndX, shapeEndY, samples
        )
        queueEvent { renderer.quickShapeRestore() }
        interpolator.bypassStabilizer = true
        interpolator.begin(curve[0], curve[1], 0.9f)
        for (i in 1..samples) {
            interpolator.addPoint(curve[i * 2], curve[i * 2 + 1], 0.9f)
        }
        interpolator.end()
        requestRender()
    }

    /** Restores the layer to the pre-stroke snapshot and redraws a snapped shape. */
    private fun drawShape(result: QuickShapeResult) {
        queueEvent { renderer.quickShapeRestore() }
        interpolator.bypassStabilizer = true
        interpolator.begin(result.points[0], result.points[1], 0.9f)
        for (i in 1 until result.count) {
            interpolator.addPoint(result.points[i * 2], result.points[i * 2 + 1], 0.9f)
        }
        interpolator.end()
        requestRender()
    }

    /** Redraws the QuickShape line from its start to the current finger position. */
    private fun redrawShapeLine() {
        var ex = shapeEndX
        var ey = shapeEndY
        if (angleSnapActive) {
            val dx = ex - shapeStartX
            val dy = ey - shapeStartY
            val len = hypot(dx, dy)
            val step = Math.PI / 12.0
            val a = Math.round(atan2(dy.toDouble(), dx.toDouble()) / step) * step
            ex = shapeStartX + (cos(a) * len).toFloat()
            ey = shapeStartY + (sin(a) * len).toFloat()
        }
        queueEvent { renderer.quickShapeRestore() }
        interpolator.bypassStabilizer = true
        interpolator.begin(shapeStartX, shapeStartY, 0.9f)
        interpolator.addPoint(ex, ey, 0.9f)
        interpolator.end()
        requestRender()
    }

    /** Sets the symmetry mode (mirror axes) used by the renderer. */
    fun setSymmetry(mode: SymmetryMode) {
        queueEvent { renderer.setSymmetry(mode) }
        requestRender()
    }

    /** Eyedropper: map the touch to canvas space and read the composited pixel. */
    private fun pickColorAt(screenX: Float, screenY: Float) {
        camera.screenToCanvas(screenX, screenY, canvasPoint)
        val cx = canvasPoint[0]
        val cy = canvasPoint[1]
        queueEvent { renderer.pickColor(cx, cy) }
        onEyedropperMove?.invoke(screenX, screenY)
    }

    /**
     * Sets the project canvas size (call before the first frame). Re-creates the
     * renderer with the new dimensions and resets the camera to fit.
     */
    fun setCanvasSize(w: Int, h: Int) {
        if (w == renderer.canvasW && h == renderer.canvasH) return
        camera.canvasWidth = w.toFloat()
        camera.canvasHeight = h.toFloat()
        camera.reset()
        renderer = CanvasRenderer(camera, brush, w, h)
        wireRendererCallbacks()
        setRenderer(renderer)
        requestRender()
    }

    /** True while an adjustment preview is open: the canvas ignores touches. */
    var inputLocked: Boolean = false

    /** Starts a colour-adjustment session (clones the layer, pushes undo). */
    fun beginAdjustment() {
        queueEvent { renderer.adjustmentBegin() }
        requestRender()
    }

    /** Uploads the 256-entry RGBA tone-curve LUT. */
    fun setCurveLut(bytes: ByteArray) {
        val copy = bytes.copyOf()
        queueEvent { renderer.setCurveLut(copy) }
        requestRender()
    }

    /** 3-stop palette for the gradient map filter. */
    fun setGradientPalette(c0: Int, c1: Int, c2: Int) {
        queueEvent { renderer.setGradientPalette(c0, c1, c2) }
        requestRender()
    }

    /** Live preview: kind 0 HSB, 1 colour balance, 2 blur, 3 bloom, 4 sharpen, 5 curves, 6 gradient map, 7 chromatic, 8 halftone. */
    fun adjustmentPreview(kind: Int, params: FloatArray, compare: Boolean) {
        val copy = params.copyOf()
        queueEvent { renderer.adjustmentPreview(kind, copy, compare) }
        requestRender()
    }

    fun applyAdjustment() {
        queueEvent {
            renderer.adjustmentApply()
            requestRender()
        }
        requestRender()
    }

    fun cancelAdjustment() {
        queueEvent {
            renderer.adjustmentCancel()
            requestRender()
        }
        requestRender()
    }

    /**
     * "Insert a Photo": adds the bitmap as a new layer, aspect-fitted and centred, then
     * lifts it into the floating selection so the transform box is immediately active.
     */
    fun insertPhoto(bitmap: Bitmap) {
        val bw = bitmap.width.toFloat()
        val bh = bitmap.height.toFloat()
        if (bw <= 0f || bh <= 0f) return
        val fit = min(camera.canvasWidth / bw, camera.canvasHeight / bh)
        val w = bw * fit
        val h = bh * fit
        val x0 = (camera.canvasWidth - w) * 0.5f
        val y0 = (camera.canvasHeight - h) * 0.5f
        queueEvent { renderer.insertPhotoLayer(bitmap, x0, y0, w, h) }
        selection.setRect(x0, y0, x0 + w, y0 + h)
        liftSelection()
        onSelectionChanged?.invoke()
        requestRender()
    }

    /** Asks the renderer for a fresh overview bitmap for the reference window. */
    fun requestReferenceSnapshot() {
        queueEvent { renderer.requestReferenceSnapshot() }
    }

    /** Liquify session control (all GL work runs on the GL thread). */
    fun liquifyBegin() {
        queueEvent { renderer.liquifyBegin() }
        requestRender()
    }

    fun liquifyApply() {
        queueEvent {
            renderer.liquifyApply()
            requestRender()
        }
        requestRender()
    }

    fun liquifyCancel() {
        queueEvent {
            renderer.liquifyCancel()
            requestRender()
        }
        requestRender()
    }

    fun liquifyReset() {
        queueEvent {
            renderer.liquifyReset()
            requestRender()
        }
        requestRender()
    }

    /** Asks the renderer for a 720x720 time-lapse keyframe. */
    fun requestTimeLapseFrame() {
        queueEvent { renderer.requestTimeLapseFrame() }
    }

    /** Asks the renderer to read back every layer + thumbnail (project save). */
    fun requestProjectCapture() {
        queueEvent { renderer.captureProject() }
    }

    /** Rebuilds the layer stack from a saved project. */
    fun restoreProject(data: List<LayerRestoreData>, background: Int, activeIndex: Int) {
        queueEvent { renderer.restoreProject(data, background, activeIndex) }
        requestRender()
    }

    /** Move (one finger) and pinch-scale / rotate (two fingers) the text block. */
    private fun handleTextTouch(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                textTouchMode = 1
                camera.screenToCanvas(event.x, event.y, canvasPoint)
                textLastX = canvasPoint[0]
                textLastY = canvasPoint[1]
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.pointerCount >= 2) {
                    textTouchMode = 2
                    textStartDist = hypot(
                        event.getX(1) - event.getX(0),
                        event.getY(1) - event.getY(0)
                    ).coerceAtLeast(1f)
                    textStartAngle = Math.toDegrees(
                        kotlin.math.atan2(
                            (event.getY(1) - event.getY(0)).toDouble(),
                            (event.getX(1) - event.getX(0)).toDouble()
                        )
                    ).toFloat()
                    textStartScale = textScale
                    textStartRotation = textRotation
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount >= 2 && textTouchMode == 2) {
                    val d = hypot(
                        event.getX(1) - event.getX(0),
                        event.getY(1) - event.getY(0)
                    ).coerceAtLeast(1f)
                    val ang = Math.toDegrees(
                        kotlin.math.atan2(
                            (event.getY(1) - event.getY(0)).toDouble(),
                            (event.getX(1) - event.getX(0)).toDouble()
                        )
                    ).toFloat()
                    textScale = (textStartScale * d / textStartDist).coerceIn(0.1f, 8f)
                    textRotation = textStartRotation + (ang - textStartAngle)
                    onTextTransform?.invoke()
                } else if (textTouchMode == 1) {
                    camera.screenToCanvas(event.x, event.y, canvasPoint)
                    textCenterX += canvasPoint[0] - textLastX
                    textCenterY += canvasPoint[1] - textLastY
                    textLastX = canvasPoint[0]
                    textLastY = canvasPoint[1]
                    onTextTransform?.invoke()
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (event.pointerCount <= 2) textTouchMode = 1
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> textTouchMode = 0
        }
    }

    // ---- ColorDrop ---------------------------------------------------------------

    fun colorDropBegin() {
        queueEvent { renderer.colorDropBegin() }
    }

    fun colorDropPreview(pixels: IntArray) {
        queueEvent { renderer.colorDropPreview(pixels) }
        requestRender()
    }

    fun colorDropCommit() {
        queueEvent {
            renderer.colorDropCommit()
            requestRender()
        }
        requestRender()
    }

    fun colorDropCancel() {
        queueEvent {
            renderer.colorDropCancel()
            requestRender()
        }
        requestRender()
    }

    // ---- typography text tool ----------------------------------------------------

    fun textBegin() {
        queueEvent { renderer.textBegin() }
        requestRender()
    }

    /** Pushes the rasterised text bitmap + current transform to the renderer. */
    fun textUpdate(bitmap: Bitmap) {
        queueEvent { renderer.textUpdate(bitmap, textCenterX, textCenterY, textScale, textRotation) }
        requestRender()
    }

    fun textApply() {
        queueEvent {
            renderer.textApply()
            requestRender()
        }
        requestRender()
    }

    fun textCancel() {
        queueEvent {
            renderer.textCancel()
            requestRender()
        }
        requestRender()
    }

    // ---- animation assist ---------------------------------------------------------

    fun setOnionSkin(enabled: Boolean, frames: Int, opacity: Float) {
        queueEvent { renderer.setOnionSkin(enabled, frames, opacity) }
        requestRender()
    }

    /** Pinned static background / foreground frames + Blend Primary Frame. */
    fun setAnimationPins(backgroundId: Int, foregroundId: Int, blend: Boolean) {
        queueEvent { renderer.setAnimationPins(backgroundId, foregroundId, blend) }
        requestRender()
    }

    fun mergeDown() {
        queueEvent {
            renderer.mergeDown()
            requestRender()
        }
        requestRender()
    }

    fun setLayerGroup(layerId: Int, groupId: Int) {
        queueEvent {
            renderer.setLayerGroup(layerId, groupId)
            requestRender()
        }
        requestRender()
    }

    fun setGroupVisible(groupId: Int, visible: Boolean) {
        queueEvent {
            renderer.setGroupVisible(groupId, visible)
            requestRender()
        }
        requestRender()
    }

    fun addLayerMask(layerId: Int) {
        queueEvent {
            renderer.addLayerMask(layerId)
            requestRender()
        }
        requestRender()
    }

    fun removeLayerMask(layerId: Int) {
        queueEvent {
            renderer.removeLayerMask(layerId)
            requestRender()
        }
        requestRender()
    }

    fun setMaskEditLayer(layerId: Int) {
        queueEvent { renderer.setMaskEditLayer(layerId) }
    }

    /** Actions ▸ Add ▸ Add Text: starts the typography text tool. */
    fun addTextAt() {
        // The text tool lives in MainActivity; route through the existing callback.
        onTextToolRequest?.invoke()
    }

    /** Set by MainActivity so the view can ask it to open the text tool. */
    var onTextToolRequest: (() -> Unit)? = null

    /** Animated camera track state pushed to the renderer for live playback/export. */
    fun setCameraTrack(active: Boolean, zoom: Float, panX: Float, panY: Float, rotDeg: Float) {
        queueEvent { renderer.setCameraTrack(active, zoom, panX, panY, rotDeg) }
        requestRender()
    }

    /** Manga Studio: creates the Manga layer above the active one. */
    fun mangaBegin() {
        queueEvent { renderer.mangaBegin() }
        requestRender()
    }

    /** Manga Studio: live preview of a full-canvas bitmap in the Manga layer. */
    fun mangaPreview(bitmap: android.graphics.Bitmap) {
        queueEvent { renderer.mangaPreview(bitmap) }
        requestRender()
    }

    /** Manga Studio: bakes the Manga layer. */
    fun mangaApply() {
        queueEvent { renderer.mangaApply() }
        requestRender()
    }

    /** Crop & Resize: rebuilds every FBO at the new size and recentres the camera. */
    fun resizeCanvas(newW: Int, newH: Int, offsetX: Int, offsetY: Int) {
        camera.canvasWidth = newW.toFloat()
        camera.canvasHeight = newH.toFloat()
        camera.reset()
        queueEvent { renderer.resizeCanvas(newW, newH, offsetX, offsetY) }
        requestRender()
    }

    /** Applies the interpolated keyframe transform to one layer. */
    fun setKeyframeTransform(layerId: Int, tx: Float, ty: Float, scale: Float, rotation: Float, opacity: Float) {
        queueEvent { renderer.setKeyframeTransform(layerId, tx, ty, scale, rotation, opacity) }
        requestRender()
    }

    fun clearKeyframeTransform() {
        queueEvent { renderer.clearKeyframeTransform() }
        requestRender()
    }

    /** Animation Assist composite rule: only the active frame (+ pins) is visible. */
    fun setAnimationPreview(enabled: Boolean) {
        queueEvent { renderer.setAnimationPreview(enabled) }
        requestRender()
    }

    /** Asks for a 64x64 white-backed preview of one animation frame. */
    fun requestFrameThumbnail(layerId: Int) {
        queueEvent { renderer.requestFrameThumbnail(layerId) }
    }

    /** Renders one animation frame (over the background) at [size] on the GL thread. */
    fun renderFrameForExport(layerId: Int, size: Int, callback: (Bitmap) -> Unit) {
        queueEvent {
            renderer.renderFrameForExport(layerId, size) { bmp -> post { callback(bmp) } }
        }
    }

    /** Switches the active tool on the GL thread (Brush / Smudge / Eraser). */
    fun setTool(tool: ToolMode) {
        brush.tool = tool
        queueEvent { renderer.setTool(tool) }
        requestRender()
    }

    /** Copies a Brush Library preset into the live brush and refreshes its stamp texture. */
    fun applyBrushPreset(preset: BrushPreset) {
        brush.applyPreset(preset)
        queueEvent { renderer.onBrushChanged() }
        requestRender()
    }

    /** Asks the renderer for a full-resolution copy of the composite (PNG export). */
    fun requestExport(transparent: Boolean) {
        queueEvent { renderer.exportBitmap(transparent) }
    }

    /** Springs the camera back to the whole canvas, centred and unrotated. */
    /** Re-fits the camera to the new viewport after a screen rotation. */
    fun refitAfterRotation() {
        post {
            animateCameraToFit()
            requestRender()
        }
    }

    fun resetView() {
        animateCameraToFit()
    }

    private fun onPointerUp(event: MotionEvent) {
        if (mode == MODE_SHAPE_EDIT) {
            angleSnapActive = false
            redrawShapeLine()
            return
        }
        // Re-baseline on the fingers that stay down (the lifting pointer is skipped).
        sampleGesture(event, event.actionIndex)
    }

    private fun onUp(event: MotionEvent) {
        removeCallbacks(longPressRunnable)
        removeCallbacks(quickShapeRunnable)
        if (mode == MODE_LIQUIFY) {
            mode = MODE_NONE
            return
        }
        if (mode == MODE_SELECT_DRAFT || mode == MODE_SELECT_TRANSFORM) {
            onUpSelection()
            mode = MODE_NONE
            return
        }
        val duration = event.eventTime - downTime
        when (mode) {
            MODE_SHAPE_EDIT -> {
                interpolator.bypassStabilizer = false
                angleSnapActive = false
            }
            MODE_PENDING -> {
                // Single tap: drop one dab.
                placeTapDot(event.x, event.y)
            }
            MODE_GESTURE -> {
                if (!gestureMoved && duration <= TAP_TIMEOUT_MS) {
                    when (maxPointers) {
                        2 -> {
                            undo()
                            onQuickHistory?.invoke(true)
                        }
                        3 -> {
                            redo()
                            onQuickHistory?.invoke(false)
                        }
                        4 -> onFullScreenTap?.invoke()
                    }
                } else {
                    if (!maybeSnapToFit()) startFling(gestureVelX, gestureVelY)
                }
            }
            MODE_DRAW -> {
                finishStroke()
            }
            MODE_EYEDROPPER -> {
                pickColorAt(event.x, event.y)
                eyedropperMode = false
                onEyedropperFinished?.invoke()
            }
        }
        mode = MODE_NONE
        gestureValid = false
    }

    /** Ends the interpolated stroke and lets the renderer draw its tail and refresh the thumbnail. */
    private fun finishStroke() {
        removeCallbacks(quickShapeRunnable)
        onBrushScratch?.invoke(0f, false)
        if (savedStrokeSize > 0f) {
            brush.size = savedStrokeSize
            savedStrokeSize = -1f
        }
        // Catch up the remaining pull-string distance so the stroke ends under the finger.
        val tail = stabilizer.finish(lastDrawX, lastDrawY)
        for (i in 0 until tail.size / 2) {
            interpolator.addPoint(tail[i * 2], tail[i * 2 + 1], lastDrawPressure)
        }
        interpolator.end()
        queueEvent { renderer.endStroke() }
        onStrokeEnd?.invoke()
        requestRender()
    }

    // =====================================================================
    // Stroke
    // =====================================================================

    /** Dynamic brush scaling: keeps the stroke width constant in screen pixels. */
    var dynamicBrushScale = false

    /** Prefs: live circular brush cursor outline (stored flag). */
    var brushCursor = false

    // ---- 3-stage live stabilizer --------------------------------------------------
    private val stabilizer = StrokeStabilizer()
    private var lastDrawX = 0f
    private var lastDrawY = 0f
    private var lastDrawPressure = 0.9f

    // ---- Drawing Assist: magnetic stroke snap to the active guide -----------------
    var assistEnabled = false
    var assistType = 0              // 0 none, 1 2D grid, 2 isometric, 3 perspective
    var assistVpX = 1024f
    var assistVpY = 1024f
    private var assistOriginX = 0f
    private var assistOriginY = 0f

    /** Snaps (x, y) onto the nearest assisted direction from the stroke origin. */
    private fun snapAssist(x: Float, y: Float, out: FloatArray) {
        if (!assistEnabled || assistType == 0) {
            out[0] = x
            out[1] = y
            return
        }
        val vx = x - assistOriginX
        val vy = y - assistOriginY
        val len = hypot(vx, vy)
        if (len < 0.001f) {
            out[0] = x
            out[1] = y
            return
        }
        val dirs = ArrayList<FloatArray>(4)
        when (assistType) {
            1 -> {
                dirs.add(floatArrayOf(1f, 0f))
                dirs.add(floatArrayOf(0f, 1f))
            }
            2 -> {
                dirs.add(floatArrayOf(0.8660254f, 0.5f))
                dirs.add(floatArrayOf(-0.8660254f, 0.5f))
                dirs.add(floatArrayOf(0f, 1f))
            }
            3 -> {
                val dx = assistVpX - assistOriginX
                val dy = assistVpY - assistOriginY
                val dl = hypot(dx, dy)
                if (dl > 0.001f) dirs.add(floatArrayOf(dx / dl, dy / dl))
                dirs.add(floatArrayOf(1f, 0f))
                dirs.add(floatArrayOf(0f, 1f))
            }
            else -> {
                out[0] = x
                out[1] = y
                return
            }
        }
        var best = dirs[0]
        var bestDot = 0f
        for (d in dirs) {
            val dot = kotlin.math.abs(vx * d[0] + vy * d[1])
            if (dot > bestDot) {
                bestDot = dot
                best = d
            }
        }
        val proj = vx * best[0] + vy * best[1]
        out[0] = assistOriginX + best[0] * proj
        out[1] = assistOriginY + best[1] * proj
    }

    private val assistOut = FloatArray(2)
    private var savedStrokeSize = -1f

    private fun beginStroke() {
        camera.screenToCanvas(downX, downY, canvasPoint)
        assistOriginX = canvasPoint[0]
        assistOriginY = canvasPoint[1]
        // 3-stage live stabilizer: motion filter + pull-string + window smoothing.
        val level = brush.stabilizerLevel.coerceIn(0f, 1f)
        stabilizer.motionFilter = if (level <= 0.001f) 0f else maxOf(level, brush.motionFilter)
        stabilizer.ropeRadius = level * 28f * resources.displayMetrics.density /
            camera.zoom.coerceAtLeast(0.05f)
        stabilizer.windowSmooth = 0.55f
        stabilizer.begin(canvasPoint[0], canvasPoint[1], downTime)
        lastDrawX = canvasPoint[0]
        lastDrawY = canvasPoint[1]
        lastDrawPressure = downPressure
        if (dynamicBrushScale) {
            savedStrokeSize = brush.size
            brush.size = brush.size / camera.zoom.coerceAtLeast(0.05f)
        }
        camera.screenToCanvas(downX, downY, canvasPoint)
        // Snapshot first, then the dabs: queueEvent keeps that order on the GL thread.
        queueEvent { renderer.beginStroke() }
        strokePoints.clear()
        recordStrokePoint(canvasPoint[0], canvasPoint[1])
        interpolator.begin(canvasPoint[0], canvasPoint[1], downPressure)
        lastMoveTime = downTime
        lastMoveX = downX
        lastMoveY = downY
        mode = MODE_DRAW
        onStrokeStart?.invoke()
        requestRender()
    }

    private fun handleDrawMove(event: MotionEvent) {
        val toolType = event.getToolType(0)

        // Replay the batched samples the touch driver collected between frames.
        val historySize = event.historySize
        for (i in 0 until historySize) {
            val sx = event.getHistoricalX(i)
            val sy = event.getHistoricalY(i)
            val time = event.getHistoricalEventTime(i)
            val pressure = resolvePressure(toolType, event.getHistoricalPressure(i), sx, sy, time)
            camera.screenToCanvas(sx, sy, canvasPoint)
            snapAssist(canvasPoint[0], canvasPoint[1], assistOut)
            val st = stabilizer.process(assistOut[0], assistOut[1], time)
            interpolator.addPoint(st[0], st[1], pressure)
            recordStrokePoint(st[0], st[1])
            lastDrawX = st[0]
            lastDrawY = st[1]
            lastDrawPressure = pressure
        }

        val sx = event.x
        val sy = event.y
        val pressure = resolvePressure(toolType, event.pressure, sx, sy, event.eventTime)
        camera.screenToCanvas(sx, sy, canvasPoint)
        snapAssist(canvasPoint[0], canvasPoint[1], assistOut)
        val st = stabilizer.process(assistOut[0], assistOut[1], event.eventTime)
        interpolator.addPoint(st[0], st[1], pressure)
        recordStrokePoint(st[0], st[1])
        val scratchVel = (hypot(st[0] - lastDrawX, st[1] - lastDrawY) /
            (brush.size.coerceAtLeast(1f) * 0.5f)).coerceIn(0f, 1f)
        onBrushScratch?.invoke(scratchVel, brush.grain > 0.35f)
        lastDrawX = st[0]
        lastDrawY = st[1]
        lastDrawPressure = pressure

        // QuickShape: a 400 ms hold at the end of the stroke snaps the geometry.
        removeCallbacks(quickShapeRunnable)
        postDelayed(quickShapeRunnable, QUICK_SHAPE_HOLD_MS)

        requestRender()
    }

    private fun recordStrokePoint(x: Float, y: Float) {
        if (strokePoints.size >= MAX_STROKE_POINTS * 2) return
        strokePoints.add(x)
        strokePoints.add(y)
    }

    private fun placeTapDot(sx: Float, sy: Float) {
        camera.screenToCanvas(sx, sy, canvasPoint)
        queueEvent { renderer.beginStroke() }
        interpolator.begin(canvasPoint[0], canvasPoint[1], 0.6f)
        interpolator.end()
        queueEvent { renderer.endStroke() }
        requestRender()
    }

    /**
     * Stylus pressure when a stylus/eraser tool is in use, otherwise a velocity based
     * pressure: faster strokes get thinner and lighter (Procreate's default behaviour).
     */
    private fun resolvePressure(
        toolType: Int,
        rawPressure: Float,
        screenX: Float,
        screenY: Float,
        time: Long
    ): Float {
        val isStylus =
            toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER
        if (isStylus && rawPressure > 0.001f) {
            return rawPressure.coerceIn(0.05f, 1f)
        }

        if (lastMoveTime == 0L) {
            lastMoveTime = time
            lastMoveX = screenX
            lastMoveY = screenY
            return velocityPressure
        }
        val dt = max(1L, time - lastMoveTime).toFloat()
        val dist = hypot(screenX - lastMoveX, screenY - lastMoveY)
        lastMoveTime = time
        lastMoveX = screenX
        lastMoveY = screenY

        val speed = dist / dt                       // screen pixels per millisecond
        val target = (1f - speed / 2.2f).coerceIn(0.25f, 1f)
        velocityPressure = velocityPressure * 0.6f + target * 0.4f
        return velocityPressure
    }

    // =====================================================================
    // Gestures
    // =====================================================================

    /** Records the focal point, span and angle of the first two active pointers. */
    private fun sampleGesture(event: MotionEvent, skipIndex: Int) {
        var first = -1
        var second = -1
        for (i in 0 until event.pointerCount) {
            if (i == skipIndex) continue
            if (first < 0) {
                first = i
            } else if (second < 0) {
                second = i
                break
            }
        }
        if (first < 0 || second < 0) {
            gestureValid = false
            return
        }
        val x0 = event.getX(first)
        val y0 = event.getY(first)
        val x1 = event.getX(second)
        val y1 = event.getY(second)
        gFocalX = (x0 + x1) * 0.5f
        gFocalY = (y0 + y1) * 0.5f
        gDist = hypot(x1 - x0, y1 - y0)
        gAngle = atan2((y1 - y0).toDouble(), (x1 - x0).toDouble()).toFloat()
        gestureValid = true
    }

    private fun applyGestureMove(event: MotionEvent) {
        if (!gestureValid) {
            sampleGesture(event, -1)
            return
        }
        val prevFocalX = gFocalX
        val prevFocalY = gFocalY
        val prevDist = gDist
        val prevAngle = gAngle

        sampleGesture(event, -1)
        if (!gestureValid || prevDist < 1f || gDist < 1f) return

        val zoomFactor = gDist / prevDist
        var angleDelta = gAngle - prevAngle
        while (angleDelta > PI.toFloat()) angleDelta -= (2f * PI).toFloat()
        while (angleDelta < -PI.toFloat()) angleDelta += (2f * PI).toFloat()

        camera.applyGesture(prevFocalX, prevFocalY, gFocalX, gFocalY, zoomFactor, angleDelta)

        // Focal-point velocity for the release momentum.
        val dt = event.eventTime - lastGestureTime
        if (dt > 0 && lastGestureTime != 0L) {
            val vx = (gFocalX - prevFocalX) / dt * 1000f
            val vy = (gFocalY - prevFocalY) / dt * 1000f
            gestureVelX = gestureVelX * 0.55f + vx * 0.45f
            gestureVelY = gestureVelY * 0.55f + vy * 0.45f
        }
        lastGestureTime = event.eventTime

        if (abs(gFocalX - prevFocalX) > touchSlop * 0.3f ||
            abs(gFocalY - prevFocalY) > touchSlop * 0.3f ||
            abs(angleDelta) > 0.06f ||
            abs(zoomFactor - 1f) > 0.04f
        ) {
            gestureMoved = true
        }
        requestRenderVsync()
    }

    // =====================================================================
    // Selection & transform
    // =====================================================================

    private fun handleHitRadius(): Float = 26f * resources.displayMetrics.density / camera.currentScale().coerceAtLeast(0.05f)

    private fun onDownSelection(event: MotionEvent) {
        camera.screenToCanvas(event.x, event.y, canvasPoint)
        if (selection.mode == SelectionMode.MAGIC_WAND && !selection.transforming) {
            // Magic wand: tap a colour to select the contiguous region under it.
            val wx = canvasPoint[0]
            val wy = canvasPoint[1]
            val thr = selection.threshold
            val feather = selection.feather
            queueEvent {
                renderer.selectionWand(wx, wy, thr, feather, false) { l, t, r, b ->
                    post {
                        selection.setRect(l, t, r, b)
                        onSelectionChanged?.invoke()
                    }
                }
            }
            requestRender()
            mode = MODE_NONE
            return
        }
        if (selection.transforming && selection.warpMode != 0) {
            // Distort / Warp: grab the nearest mesh control point.
            val hitR = handleHitRadius() * 1.8f
            var best = -1
            var bestD = hitR
            for (i in 0 until 16) {
                val d = hypot(
                    canvasPoint[0] - selection.meshPoints[i * 2],
                    canvasPoint[1] - selection.meshPoints[i * 2 + 1]
                )
                if (d < bestD) {
                    bestD = d
                    best = i
                }
            }
            if (best >= 0) {
                meshDragIndex = best
                dragHandle = SelectionManager.HIT_NONE
                mode = MODE_SELECT_TRANSFORM
            }
            return
        }
        if (selection.transforming) {
            val hit = selection.hitTest(canvasPoint[0], canvasPoint[1], handleHitRadius())
            if (hit == SelectionManager.HIT_NONE) {
                mode = MODE_NONE
                return
            }
            mode = MODE_SELECT_TRANSFORM
            dragHandle = hit
            dragStartX = canvasPoint[0]
            dragStartY = canvasPoint[1]
            dragStartTx = selection.translateX
            dragStartTy = selection.translateY
            dragStartScale = selection.scale
            dragStartRotation = selection.rotation
            dragStartDist = selection.distanceTo(canvasPoint[0], canvasPoint[1]).coerceAtLeast(1f)
            dragStartAngle = selection.angleTo(canvasPoint[0], canvasPoint[1])
            return
        }

        // Start a new lasso / rectangle marquee.
        mode = MODE_SELECT_DRAFT
        draftIsRect = selection.mode == SelectionMode.RECTANGLE
        draftPoints = FloatArray(if (draftIsRect) 4 else 512)
        draftCount = 1
        draftPoints[0] = canvasPoint[0]
        draftPoints[1] = canvasPoint[1]
        if (draftIsRect) {
            draftPoints[2] = canvasPoint[0]
            draftPoints[3] = canvasPoint[1]
            draftCount = 2
        }
        onSelectionChanged?.invoke()
    }

    private fun onMoveSelection(event: MotionEvent) {
        camera.screenToCanvas(event.x, event.y, canvasPoint)
        if (meshDragIndex >= 0) {
            selection.meshPoints[meshDragIndex * 2] = canvasPoint[0]
            selection.meshPoints[meshDragIndex * 2 + 1] = canvasPoint[1]
            pushSelectionTransform()
            onSelectionChanged?.invoke()
            requestRender()
            return
        }
        if (mode == MODE_SELECT_DRAFT) {
            if (draftIsRect) {
                draftPoints[2] = canvasPoint[0]
                draftPoints[3] = canvasPoint[1]
            } else {
                val lastX = draftPoints[(draftCount - 1) * 2]
                val lastY = draftPoints[(draftCount - 1) * 2 + 1]
                if (hypot(canvasPoint[0] - lastX, canvasPoint[1] - lastY) > 2f) {
                    if (draftCount * 2 + 2 > draftPoints.size) {
                        draftPoints = draftPoints.copyOf(draftPoints.size * 2)
                    }
                    draftPoints[draftCount * 2] = canvasPoint[0]
                    draftPoints[draftCount * 2 + 1] = canvasPoint[1]
                    draftCount++
                }
            }
            onSelectionChanged?.invoke()
            return
        }

        if (mode != MODE_SELECT_TRANSFORM) return

        // Two fingers: pinch scale + twist rotate the selection.
        if (event.pointerCount >= 2) {
            val d = hypot(event.getX(1) - event.getX(0), event.getY(1) - event.getY(0))
            val a = atan2((event.getY(1) - event.getY(0)).toDouble(), (event.getX(1) - event.getX(0)).toDouble()).toFloat()
            if (pinchPrevDist > 0f) {
                selection.scale = (selection.scale * (d / pinchPrevDist)).coerceIn(0.05f, 20f)
                var delta = a - pinchPrevAngle
                while (delta > PI.toFloat()) delta -= (2f * PI).toFloat()
                while (delta < -PI.toFloat()) delta += (2f * PI).toFloat()
                selection.rotation += delta
            }
            pinchPrevDist = d
            pinchPrevAngle = a
            pushSelectionTransform()
            onSelectionChanged?.invoke()
            return
        }

        when (dragHandle) {
            SelectionManager.HIT_INSIDE -> {
                selection.translateX = dragStartTx + (canvasPoint[0] - dragStartX)
                selection.translateY = dragStartTy + (canvasPoint[1] - dragStartY)
                applyMagneticSnap()
            }
            SelectionManager.HIT_ROTATE -> {
                selection.rotation = dragStartRotation +
                    (selection.angleTo(canvasPoint[0], canvasPoint[1]) - dragStartAngle)
                snapRotation()
            }
            else -> {
                val d = selection.distanceTo(canvasPoint[0], canvasPoint[1])
                selection.scale = (dragStartScale * d / dragStartDist).coerceIn(0.05f, 20f)
            }
        }
        pushSelectionTransform()
        onSelectionChanged?.invoke()
    }

    private fun onUpSelection() {
        if (mode == MODE_SELECT_DRAFT) {
            finalizeSelection()
        }
        snapGuideX = -1f
        snapGuideY = -1f
        snapHapticArmed = true
        meshDragIndex = -1
        pinchPrevDist = 0f
    }

    /** Commits the drawn marquee into a selection and lifts its pixels. */
    private fun finalizeSelection() {
        if (draftIsRect && draftCount >= 2) {
            selection.setRect(draftPoints[0], draftPoints[1], draftPoints[2], draftPoints[3])
        } else if (!draftIsRect && draftCount >= 3) {
            selection.setPolygon(draftPoints, draftCount)
        }
        draftCount = 0
        draftPoints = FloatArray(0)
        if (!selection.active) {
            onSelectionChanged?.invoke()
            return
        }
        liftSelection()
        if (selection.colorFill) {
            // Colour Fill mode: the closed selection is filled with the active colour.
            queueEvent { renderer.selectionFillColor(brush.color) }
            queueEvent { renderer.selectionApply() }
            requestRender()
        }
    }

    /** Invert Selection: restores the layer and re-lifts everything outside the mask. */
    fun selectionInvert() {
        queueEvent {
            renderer.selectionInvert { l, t, r, b ->
                post {
                    selection.setRect(l, t, r, b)
                    onSelectionChanged?.invoke()
                }
            }
        }
        requestRender()
    }

    private fun liftSelection() {
        val poly = selection.outline.copyOf(selection.outlineCount * 2)
        val count = selection.outlineCount
        queueEvent { renderer.selectionLift(poly, count) }
        pushSelectionTransform()
        onSelectionChanged?.invoke()
        requestRender()
    }

    /** Selects the whole canvas (every non-transparent pixel of the active layer). */
    fun selectAllLayer() {
        selection.setRect(0f, 0f, camera.canvasWidth, camera.canvasHeight)
        liftSelection()
    }

    fun setSelectionMode(mode: SelectionMode) {
        selection.mode = mode
    }

    private var meshDragIndex = -1

    private var snapHapticArmed = true

    /** Magnetic alignment: snaps the selection centre to the canvas centre lines. */
    private fun applyMagneticSnap() {
        val threshold = 12f * resources.displayMetrics.density / camera.currentScale().coerceAtLeast(0.01f)
        val cx = selection.centerX + selection.translateX
        val cy = selection.centerY + selection.translateY
        val midX = camera.canvasWidth * 0.5f
        val midY = camera.canvasHeight * 0.5f
        snapGuideX = -1f
        snapGuideY = -1f
        var snapped = false
        if (kotlin.math.abs(cx - midX) <= threshold) {
            selection.translateX += midX - cx
            snapGuideX = midX
            snapped = true
        }
        if (kotlin.math.abs(cy - midY) <= threshold) {
            selection.translateY += midY - cy
            snapGuideY = midY
            snapped = true
        }
        if (snapped && snapHapticArmed) {
            performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            snapHapticArmed = false
        } else if (!snapped) {
            snapHapticArmed = true
        }
    }

    /** Magnetic rotation: snaps to 0 / 45 / 90 / 180 degree angles. */
    private fun snapRotation() {
        val deg = Math.toDegrees(selection.rotation.toDouble()).toFloat()
        val nearest = Math.round(deg / 45f) * 45f
        val diff = kotlin.math.abs(deg - nearest)
        if (diff <= 4f) {
            selection.rotation = Math.toRadians(nearest.toDouble()).toFloat()
            if (snapHapticArmed) {
                performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                snapHapticArmed = false
            }
        } else {
            snapHapticArmed = true
        }
    }

    private fun pushSelectionTransform() {
        val s = selection
        Matrix.setIdentityM(selMatrix, 0)
        Matrix.translateM(selMatrix, 0, s.centerX + s.translateX, s.centerY + s.translateY, 0f)
        Matrix.rotateM(selMatrix, 0, Math.toDegrees(s.rotation.toDouble()).toFloat(), 0f, 0f, 1f)
        Matrix.scaleM(
            selMatrix, 0,
            s.scale * (if (s.flipH) -1f else 1f),
            s.scale * (if (s.flipV) -1f else 1f),
            1f
        )
        Matrix.translateM(selMatrix, 0, -s.centerX, -s.centerY, 0f)
        val copy = selMatrix.copyOf()
        queueEvent { renderer.selectionSetTransform(copy) }
        // Distort / Warp mesh state travels with the transform.
        val mode = s.warpMode
        val mesh = s.meshPoints.copyOf()
        queueEvent { renderer.selectionSetWarp(mode, mesh) }
    }

    /** Re-applies the warp mesh after the Distort / Warp tab changed. */
    fun pushSelectionWarp() {
        pushSelectionTransform()
        onSelectionChanged?.invoke()
    }

    fun flipSelectionHorizontal() {
        selection.flipH = !selection.flipH
        pushSelectionTransform()
        onSelectionChanged?.invoke()
    }

    fun flipSelectionVertical() {
        selection.flipV = !selection.flipV
        pushSelectionTransform()
        onSelectionChanged?.invoke()
    }

    fun duplicateSelection() {
        queueEvent { renderer.selectionDuplicate() }
        requestRender()
    }

    /** Bakes the transformed selection into the layer. */
    fun applySelection() {
        queueEvent {
            renderer.selectionApply()
            requestRender()
        }
        selection.reset()
        onSelectionChanged?.invoke()
        requestRender()
    }

    /** Drops the selection and restores the layer to its pre-lift state. */
    fun cancelSelection() {
        queueEvent {
            renderer.selectionCancelRestore()
            requestRender()
        }
        selection.reset()
        onSelectionChanged?.invoke()
        requestRender()
    }

    /** Cut: removes the lifted pixels (they were already erased from the layer). */
    fun cutSelection() {
        queueEvent {
            renderer.selectionCancel()
            requestRender()
        }
        selection.reset()
        onSelectionChanged?.invoke()
        requestRender()
    }

    val hasActiveSelection: Boolean
        get() = selection.active

    // =====================================================================
    // Quick pinch-to-fit
    // =====================================================================

    /** A quick pinch-in (zoom falls by more than ~38%) springs the canvas back to fit. */
    /** Schedules a render on the next vsync (no duplicate renders per frame). */
    private fun requestRenderVsync() {
        if (renderScheduled) return
        renderScheduled = true
        choreographer.postFrameCallback(vsyncCallback)
    }

    private fun maybeSnapToFit(): Boolean {
        if (camera.zoom >= gestureStartZoom * 0.62f) return false
        animateCameraToFit()
        return true
    }

    /** Momentum: the canvas glides to a stop after a two-finger pan is released. */
    private fun startFling(vx: Float, vy: Float) {
        val speed = hypot(vx, vy)
        if (speed < 220f) return
        flingAnimator?.cancel()
        val animator = ValueAnimator.ofFloat(0f, 1f)
        animator.duration = 520L
        animator.interpolator = android.view.animation.DecelerateInterpolator(2.4f)
        var lastT = 0f
        animator.addUpdateListener { a ->
            val t = a.animatedValue as Float
            val dt = t - lastT
            lastT = t
            // Pan by the velocity slice through the camera's own gesture math so the
            // zoom / rotation transform is respected.
            camera.applyGesture(0f, 0f, vx * 0.30f * dt, vy * 0.30f * dt, 1f, 0f)
            requestRenderVsync()
        }
        animator.start()
        flingAnimator = animator
    }

    /** Springs the camera back to the whole canvas, centred and unrotated. */
    private fun animateCameraToFit() {
        fitAnimator?.cancel()
        val startZoom = camera.zoom
        val startRotation = camera.rotation
        val startX = camera.centerX
        val startY = camera.centerY
        val targetX = camera.canvasWidth * 0.5f
        val targetY = camera.canvasHeight * 0.5f

        val holder = androidx.dynamicanimation.animation.FloatValueHolder(0f)
        val spring = androidx.dynamicanimation.animation.SpringAnimation(holder)
        spring.setSpring(
            androidx.dynamicanimation.animation.SpringForce()
                .setStiffness(androidx.dynamicanimation.animation.SpringForce.STIFFNESS_MEDIUM)
                .setDampingRatio(androidx.dynamicanimation.animation.SpringForce.DAMPING_RATIO_LOW_BOUNCY)
        )
        spring.setMinimumVisibleChange(0.001f)
        spring.addUpdateListener { _, value, _ ->
            val t = value.coerceIn(0f, 1.2f)
            camera.zoom = startZoom + (1f - startZoom) * t
            camera.rotation = startRotation - startRotation * t
            camera.centerX = startX + (targetX - startX) * t
            camera.centerY = startY + (targetY - startY) * t
            requestRenderVsync()
        }
        try {
            spring.animateToFinalPosition(1f)
            fitSpring = spring
        } catch (e: Exception) {
            // Fallback: jump straight to the fitted view.
            camera.zoom = 1f
            camera.rotation = 0f
            camera.centerX = targetX
            camera.centerY = targetY
            requestRender()
        }
    }
}
