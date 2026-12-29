package com.probrush.studio

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.SeekBar
import android.widget.TextView
import kotlin.math.pow

/**
 * ProBrush Studio — a Procreate-style painting surface.
 *
 * The activity only wires the HUD to the GL surface: brush size / opacity sliders on
 * the left, Undo / Redo / Clear / Eraser / Color on the top bar, and a live brush-size
 * preview circle while the size slider is dragged.
 */
class MainActivity : Activity() {

    private lateinit var canvasView: CanvasGLSurfaceView
    private lateinit var previewView: BrushPreviewView

    private lateinit var undoButton: TextView
    private lateinit var redoButton: TextView
    private lateinit var clearButton: TextView
    private lateinit var eraserButton: TextView
    private lateinit var colorButton: TextView

    private lateinit var sizeSeek: SeekBar
    private lateinit var opacitySeek: SeekBar

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        applyImmersiveMode()

        canvasView = findViewById(R.id.canvasView)
        previewView = findViewById(R.id.brushPreview)

        undoButton = findViewById(R.id.undoButton)
        redoButton = findViewById(R.id.redoButton)
        clearButton = findViewById(R.id.clearButton)
        eraserButton = findViewById(R.id.eraserButton)
        colorButton = findViewById(R.id.colorButton)

        sizeSeek = findViewById(R.id.sizeSeek)
        opacitySeek = findViewById(R.id.opacitySeek)

        wireButtons()
        wireSliders()
        setHistoryState(false, false)
    }

    override fun onResume() {
        super.onResume()
        canvasView.onResume()
        canvasView.requestRender()
    }

    override fun onPause() {
        super.onPause()
        canvasView.onPause()
    }

    override fun onDestroy() {
        canvasView.release()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyImmersiveMode()
    }

    // =====================================================================
    // HUD
    // =====================================================================

    private fun wireButtons() {
        undoButton.setOnClickListener { canvasView.undo() }
        redoButton.setOnClickListener { canvasView.redo() }
        clearButton.setOnClickListener { canvasView.clearCanvas() }

        eraserButton.setOnClickListener {
            val next = !canvasView.brush.eraser
            canvasView.brush.eraser = next
            eraserButton.isSelected = next
        }

        colorButton.setOnClickListener { showColorDialog() }

        canvasView.onHistoryChanged = { canUndo, canRedo -> setHistoryState(canUndo, canRedo) }
    }

    private fun setHistoryState(canUndo: Boolean, canRedo: Boolean) {
        undoButton.isEnabled = canUndo
        undoButton.alpha = if (canUndo) 1f else 0.35f
        redoButton.isEnabled = canRedo
        redoButton.alpha = if (canRedo) 1f else 0.35f
    }

    private fun wireSliders() {
        sizeSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val size = sizeForProgress(progress)
                canvasView.brush.size = size
                if (fromUser) showSizePreview(size)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                showSizePreview(sizeForProgress(sizeSeek.progress))
            }

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                previewView.hide()
            }
        })

        opacitySeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                canvasView.brush.opacity = progress / 100f
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        // Apply the initial slider values.
        canvasView.brush.size = sizeForProgress(sizeSeek.progress)
        canvasView.brush.opacity = opacitySeek.progress / 100f
    }

    /** Exponential mapping so small brushes get most of the slider travel. */
    private fun sizeForProgress(progress: Int): Float {
        return 4f * 60f.pow(progress.coerceIn(0, 100) / 100f)
    }

    /** Shows the preview circle at the real on-screen brush diameter. */
    private fun showSizePreview(canvasSize: Float) {
        val screenRadius = canvasSize * 0.5f * canvasView.camera.currentScale()
        previewView.show(screenRadius, canvasView.width * 0.5f, canvasView.height * 0.5f)
    }

    // =====================================================================
    // Colour picker
    // =====================================================================

    private fun showColorDialog() {
        val content = layoutInflater.inflate(R.layout.dialog_color_picker, null)
        val wheel = content.findViewById<ColorWheelView>(R.id.colorWheel)
        val brightnessSeek = content.findViewById<SeekBar>(R.id.brightnessSeek)
        val swatch = content.findViewById<View>(R.id.colorSwatch)

        val hsv = FloatArray(3)
        Color.colorToHSV(canvasView.brush.color, hsv)
        wheel.setHueSat(hsv[0], hsv[1])
        wheel.brightness = hsv[2]
        brightnessSeek.progress = (hsv[2] * 100f).toInt().coerceIn(0, 100)
        swatch.setBackgroundColor(wheel.color())

        wheel.onColorChanged = { swatch.setBackgroundColor(it) }
        brightnessSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                wheel.brightness = progress / 100f
                swatch.setBackgroundColor(wheel.color())
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        AlertDialog.Builder(this)
            .setTitle(R.string.dialog_color_title)
            .setView(content)
            .setPositiveButton(R.string.dialog_ok) { _, _ ->
                canvasView.brush.color = wheel.color()
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    // =====================================================================
    // Full-screen immersive dark UI
    // =====================================================================

    private fun applyImmersiveMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
            val controller: WindowInsetsController? = window.insetsController
            controller?.hide(WindowInsets.Type.systemBars())
            controller?.systemBarsBehavior =
                WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = (
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_FULLSCREEN
                    or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                )
        }
    }
}
