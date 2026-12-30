package com.probrush.studio

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.animation.DecelerateInterpolator
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupWindow
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * ProBrush Studio — a Procreate-style painting surface.
 *
 * The activity wires the HUD to the GL surface: the icon toolbar (top), the slim
 * precision-slider capsule (left), the colour-disc popover, the layers drawer (right),
 * the eyedropper loupe, the auto-hiding HUD and the undo/redo pill.
 */
class MainActivity : Activity() {

    private lateinit var canvasView: CanvasGLSurfaceView
    private lateinit var previewView: BrushPreviewView
    private lateinit var eyedropper: EyedropperOverlayView
    private lateinit var exportManager: ExportManager
    private lateinit var topBar: View
    private lateinit var sideBar: View
    private lateinit var toastPill: TextView

    private lateinit var canvasActionsButton: ImageView
    private lateinit var adjustmentsButton: ImageView
    private lateinit var selectionButton: ImageView
    private lateinit var undoButton: ImageView
    private lateinit var redoButton: ImageView
    private lateinit var brushLibraryButton: ImageView
    private lateinit var smudgeButton: ImageView
    private lateinit var eraserButton: ImageView
    private lateinit var layersButton: ImageView
    private lateinit var colorDisc: ColorDiscView

    private lateinit var sizeSlider: ProSlider
    private lateinit var opacitySlider: ProSlider
    private lateinit var eyedropperButton: ImageView

    private lateinit var layersDrawer: View
    private lateinit var layerList: ListView
    private lateinit var addLayerButton: TextView
    private lateinit var layerAdapter: LayerAdapter

    private var colorPopup: PopupWindow? = null
    private var brushPopup: PopupWindow? = null
    private var brushAdapter: BrushAdapter? = null
    private var activePreset: BrushPreset = BrushPresets.ALL[0]
    private var symmetryMode: SymmetryMode = SymmetryMode.OFF
    private var hudHidden = false
    private var lastPickedColor = Color.BLACK

    private val recentColors = ArrayList<Int>()
    private val savedColors = intArrayOf(
        Color.BLACK, Color.WHITE, 0xFF3A7BD5.toInt(), 0xFF5AC8FA.toInt(),
        0xFF34C759.toInt(), 0xFFFFCC00.toInt(), 0xFFFF9500.toInt(), 0xFFFF3B30.toInt(),
        0xFFAF52DE.toInt(), 0xFF8E8E93.toInt()
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        applyImmersiveMode()

        canvasView = findViewById(R.id.canvasView)
        previewView = findViewById(R.id.brushPreview)
        eyedropper = findViewById(R.id.eyedropperOverlay)
        exportManager = ExportManager(this)
        topBar = findViewById(R.id.topBar)
        sideBar = findViewById(R.id.sideBar)
        toastPill = findViewById(R.id.toastPill)

        canvasActionsButton = findViewById(R.id.canvasActionsButton)
        adjustmentsButton = findViewById(R.id.adjustmentsButton)
        selectionButton = findViewById(R.id.selectionButton)
        undoButton = findViewById(R.id.undoButton)
        redoButton = findViewById(R.id.redoButton)
        brushLibraryButton = findViewById(R.id.brushLibraryButton)
        smudgeButton = findViewById(R.id.smudgeButton)
        eraserButton = findViewById(R.id.eraserButton)
        layersButton = findViewById(R.id.layersButton)
        colorDisc = findViewById(R.id.colorDisc)
        brushLibraryButton.isSelected = true

        sizeSlider = findViewById(R.id.sizeSlider)
        opacitySlider = findViewById(R.id.opacitySlider)
        eyedropperButton = findViewById(R.id.eyedropperButton)

        layersDrawer = findViewById(R.id.layersDrawer)
        layerList = findViewById(R.id.layerList)
        addLayerButton = findViewById(R.id.addLayerButton)

        wireLayers()
        wireToolbar()
        wireSidebar()
        wireHud()
        applyPreset(activePreset)
        setHistoryState(false, false)
    }

    override fun onResume() {
        super.onResume()
        canvasView.onResume()
        canvasView.requestRender()
    }

    override fun onPause() {
        super.onPause()
        colorPopup?.dismiss()
        brushPopup?.dismiss()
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
    // Toolbar
    // =====================================================================

    private fun tick(view: View) {
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    private fun wireToolbar() {
        canvasActionsButton.setOnClickListener { view ->
            tick(view)
            showCanvasActionsPopover()
        }

        adjustmentsButton.setOnClickListener { view ->
            tick(view)
            showInfoDialog(R.string.action_adjustments, R.string.adjustments_placeholder)
        }

        selectionButton.setOnClickListener { view ->
            tick(view)
            showInfoDialog(R.string.action_selection, R.string.selection_placeholder)
        }

        undoButton.setOnClickListener { view ->
            tick(view)
            canvasView.undo()
            showToastPill(getString(R.string.action_undo))
        }

        redoButton.setOnClickListener { view ->
            tick(view)
            canvasView.redo()
            showToastPill(getString(R.string.action_redo))
        }

        brushLibraryButton.setOnClickListener { view ->
            tick(view)
            setTool(ToolMode.BRUSH)
            showBrushLibraryPopover()
        }

        smudgeButton.setOnClickListener { view ->
            tick(view)
            setTool(ToolMode.SMUDGE)
        }

        eraserButton.setOnClickListener { view ->
            tick(view)
            setTool(if (canvasView.brush.tool == ToolMode.ERASER) ToolMode.BRUSH else ToolMode.ERASER)
        }

        layersButton.setOnClickListener { view ->
            tick(view)
            toggleDrawer()
        }

        colorDisc.setOnClickListener { view ->
            tick(view)
            showColorPopover(canvasView.brush.color) { picked ->
                canvasView.brush.color = picked
                colorDisc.color = picked
            }
        }

        canvasView.onHistoryChanged = { canUndo, canRedo -> setHistoryState(canUndo, canRedo) }
    }

    /** Highlights the active tool (Brush / Smudge / Eraser) on the toolbar. */
    private fun setTool(tool: ToolMode) {
        canvasView.brush.tool = tool
        brushLibraryButton.isSelected = tool == ToolMode.BRUSH
        smudgeButton.isSelected = tool == ToolMode.SMUDGE
        eraserButton.isSelected = tool == ToolMode.ERASER
    }

    /** Wrench popover: Export PNG, Export Transparent PNG, Reset Canvas View. */
    private fun showCanvasActionsPopover() {
        val content = layoutInflater.inflate(R.layout.popover_canvas_actions, null)
        val density = resources.displayMetrics.density
        val popupWidth = (252f * density).toInt()
        val popup = PopupWindow(content, popupWidth, ViewGroup.LayoutParams.WRAP_CONTENT, true)
        popup.isOutsideTouchable = true
        popup.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        popup.elevation = 14f * density

        content.findViewById<TextView>(R.id.actionExportPng).setOnClickListener {
            popup.dismiss()
            canvasView.requestExport(false)
        }
        content.findViewById<TextView>(R.id.actionExportTransparent).setOnClickListener {
            popup.dismiss()
            canvasView.requestExport(true)
        }
        content.findViewById<TextView>(R.id.actionResetView).setOnClickListener {
            popup.dismiss()
            canvasView.resetView()
        }

        val symmetryRows = listOf(
            R.id.symmetryOff to SymmetryMode.OFF,
            R.id.symmetryVertical to SymmetryMode.VERTICAL,
            R.id.symmetryHorizontal to SymmetryMode.HORIZONTAL,
            R.id.symmetryQuadrant to SymmetryMode.QUADRANT,
            R.id.symmetryRadial to SymmetryMode.RADIAL
        )
        val activeColor = getColor(R.color.accent_bright)
        val idleColor = getColor(R.color.text_primary)

        fun refreshSymmetry() {
            for ((id, mode) in symmetryRows) {
                val row = content.findViewById<TextView>(id)
                val selected = mode == symmetryMode
                row.text = if (selected) "✓  " + mode.label else "    " + mode.label
                row.setTextColor(if (selected) activeColor else idleColor)
            }
        }

        for ((id, mode) in symmetryRows) {
            content.findViewById<TextView>(id).setOnClickListener {
                symmetryMode = mode
                canvasView.setSymmetry(mode)
                refreshSymmetry()
            }
        }
        refreshSymmetry()

        popup.showAsDropDown(canvasActionsButton, 0, (6f * density).toInt())
    }

    private fun showInfoDialog(titleRes: Int, messageRes: Int) {
        AlertDialog.Builder(this)
            .setTitle(titleRes)
            .setMessage(messageRes)
            .setPositiveButton(R.string.dialog_close, null)
            .show()
    }

    private fun setHistoryState(canUndo: Boolean, canRedo: Boolean) {
        undoButton.isEnabled = canUndo
        undoButton.alpha = if (canUndo) 1f else 0.3f
        redoButton.isEnabled = canRedo
        redoButton.alpha = if (canRedo) 1f else 0.3f
    }

    private fun setBrushColor(color: Int) {
        canvasView.brush.color = color
        colorDisc.color = color
        rememberRecentColor(color)
    }

    private fun rememberRecentColor(color: Int) {
        recentColors.remove(color)
        recentColors.add(0, color)
        while (recentColors.size > 8) recentColors.removeAt(recentColors.size - 1)
    }

    // =====================================================================
    // Left capsule: sliders + eyedropper
    // =====================================================================

    private fun wireSidebar() {
        sizeSlider.value = 0.5f
        opacitySlider.value = 1f

        sizeSlider.onValueChanged = { value ->
            val size = sizeForValue(value)
            canvasView.brush.size = size
            val screenRadius = size * 0.5f * canvasView.camera.currentScale()
            previewView.showRing(
                screenRadius,
                "${(value * 100f).roundToInt()}% · ${size.roundToInt()} px"
            )
        }
        sizeSlider.onTrackingChanged = { tracking ->
            if (!tracking) previewView.hide()
        }

        opacitySlider.onValueChanged = { value ->
            canvasView.brush.opacity = value
            previewView.showLabel("${(value * 100f).roundToInt()}%")
        }
        opacitySlider.onTrackingChanged = { tracking ->
            if (!tracking) previewView.hide()
        }

        eyedropperButton.setOnClickListener { view ->
            tick(view)
            val next = !canvasView.eyedropperMode
            canvasView.eyedropperMode = next
            eyedropperButton.isSelected = next
            eyedropper.previousColor = canvasView.brush.color
            eyedropper.sampledColor = canvasView.brush.color
        }

        // Apply the initial values.
        canvasView.brush.size = sizeForValue(sizeSlider.value)
        canvasView.brush.opacity = opacitySlider.value
        colorDisc.color = canvasView.brush.color
    }

    /** Exponential mapping: 0..1 -> 4..240 canvas pixels. */
    private fun sizeForValue(value: Float): Float {
        return (4.0 * Math.pow(60.0, value.coerceIn(0f, 1f).toDouble())).toFloat()
    }

    // =====================================================================
    // Brush Library popover
    // =====================================================================

    /** Inverse of [sizeForValue]: canvas pixels -> slider 0..1. */
    private fun sizeValueFor(size: Float): Float {
        val v = Math.log((size / 4.0).coerceAtLeast(1.0)) / Math.log(60.0)
        return v.toFloat().coerceIn(0f, 1f)
    }

    /** Makes [preset] the active brush and syncs the sliders. */
    private fun applyPreset(preset: BrushPreset) {
        activePreset = preset
        canvasView.applyBrushPreset(preset)
        sizeSlider.value = sizeValueFor(preset.size)
        opacitySlider.value = preset.opacity
        brushAdapter?.setActive(preset.id)
    }

    private fun showBrushLibraryPopover() {
        brushPopup?.dismiss()

        val content = layoutInflater.inflate(R.layout.popover_brush_library, null)
        val list = content.findViewById<ListView>(R.id.brushList)
        val streamlineSeek = content.findViewById<SeekBar>(R.id.streamlineSeek)
        val spacingSeek = content.findViewById<SeekBar>(R.id.spacingSeek)
        val taperSeek = content.findViewById<SeekBar>(R.id.taperSeek)
        val streamlineLabel = content.findViewById<TextView>(R.id.streamlineLabel)
        val spacingLabel = content.findViewById<TextView>(R.id.spacingLabel)
        val taperLabel = content.findViewById<TextView>(R.id.taperLabel)
        val resetButton = content.findViewById<TextView>(R.id.resetBrushButton)

        val adapter = BrushAdapter(this)
        adapter.setActive(activePreset.id)
        list.adapter = adapter
        brushAdapter = adapter

        fun syncSliders() {
            val brush = canvasView.brush
            streamlineSeek.progress = (brush.streamline * 100f).roundToInt().coerceIn(0, 100)
            spacingSeek.progress = ((brush.spacing * 100f).roundToInt() - 1).coerceIn(0, 49)
            taperSeek.progress = (brush.taper * 100f).roundToInt().coerceIn(0, 100)
            streamlineLabel.text = getString(R.string.brush_streamline) + "  " +
                (brush.streamline * 100f).roundToInt() + "%"
            spacingLabel.text = getString(R.string.brush_spacing) + "  " +
                (brush.spacing * 100f).roundToInt() + "%"
            taperLabel.text = getString(R.string.brush_taper) + "  " +
                (brush.taper * 100f).roundToInt() + "%"
        }

        syncSliders()

        adapter.onPresetClick = { preset ->
            applyPreset(preset)
            syncSliders()
        }

        streamlineSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                canvasView.brush.streamline = progress / 100f
                streamlineLabel.text = getString(R.string.brush_streamline) + "  " + progress + "%"
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        spacingSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val percent = progress + 1
                canvasView.brush.spacing = percent / 100f
                spacingLabel.text = getString(R.string.brush_spacing) + "  " + percent + "%"
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        taperSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                canvasView.brush.taper = progress / 100f
                taperLabel.text = getString(R.string.brush_taper) + "  " + progress + "%"
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        resetButton.setOnClickListener {
            applyPreset(activePreset)
            syncSliders()
        }

        val density = resources.displayMetrics.density
        val popupWidth = (300f * density).toInt()
        val popup = PopupWindow(content, popupWidth, ViewGroup.LayoutParams.WRAP_CONTENT, true)
        popup.isOutsideTouchable = true
        popup.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        popup.elevation = 14f * density
        popup.showAsDropDown(
            brushLibraryButton,
            brushLibraryButton.width - popupWidth + (6f * density).toInt(),
            (6f * density).toInt()
        )
        popup.setOnDismissListener {
            brushAdapter = null
            brushPopup = null
        }
        brushPopup = popup
    }

    // =====================================================================
    // Auto-hiding HUD + undo/redo pill + eyedropper loupe
    // =====================================================================

    private fun wireHud() {
        canvasView.onStrokeStart = { fadeHud(0f, 150L) }
        canvasView.onStrokeEnd = { fadeHud(1f, 200L) }

        canvasView.onColorPicked = { color ->
            lastPickedColor = color
            eyedropper.sampledColor = color
        }
        canvasView.onLoupePatch = { patch -> eyedropper.setPatch(patch) }
        canvasView.onEyedropperStart = {
            eyedropper.previousColor = canvasView.brush.color
            eyedropper.sampledColor = canvasView.brush.color
        }

        canvasView.onQuickShape = { banner -> showToastPill(banner) }

        canvasView.onQuickHistory = { isUndo ->
            showToastPill(getString(if (isUndo) R.string.action_undo else R.string.action_redo))
        }
        canvasView.onEyedropperMove = { x, y -> eyedropper.show(x, y) }
        canvasView.onEyedropperFinished = {
            eyedropper.dismiss()
            eyedropperButton.isSelected = false
            setBrushColor(lastPickedColor)
            toastPill.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }

        canvasView.onExportReady = { bitmap -> savePng(bitmap) }
    }

    private fun fadeHud(alpha: Float, duration: Long) {
        if (hudHidden == (alpha == 0f)) return
        hudHidden = alpha == 0f
        val interpolator = DecelerateInterpolator()
        topBar.animate().alpha(alpha).setDuration(duration).setInterpolator(interpolator).start()
        sideBar.animate().alpha(alpha).setDuration(duration).setInterpolator(interpolator).start()
    }

    private fun showToastPill(text: String) {
        toastPill.text = text
        toastPill.visibility = View.VISIBLE
        toastPill.animate().cancel()
        toastPill.animate()
            .alpha(1f)
            .setDuration(120L)
            .withEndAction {
                toastPill.animate()
                    .alpha(0f)
                    .setStartDelay(700L)
                    .setDuration(220L)
                    .withEndAction { toastPill.visibility = View.INVISIBLE }
                    .start()
            }
            .start()
    }

    // =====================================================================
    // PNG export
    // =====================================================================

    private fun savePng(bitmap: Bitmap) {
        Thread {
            val name = "ProBrush-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".png"
            val uri = exportManager.savePng(bitmap, name)
            runOnUiThread {
                if (uri == null) {
                    Toast.makeText(this, R.string.export_failed, Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                Toast.makeText(this, R.string.export_saved, Toast.LENGTH_SHORT).show()
                if (uri.scheme == "content") {
                    AlertDialog.Builder(this)
                        .setTitle(R.string.export_saved)
                        .setPositiveButton(R.string.export_share) { _, _ -> exportManager.share(uri) }
                        .setNegativeButton(R.string.dialog_close, null)
                        .show()
                }
            }
        }.start()
    }

    // =====================================================================
    // Colour popover (hue ring + SV disc + swatches)
    // =====================================================================

    private fun showColorPopover(initialColor: Int, onPicked: (Int) -> Unit) {
        colorPopup?.dismiss()

        val content = layoutInflater.inflate(R.layout.popover_color_picker, null)
        val picker = content.findViewById<ColorPickerView>(R.id.colorPicker)
        val readout = content.findViewById<TextView>(R.id.colorReadout)
        val recentRow = content.findViewById<LinearLayout>(R.id.recentRow)
        val savedRow = content.findViewById<LinearLayout>(R.id.savedRow)

        var current = initialColor

        fun refreshReadout(color: Int) {
            readout.text = String.format(
                Locale.US, "#%06X  ·  RGB %d, %d, %d",
                color and 0xFFFFFF, Color.red(color), Color.green(color), Color.blue(color)
            )
        }

        picker.setColor(initialColor)
        refreshReadout(initialColor)
        picker.onColorChanged = { color ->
            current = color
            refreshReadout(color)
            onPicked(color)
        }

        fun fillSwatches(row: LinearLayout, colors: List<Int>) {
            row.removeAllViews()
            val density = resources.displayMetrics.density
            val size = (24f * density).toInt()
            val margin = (4f * density).toInt()
            for (color in colors) {
                val swatch = View(this)
                val params = LinearLayout.LayoutParams(size, size)
                params.setMargins(margin, 0, 0, 0)
                swatch.layoutParams = params
                val shape = GradientDrawable()
                shape.shape = GradientDrawable.OVAL
                shape.setColor(color)
                shape.setStroke((1.5f * density).toInt(), 0x33FFFFFF)
                swatch.background = shape
                swatch.setOnClickListener {
                    picker.setColor(color)
                    current = color
                    refreshReadout(color)
                    onPicked(color)
                }
                row.addView(swatch)
            }
        }

        val recentList = if (recentColors.isEmpty()) listOf(initialColor) else recentColors.toList()
        fillSwatches(recentRow, recentList)
        fillSwatches(savedRow, savedColors.toList())

        val density = resources.displayMetrics.density
        val popupWidth = (252f * density).toInt()
        val popup = PopupWindow(
            content,
            popupWidth,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        )
        popup.isOutsideTouchable = true
        popup.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        popup.elevation = 14f * density
        popup.showAsDropDown(
            colorDisc,
            colorDisc.width - popupWidth + (6f * density).toInt(),
            (6f * density).toInt()
        )
        popup.setOnDismissListener {
            rememberRecentColor(current)
            colorPopup = null
        }
        colorPopup = popup
    }

    // =====================================================================
    // Layers drawer
    // =====================================================================

    private fun wireLayers() {
        layerAdapter = LayerAdapter(this)
        layerList.adapter = layerAdapter

        layerAdapter.onRowClick = { info ->
            if (info.isBackground) {
                showColorPopover(info.color) { picked ->
                    canvasView.setCanvasBackgroundColor(picked)
                }
            } else {
                canvasView.setActiveLayer(info.id)
                showLayerOptions(info)
            }
        }
        layerAdapter.onVisibilityChanged = { info, visible ->
            if (info.isBackground) canvasView.setBackgroundVisible(visible)
            else canvasView.setLayerVisible(info.id, visible)
        }

        addLayerButton.setOnClickListener { canvasView.addLayer() }

        canvasView.onLayersChanged = { list -> layerAdapter.submit(list) }
        canvasView.onThumbnail = { layerId, bitmap -> layerAdapter.setThumbnail(layerId, bitmap) }
    }

    private fun toggleDrawer() {
        val show = layersDrawer.visibility != View.VISIBLE
        layersDrawer.visibility = if (show) View.VISIBLE else View.GONE
        layersButton.isSelected = show
    }

    /** Quick options for one paint layer. */
    private fun showLayerOptions(info: LayerInfo) {
        val content = layoutInflater.inflate(R.layout.dialog_layer_options, null)
        val nameText = content.findViewById<TextView>(R.id.layerOptionsName)
        val opacitySeek = content.findViewById<SeekBar>(R.id.layerOpacitySeek)
        val blendSpinner = content.findViewById<Spinner>(R.id.layerBlendSpinner)
        val alphaLockCheck = content.findViewById<CheckBox>(R.id.alphaLockCheck)
        val clippingCheck = content.findViewById<CheckBox>(R.id.clippingCheck)
        val moveUp = content.findViewById<TextView>(R.id.layerMoveUpButton)
        val moveDown = content.findViewById<TextView>(R.id.layerMoveDownButton)
        val clear = content.findViewById<TextView>(R.id.layerClearButton)
        val duplicate = content.findViewById<TextView>(R.id.layerDuplicateButton)
        val delete = content.findViewById<TextView>(R.id.layerDeleteButton)

        val layerId = info.id
        nameText.text = info.name

        opacitySeek.progress = (info.opacity * 100f).roundToInt().coerceIn(0, 100)
        opacitySeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                canvasView.setLayerOpacity(layerId, progress / 100f)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        val modes = BlendMode.values()
        val labels = modes.map { it.label }
        val spinnerAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels)
        spinnerAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        blendSpinner.adapter = spinnerAdapter
        blendSpinner.setSelection(info.blendMode.id.coerceIn(0, modes.size - 1))
        blendSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: AdapterView<*>?, view: View?, position: Int, id: Long
            ) {
                canvasView.setLayerBlendMode(layerId, modes[position])
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        alphaLockCheck.isChecked = info.alphaLock
        alphaLockCheck.setOnCheckedChangeListener { _, checked ->
            canvasView.setLayerAlphaLock(layerId, checked)
        }

        clippingCheck.isChecked = info.isClipped
        clippingCheck.setOnCheckedChangeListener { _, checked ->
            canvasView.setLayerClipped(layerId, checked)
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.layer_options_title)
            .setView(content)
            .setPositiveButton(R.string.dialog_close, null)
            .show()

        moveUp.setOnClickListener { canvasView.moveLayerUp(layerId) }
        moveDown.setOnClickListener { canvasView.moveLayerDown(layerId) }
        clear.setOnClickListener { canvasView.clearLayer(layerId) }
        duplicate.setOnClickListener {
            canvasView.duplicateLayer(layerId)
            dialog.dismiss()
        }
        delete.setOnClickListener {
            canvasView.deleteLayer(layerId)
            dialog.dismiss()
        }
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
