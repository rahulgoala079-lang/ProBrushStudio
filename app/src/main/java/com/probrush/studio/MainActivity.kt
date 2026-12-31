package com.probrush.studio

import android.app.AlertDialog
import android.app.Dialog
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.SystemClock
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.animation.DecelerateInterpolator
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupWindow
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.OnBackPressedCallback
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * ProBrush Studio — a Procreate-style painting surface.
 *
 * The activity wires the HUD to the GL surface: the icon toolbar (top), the slim
 * precision-slider capsule (left), the colour-disc popover, the layers drawer (right),
 * the eyedropper loupe, the auto-hiding HUD and the undo/redo pill.
 */
class MainActivity : ComponentActivity() {

    companion object {
        private const val GIF_EXPORT_SIZE = 480
        const val EXTRA_PROJECT_ID = "projectId"
        const val EXTRA_WIDTH = "width"
        const val EXTRA_HEIGHT = "height"
    }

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
    private lateinit var drawerScrim: View
    private lateinit var closeDrawerButton: TextView

    private lateinit var selectionOverlay: SelectionOverlayView
    private lateinit var selectionBar: View
    private lateinit var transformBar: View

    private var actionsPopup: PopupWindow? = null
    private var adjustmentsPopup: PopupWindow? = null

    private val adjustment = AdjustmentManager()

    // Step 10: time-lapse recorder + liquify warp
    private val timeLapse by lazy { TimeLapseRecorder(this) }

    // Step 11: ColorDrop + typography text tool
    private val colorDrop = ColorDropManager()

    // 3D PBR painting mode
    private lateinit var model3dViewer: Model3DViewer
    private lateinit var pbrTopBar: View
    private var pbrMode = false
    private var pbrMaterialPopup: PopupWindow? = null

    private val objPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) loadObjModel(uri)
    }

    // Step 13: curves card + warp tabs
    private lateinit var curvesCard: View
    private lateinit var curvesView: CurvesView
    private lateinit var adjustPaletteButton: TextView
    private val curveLut = ByteArray(256 * 4)
    private lateinit var transformModeUniform: TextView
    private lateinit var transformModeDistort: TextView
    private lateinit var transformModeWarp: TextView

    // Animation Assist (Step 12)
    private val animation = AnimationManager()
    private val keyframes = KeyframeAnimator()
    private val animationAudio by lazy { AnimationAudioManager(this) }
    private val cameraTrack = CameraTrackManager()
    private val soundFx by lazy { SoundFxManager(this) }

    private val audioPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            if (animationAudio.load(uri)) {
                Toast.makeText(this, R.string.anim_audio_loaded, Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, R.string.anim_audio_failed, Toast.LENGTH_SHORT).show()
            }
        }
    }
    private val customBrushCreator by lazy { CustomBrushCreator(this) }
    private val brushAssetLoader by lazy { BrushAssetLoader(this) }
    private lateinit var quickMenu: QuickMenuView
    private lateinit var pageStrip: View
    private lateinit var pageStripRow: LinearLayout
    private var pageAssistActive = false
    private var prefsPopup: PopupWindow? = null
    private var stabilizerPopup: PopupWindow? = null

    // Manga Studio
    private var mangaTool = 0
    private var mangaStyle = 0
    private var mangaBubbleStyle = 0
    private var mangaDensity = 80
    private var mangaInner = 180
    private var mangaThick = 3
    private var mangaCx = 0f
    private var mangaCy = 0f
    private var mangaLayerReady = false
    private var mangaPanelTool: MangaPanelTool? = null
    private var leftHanded = false
    private var flipCanvas = false
    private var fullScreen = false
    private lateinit var fullScreenRestore: TextView
    private var customStamp: android.graphics.Bitmap? = null
    private var customStampRefresh: (() -> Unit)? = null
    private var pendingStampCapture = false

    private val customStampPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            Thread {
                val bmp = try {
                    contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it) }
                } catch (e: Exception) {
                    null
                }
                if (bmp != null) {
                    val stamp = customBrushCreator.makeStamp(bmp)
                    runOnUiThread {
                        customStamp = stamp
                        customStampRefresh?.invoke()
                    }
                }
            }.start()
        }
    }
    private val animationExporter by lazy { AnimationExporter(this) }
    private lateinit var animationTimeline: View
    private lateinit var animPlayButton: TextView
    private lateinit var animTimeline: AnimationTimelineView
    private lateinit var animFpsSeek: SeekBar
    private lateinit var animFpsLabel: TextView
    private lateinit var animOnionSeek: SeekBar
    private lateinit var animOnionLabel: TextView
    private lateinit var animOnionOpacitySeek: SeekBar
    private lateinit var animOnionOpacityLabel: TextView
    private lateinit var animModeButton: TextView
    private val animHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val animThumbs = HashMap<Int, Bitmap>()
    private var currentLayers: List<LayerInfo> = emptyList()
    private var animSettingsPopup: PopupWindow? = null
    private var animPlayIndex = 0
    private var animPlayDirection = 1
    private var animExporting = false
    private var animExportGif = false
    private var pendingPsdExport = false
    private var pendingShareExport = 0
    private var maskEditActive = false
    private var nextGroupId = 1

    // Crop & Resize
    private lateinit var cropOverlay: CropResizeOverlay
    private lateinit var cropBar: View
    private lateinit var cropSizePill: TextView
    private var cropping = false
    private val psdExporter = PsdExporter()
    private var frameOptionsPopup: PopupWindow? = null
    private var animBlendToggle: TextView? = null
    private val textTool = TextToolManager()
    private lateinit var colorDroplet: View
    private lateinit var colorDropBar: View
    private lateinit var colorDropLabel: TextView
    private lateinit var colorDropSeek: SeekBar
    private lateinit var textEntryBar: View
    private lateinit var textInput: EditText
    private lateinit var textBar: View
    private lateinit var textFontButton: TextView
    private lateinit var textAlignButton: TextView
    private lateinit var textSizeLabel: TextView
    private lateinit var textSpacingLabel: TextView
    private lateinit var textSizeSeek: SeekBar
    private lateinit var textSpacingSeek: SeekBar
    private var colorDropPixels: IntArray? = null
    private var colorDropSeedX = 0
    private var colorDropSeedY = 0
    private val dropHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val dropCanvasPoint = FloatArray(2)
    private val projectStorage by lazy { ProjectStorageManager(this) }
    private var projectId: String = "default"
    private var canvasWidth = 2048
    private var canvasHeight = 2048
    private var projectName: String = "Untitled"
    private lateinit var galleryButton: ImageView
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var returningToGallery = false
    private var tlDialog: AlertDialog? = null
    private var tlPlaying = false
    private var tlIndex = 0
    private val tlHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private lateinit var liquifyBar: View
    private lateinit var liqPushButton: TextView
    private lateinit var liqTwirlButton: TextView
    private lateinit var liqPinchButton: TextView
    private lateinit var liqExpandButton: TextView
    private lateinit var liqSizeLabel: TextView
    private lateinit var liqStrengthLabel: TextView
    private lateinit var liqSizeSeek: SeekBar
    private lateinit var liqStrengthSeek: SeekBar

    // Eraser has its own size / opacity memory (Procreate behaviour): switching to the
    // eraser starts at 100% erase strength without touching the brush opacity.
    private var savedBrushSize = 0f
    private var savedBrushOpacity = 1f
    private var eraserSize = 0f
    private var eraserOpacity = 1f

    // Step 8: photo import, reference window, drawing guides
    private val photoImportManager by lazy { PhotoImportManager(this) }
    private lateinit var guideOverlay: DrawingGuideOverlay
    private lateinit var referenceWindow: ReferenceWindowView
    private lateinit var guideBar: View
    private lateinit var guideGridButton: TextView
    private lateinit var guideIsoButton: TextView
    private lateinit var guidePerspButton: TextView
    private lateinit var guideSizeLabel: TextView
    private lateinit var guideOpacityLabel: TextView
    private lateinit var guideSizeSeek: SeekBar
    private lateinit var guideOpacitySeek: SeekBar
    private var referenceVisible = false
    private var guideEditorOpen = false
    private val referenceHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val guideColors = intArrayOf(
        Color.parseColor("#FF38BDF8"), Color.WHITE, Color.parseColor("#FFFF5A5A"),
        Color.parseColor("#FFFFD54A"), Color.parseColor("#FF5AE06E")
    )
    private var guideColorIndex = 0

    private val referenceTick = object : Runnable {
        override fun run() {
            if (!referenceVisible) return
            if (referenceWindow.mode == ReferenceWindowView.MODE_CANVAS) {
                canvasView.requestReferenceSnapshot()
            }
            referenceHandler.postDelayed(this, 700L)
        }
    }

    private val photoPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) importPhoto(uri)
    }

    private val referencePicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) loadReferenceImage(uri)
    }
    private val adjustmentParams = FloatArray(16)
    private lateinit var adjustmentBar: View
    private lateinit var adjustmentTitle: TextView
    private lateinit var adjustmentCompareState: TextView
    private lateinit var adjustmentRow1: View
    private lateinit var adjustmentRow2: View
    private lateinit var adjustmentRow3: View
    private lateinit var adjustmentLabel1: TextView
    private lateinit var adjustmentLabel2: TextView
    private lateinit var adjustmentLabel3: TextView
    private lateinit var adjustmentSeek1: SeekBar
    private lateinit var adjustmentSeek2: SeekBar
    private lateinit var adjustmentSeek3: SeekBar
    private lateinit var adjustmentEye: TextView
    private lateinit var adjustmentReset: TextView
    private lateinit var adjustmentCancel: TextView
    private lateinit var adjustmentApply: TextView
    private var layerOptionsDialog: Dialog? = null
    private var lastBackPress = 0L

    /** Back: close the open panel first, exit only on a double back press. */
    private val backCallback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            if (handleBackPanel()) return
            // All panels closed: save the artwork and finish() back to the root gallery.
            returnToGallery()
        }
    }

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
        canvasView.setCanvasSize(canvasWidth, canvasHeight)
        galleryButton = findViewById(R.id.galleryButton)
        previewView = findViewById(R.id.brushPreview)
        eyedropper = findViewById(R.id.eyedropperOverlay)
        exportManager = ExportManager(this)
        topBar = findViewById(R.id.topBar)
        sideBar = findViewById(R.id.sideBar)
        toastPill = findViewById(R.id.toastPill)

        canvasActionsButton = findViewById(R.id.canvasActionsButton)
        adjustmentsButton = findViewById(R.id.adjustmentsButton)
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
        drawerScrim = findViewById(R.id.drawerScrim)
        closeDrawerButton = findViewById(R.id.closeDrawerButton)

        selectionOverlay = findViewById(R.id.selectionOverlay)
        selectionBar = findViewById(R.id.selectionBar)
        transformBar = findViewById(R.id.transformBar)
        selectionButton = findViewById(R.id.selectionButton)
        selectionOverlay.source = canvasView

        guideOverlay = findViewById(R.id.guideOverlay)
        guideOverlay.camera = canvasView.camera
        referenceWindow = findViewById(R.id.referenceWindow)
        guideBar = findViewById(R.id.guideBar)
        guideGridButton = findViewById(R.id.guideGridButton)
        guideIsoButton = findViewById(R.id.guideIsoButton)
        guidePerspButton = findViewById(R.id.guidePerspButton)
        guideSizeLabel = findViewById(R.id.guideSizeLabel)
        guideOpacityLabel = findViewById(R.id.guideOpacityLabel)
        guideSizeSeek = findViewById(R.id.guideSizeSeek)
        guideOpacitySeek = findViewById(R.id.guideOpacitySeek)
        wireGuides()
        wireReferenceWindow()

        liquifyBar = findViewById(R.id.liquifyBar)
        liqPushButton = findViewById(R.id.liqPushButton)
        liqTwirlButton = findViewById(R.id.liqTwirlButton)
        liqPinchButton = findViewById(R.id.liqPinchButton)
        liqExpandButton = findViewById(R.id.liqExpandButton)
        liqSizeLabel = findViewById(R.id.liqSizeLabel)
        liqStrengthLabel = findViewById(R.id.liqStrengthLabel)
        liqSizeSeek = findViewById(R.id.liqSizeSeek)
        liqStrengthSeek = findViewById(R.id.liqStrengthSeek)
        wireLiquify()

        colorDroplet = findViewById(R.id.colorDroplet)
        colorDropBar = findViewById(R.id.colorDropBar)
        colorDropLabel = findViewById(R.id.colorDropLabel)
        colorDropSeek = findViewById(R.id.colorDropSeek)
        textEntryBar = findViewById(R.id.textEntryBar)
        textInput = findViewById(R.id.textInput)
        textBar = findViewById(R.id.textBar)
        textFontButton = findViewById(R.id.textFontButton)
        textAlignButton = findViewById(R.id.textAlignButton)
        textSizeLabel = findViewById(R.id.textSizeLabel)
        textSpacingLabel = findViewById(R.id.textSpacingLabel)
        textSizeSeek = findViewById(R.id.textSizeSeek)
        textSpacingSeek = findViewById(R.id.textSpacingSeek)
        wireColorDrop()
        wireTextTool()

        curvesCard = findViewById(R.id.curvesCard)
        curvesView = findViewById(R.id.curvesView)
        adjustPaletteButton = findViewById(R.id.adjustPaletteButton)
        transformModeUniform = findViewById(R.id.transformModeUniform)
        transformModeDistort = findViewById(R.id.transformModeDistort)
        transformModeWarp = findViewById(R.id.transformModeWarp)
        wireCurvesAndFilters()
        canvasView.onTextToolRequest = { startTextTool() }
        wireCameraTrack()
        wireMangaStudio()
        findViewById<ImageView>(R.id.rotateButton).setOnClickListener {
            tick(it)
            toggleScreenOrientation()
        }
        findViewById<ImageView>(R.id.stabilizerButton).setOnClickListener {
            showStabilizerPopover()
        }

        cropOverlay = findViewById(R.id.cropOverlay)
        cropBar = findViewById(R.id.cropBar)
        cropSizePill = findViewById(R.id.cropSizePill)
        cropOverlay.camera = canvasView.camera
        cropOverlay.onRectChanged = { l, t, r, b ->
            cropSizePill.text = "${(r - l).roundToInt()} × ${(b - t).roundToInt()} px"
        }
        findViewById<TextView>(R.id.cropApply).setOnClickListener { applyCrop() }
        findViewById<TextView>(R.id.cropCancel).setOnClickListener { cancelCrop() }

        quickMenu = findViewById(R.id.quickMenu)
        pageStrip = findViewById(R.id.pageStrip)
        pageStripRow = findViewById(R.id.pageStripRow)
        wireQuickMenu()

        model3dViewer = findViewById(R.id.model3dViewer)
        pbrTopBar = findViewById(R.id.pbrTopBar)
        findViewById<TextView>(R.id.pbrMaterialButton).setOnClickListener { showPbrMaterialPopover() }
        findViewById<TextView>(R.id.pbrSheetButton).setOnClickListener {
            model3dViewer.showTextureSheet = !model3dViewer.showTextureSheet
        }
        findViewById<TextView>(R.id.pbrExitButton).setOnClickListener { exit3dMode() }
        ProcreateSpringAnimator.attachPressBounce(
            galleryButton, canvasActionsButton, adjustmentsButton, selectionButton,
            undoButton, redoButton, brushLibraryButton, smudgeButton, eraserButton,
            layersButton
        )
        requestHighestRefreshRate()

        animationTimeline = findViewById(R.id.animationTimeline)
        animPlayButton = findViewById(R.id.animPlayButton)
        animTimeline = findViewById(R.id.animTimeline)
        wireAnimation()

        canvasView.onTimeLapseFrame = { bitmap -> timeLapse.capture(bitmap) }
        canvasView.onFrameThumbnail = { layerId, bitmap ->
            animThumbs[layerId] = bitmap
            if (animation.active) rebuildFrameStrip()
        }
        canvasView.onProjectCaptured = { layers, thumb, activeIndex ->
            if (pendingPsdExport) {
                pendingPsdExport = false
                Thread { writePsd(layers) }.start()
            }
            if (pendingShareExport != 0) {
                val mode = pendingShareExport
                pendingShareExport = 0
                val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                Thread {
                    when (mode) {
                        1 -> flattenLayers(layers)?.let { bmp ->
                            exportManager.saveJpeg(bmp, "ProBrush-$stamp.jpg")
                        }
                        2 -> flattenLayers(layers)?.let { bmp ->
                            writePdf(listOf(bmp), "ProBrush-$stamp.pdf")
                        }
                        3 -> writePdf(layers.filter { it.visible }.map { it.bitmap }, "ProBrush-Layers-$stamp.pdf")
                        else -> writePngZip(layers, "ProBrush-Layers-$stamp.zip")
                    }
                    if (mode == 1) {
                        runOnUiThread { Toast.makeText(this, R.string.pref_export_done, Toast.LENGTH_SHORT).show() }
                    }
                }.start()
            }
            if (pendingStampCapture) {
                pendingStampCapture = false
                val bmp = layers.getOrNull(activeIndex)?.bitmap ?: layers.lastOrNull()?.bitmap
                if (bmp != null) {
                    customStamp = customBrushCreator.makeStamp(bmp)
                    customStampRefresh?.invoke()
                }
            }
            val name = projectName
            val w = canvasWidth
            val h = canvasHeight
            // Heavy PNG compression happens off the UI thread; the gallery is told
            // when the files are actually on disk.
            Thread {
                projectStorage.writeProject(
                    projectId, name, w, h, Color.WHITE, activeIndex, layers, thumb
                )
                ProjectEvents.notifySaved()
            }.start()
            if (returningToGallery) finishWithTransition()
        }
        galleryButton.setOnClickListener { view ->
            tick(view)
            returnToGallery()
        }
        loadProjectIfExists()

        adjustmentBar = findViewById(R.id.adjustmentBar)
        adjustmentTitle = findViewById(R.id.adjustmentTitle)
        adjustmentCompareState = findViewById(R.id.adjustmentCompareState)
        adjustmentRow1 = findViewById(R.id.adjustmentRow1)
        adjustmentRow2 = findViewById(R.id.adjustmentRow2)
        adjustmentRow3 = findViewById(R.id.adjustmentRow3)
        adjustmentLabel1 = findViewById(R.id.adjustmentLabel1)
        adjustmentLabel2 = findViewById(R.id.adjustmentLabel2)
        adjustmentLabel3 = findViewById(R.id.adjustmentLabel3)
        adjustmentSeek1 = findViewById(R.id.adjustmentSeek1)
        adjustmentSeek2 = findViewById(R.id.adjustmentSeek2)
        adjustmentSeek3 = findViewById(R.id.adjustmentSeek3)
        adjustmentEye = findViewById(R.id.adjustmentEye)
        adjustmentReset = findViewById(R.id.adjustmentReset)
        adjustmentCancel = findViewById(R.id.adjustmentCancel)
        adjustmentApply = findViewById(R.id.adjustmentApply)
        wireAdjustmentBar()

        onBackPressedDispatcher.addCallback(this, backCallback)

        wireLayers()
        wireSelectionBars()
        wireToolbar()
        wireSidebar()
        wireHud()
        applyPreset(activePreset)
        setHistoryState(false, false)
    }

    override fun onResume() {
        super.onResume()
        canvasView.onResume()
        if (pbrMode) model3dViewer.onResume()
        canvasView.requestRender()
    }

    override fun onPause() {
        super.onPause()
        colorPopup?.dismiss()
        brushPopup?.dismiss()
        adjustmentsPopup?.dismiss()
        if (!returningToGallery) saveProject()
        canvasView.onPause()
        if (pbrMode) model3dViewer.onPause()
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
            showAdjustmentsPopover()
        }

        selectionButton.setOnClickListener { view ->
            tick(view)
            setTool(ToolMode.SELECTION)
        }

        undoButton.setOnClickListener { view ->
            tick(view)
            soundFx.playUndoRedo(false)
            canvasView.undo()
            showToastPill(getString(R.string.action_undo))
            if (animation.active) refreshFrameThumbs()
        }

        redoButton.setOnClickListener { view ->
            tick(view)
            soundFx.playUndoRedo(true)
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


        canvasView.onHistoryChanged = { canUndo, canRedo -> setHistoryState(canUndo, canRedo) }
    }

    /** Highlights the active tool (Brush / Smudge / Eraser) on the toolbar. */
    private fun setTool(tool: ToolMode) {
        val previous = canvasView.brush.tool
        if (canvasView.brush.tool == ToolMode.SELECTION && tool != ToolMode.SELECTION &&
            canvasView.selection.active
        ) {
            canvasView.applySelection()
        }
        if (previous == ToolMode.ERASER && tool != ToolMode.ERASER) {
            // Leaving the eraser: restore the brush size / opacity.
            if (savedBrushSize > 0f) {
                canvasView.brush.size = savedBrushSize
                sizeSlider.value = sizeValueFor(savedBrushSize)
            }
            canvasView.brush.opacity = savedBrushOpacity
            opacitySlider.value = savedBrushOpacity
        } else if (previous != ToolMode.ERASER && tool == ToolMode.ERASER) {
            // Entering the eraser: remember the brush values, apply the eraser's own.
            savedBrushSize = canvasView.brush.size
            savedBrushOpacity = canvasView.brush.opacity
            if (eraserSize <= 0f) eraserSize = savedBrushSize
            canvasView.brush.size = eraserSize
            canvasView.brush.opacity = eraserOpacity
            sizeSlider.value = sizeValueFor(eraserSize)
            opacitySlider.value = eraserOpacity
        }
        canvasView.setTool(tool)
        if (tool != ToolMode.ERASER && tool != ToolMode.SMUDGE) captureTimeLapse()
        brushLibraryButton.isSelected = tool == ToolMode.BRUSH
        smudgeButton.isSelected = tool == ToolMode.SMUDGE
        eraserButton.isSelected = tool == ToolMode.ERASER
        selectionButton.isSelected = tool == ToolMode.SELECTION
        updateSelectionBars()
    }

    /** Shows the selection-mode pill or the transform action bar. */
    private fun updateSelectionBars() {
        val inSelection = canvasView.brush.tool == ToolMode.SELECTION
        val transforming = inSelection && canvasView.selection.active
        selectionBar.visibility = if (inSelection && !transforming) View.VISIBLE else View.GONE
        transformBar.visibility = if (transforming) View.VISIBLE else View.GONE
        if (transforming) updateWarpTabs()
        val mode = canvasView.selection.mode
        findViewById<TextView>(R.id.selectionLassoButton).isSelected =
            mode == SelectionMode.FREEHAND
        findViewById<TextView>(R.id.selectionRectButton).isSelected =
            mode == SelectionMode.RECTANGLE
        findViewById<TextView>(R.id.selectionWandButton).isSelected =
            mode == SelectionMode.MAGIC_WAND
        findViewById<TextView>(R.id.selectionFillButton).isSelected = canvasView.selection.colorFill
        selectionOverlay.invalidate()
    }

    /** Closes whatever floating panel is open. Returns true when something was closed. */
    private fun handleBackPanel(): Boolean {
        if (mangaTool != 0 || findViewById<View>(R.id.mangaBar).visibility == View.VISIBLE) {
            closeMangaStudio()
            return true
        }
        if (cropping) {
            cancelCrop()
            return true
        }
        if (fullScreen) {
            toggleFullScreen()
            return true
        }
        if (quickMenu.visibility == View.VISIBLE) {
            quickMenu.dismiss()
            return true
        }
        val stab = stabilizerPopup
        if (stab != null && stab.isShowing) {
            stab.dismiss()
            return true
        }
        val prefs = prefsPopup
        if (prefs != null && prefs.isShowing) {
            prefs.dismiss()
            return true
        }
        if (pageAssistActive) {
            togglePageAssist()
            return true
        }
        val pbrPopup = pbrMaterialPopup
        if (pbrPopup != null && pbrPopup.isShowing) {
            pbrPopup.dismiss()
            return true
        }
        if (pbrMode) {
            exit3dMode()
            return true
        }
        if (animation.playing) {
            stopAnimationPlayback()
            return true
        }
        val framePopup = frameOptionsPopup
        if (framePopup != null && framePopup.isShowing) {
            framePopup.dismiss()
            return true
        }
        val animPopup = animSettingsPopup
        if (animPopup != null && animPopup.isShowing) {
            animPopup.dismiss()
            return true
        }
        if (textTool.active) {
            cancelTextTool()
            return true
        }
        if (colorDrop.active) {
            cancelColorDrop()
            return true
        }
        if (canvasView.liquify.active) {
            cancelLiquify()
            return true
        }
        val replay = tlDialog
        if (replay != null && replay.isShowing) {
            stopTimeLapsePlayback()
            replay.dismiss()
            return true
        }
        if (guideEditorOpen) {
            closeGuideEditor()
            return true
        }
        if (referenceVisible) {
            closeReferenceWindow()
            return true
        }
        if (adjustment.active) {
            cancelAdjustment()
            return true
        }
        if (canvasView.selection.active) {
            canvasView.cancelSelection()
            updateSelectionBars()
            return true
        }
        val dialog = layerOptionsDialog
        if (dialog != null && dialog.isShowing) {
            dialog.dismiss()
            return true
        }
        val color = colorPopup
        if (color != null && color.isShowing) {
            color.dismiss()
            return true
        }
        val brush = brushPopup
        if (brush != null && brush.isShowing) {
            brush.dismiss()
            return true
        }
        val actions = actionsPopup
        if (actions != null && actions.isShowing) {
            actions.dismiss()
            return true
        }
        if (layersDrawer.visibility == View.VISIBLE) {
            closeDrawer()
            return true
        }
        return false
    }

    /** Wrench popover: Export PNG, Export Transparent PNG, Reset Canvas View. */
    /** Procreate 5-tab Actions popover: Add | Canvas | Share | Video | Prefs. */
    private fun showCanvasActionsPopover() {
        actionsPopup?.dismiss()
        val content = layoutInflater.inflate(R.layout.popover_actions_tabs, null)
        val box = content.findViewById<LinearLayout>(R.id.actionsContent)
        val density = resources.displayMetrics.density
        val activeColor = getColor(R.color.accent_bright)
        val idleColor = getColor(R.color.text_primary)

        fun addRow(label: String, checked: Boolean = false, action: () -> Unit): TextView {
            val row = TextView(this)
            row.text = label
            row.textSize = 13f
            row.setTextColor(if (checked) activeColor else idleColor)
            row.gravity = android.view.Gravity.CENTER_VERTICAL
            row.setPadding(
                (12f * density).toInt(), 0, (12f * density).toInt(), 0
            )
            row.setBackgroundResource(R.drawable.bg_anim_pill)
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, (38f * density).toInt()
            )
            lp.topMargin = (6f * density).toInt()
            row.layoutParams = lp
            row.isClickable = true
            row.setOnClickListener {
                tick(it)
                action()
            }
            box.addView(row)
            return row
        }

        fun addSliderRow(min: Int, max: Int, value: Int, onChange: (Int) -> Unit) {
            val seek = SeekBar(this)
            seek.max = max - min
            seek.progress = (value - min).coerceIn(0, max - min)
            seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                    onChange(progress + min)
                }

                override fun onStartTrackingTouch(bar: SeekBar?) = Unit
                override fun onStopTrackingTouch(bar: SeekBar?) = Unit
            })
            box.addView(seek)
        }

        fun addLabel(label: String) {
            val tv = TextView(this)
            tv.text = label
            tv.textSize = 10f
            tv.letterSpacing = 0.14f
            tv.setTextColor(getColor(R.color.text_dim))
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.topMargin = (10f * density).toInt()
            tv.layoutParams = lp
            box.addView(tv)
        }

        fun buildAdd() {
            box.removeAllViews()
            addRow(getString(R.string.action_insert_photo)) { photoPicker.launch("image/*") }
            addRow(getString(R.string.action_add_text)) { canvasView.addTextAt() }
            addLabel("CLIPBOARD")
            addRow(getString(R.string.actions_cut)) { canvasView.cutSelection() }
            addRow(getString(R.string.actions_copy)) { canvasView.duplicateSelection() }
            addRow(getString(R.string.actions_paste)) { canvasView.applySelection() }
        }

        fun buildCanvas() {
            box.removeAllViews()
            addRow(getString(R.string.action_crop_resize)) { startCrop() }
            addRow(
                (if (animation.active) "\u2713  " else "    ") +
                    getString(R.string.action_animation_assist)
            ) { toggleAnimationAssist() }
            addRow(getString(R.string.action_page_assist)) { togglePageAssist() }
            addRow(
                (if (guideOverlay.type != GuideType.NONE) "\u2713  " else "    ") +
                    getString(R.string.action_drawing_guide)
            ) { toggleDrawingGuide() }
            addRow(getString(R.string.action_edit_guide)) { openGuideEditor() }
            addRow(
                (if (referenceVisible) "\u2713  " else "    ") +
                    getString(R.string.action_reference)
            ) { toggleReferenceWindow() }
            addRow(getString(R.string.action_sample_3d)) { enter3dMode(ObjModelLoader.buildSampleSphere()) }
            addRow(getString(R.string.action_manga_studio)) { openMangaStudio() }
            addRow(getString(R.string.action_flip_canvas_h)) { setCanvasFlip(!flipCanvas) }
            addRow(getString(R.string.action_rotate_screen_full)) { toggleScreenOrientation() }
            addRow(getString(R.string.action_reset_view)) { canvasView.resetView() }
        }

        fun buildShare() {
            box.removeAllViews()
            addLabel(getString(R.string.share_image))
            addRow(getString(R.string.action_export_psd)) { exportPsd() }
            addRow(getString(R.string.share_pdf)) { exportPdfShare() }
            addRow(getString(R.string.share_jpeg)) { exportJpegShare() }
            addRow(getString(R.string.share_png_hd)) { canvasView.requestExport(false) }
            addRow(getString(R.string.action_export_transparent)) { canvasView.requestExport(true) }
            addLabel(getString(R.string.share_layers))
            addRow(getString(R.string.share_multipage_pdf)) { exportMultiPagePdf() }
            addRow(getString(R.string.share_png_zip)) { exportPngZip() }
            addRow(getString(R.string.anim_export_gif)) { exportGifAnimation() }
            addRow(getString(R.string.anim_export_mp4)) { exportAnimation() }
        }

        fun buildVideo() {
            box.removeAllViews()
            addRow(getString(R.string.action_timelapse_replay)) { showTimeLapseReplay() }
            addRow(getString(R.string.action_timelapse_export)) { exportTimeLapse() }
        }

        fun buildPrefs() {
            box.removeAllViews()
            val soundRow = addRow("") { }
            soundRow.text = (if (soundFx.soundEffectsEnabled) "\u2713  " else "    ") +
                getString(R.string.pref_sound_fx)
            soundRow.setOnClickListener {
                tick(it)
                soundFx.soundEffectsEnabled = !soundFx.soundEffectsEnabled
                getSharedPreferences("probrush_prefs", MODE_PRIVATE).edit()
                    .putBoolean("sound_fx", soundFx.soundEffectsEnabled).apply()
                soundRow.text = (if (soundFx.soundEffectsEnabled) "\u2713  " else "    ") +
                    getString(R.string.pref_sound_fx)
                if (soundFx.soundEffectsEnabled) soundFx.playLayerAction()
            }
            val asmrRow = addRow("") { }
            asmrRow.text = (if (soundFx.brushAsmrEnabled) "\u2713  " else "    ") +
                getString(R.string.pref_brush_asmr)
            asmrRow.setOnClickListener {
                tick(it)
                soundFx.brushAsmrEnabled = !soundFx.brushAsmrEnabled
                getSharedPreferences("probrush_prefs", MODE_PRIVATE).edit()
                    .putBoolean("brush_asmr", soundFx.brushAsmrEnabled).apply()
                asmrRow.text = (if (soundFx.brushAsmrEnabled) "\u2713  " else "    ") +
                    getString(R.string.pref_brush_asmr)
            }
            addRow(
                (if (lightInterface) "\u2713  " else "    ") + getString(R.string.pref_light_interface)
            ) { setLightInterface(!lightInterface) }
            addRow(
                (if (rightHanded) "\u2713  " else "    ") + getString(R.string.pref_right_hand)
            ) { setRightHanded(!rightHanded) }
            addRow(
                (if (canvasView.brushCursor) "\u2713  " else "    ") + getString(R.string.pref_brush_cursor)
            ) { canvasView.brushCursor = !canvasView.brushCursor }
            addRow(
                (if (canvasView.dynamicBrushScale) "\u2713  " else "    ") +
                    getString(R.string.pref_dynamic_scaling)
            ) { setDynamicBrushScale(!canvasView.dynamicBrushScale) }
            addLabel(getString(R.string.pref_undo_delay))
            addSliderRow(5, 75, (rapidUndoDelay * 10f).toInt()) { v ->
                rapidUndoDelay = v / 10f
            }
            addLabel(getString(R.string.pref_selection_mask))
            addSliderRow(0, 100, (selectionMaskVisibility * 100f).toInt()) { v ->
                selectionMaskVisibility = v / 100f
            }
        }

        fun selectTab(index: Int) {
            val tabs = intArrayOf(
                R.id.actionsTabAdd, R.id.actionsTabCanvas, R.id.actionsTabShare,
                R.id.actionsTabVideo, R.id.actionsTabPrefs
            )
            for (i in tabs.indices) {
                content.findViewById<TextView>(tabs[i]).isSelected = i == index
            }
            when (index) {
                0 -> buildAdd()
                1 -> buildCanvas()
                2 -> buildShare()
                3 -> buildVideo()
                else -> buildPrefs()
            }
        }
        content.findViewById<TextView>(R.id.actionsTabAdd).setOnClickListener { selectTab(0) }
        content.findViewById<TextView>(R.id.actionsTabCanvas).setOnClickListener { selectTab(1) }
        content.findViewById<TextView>(R.id.actionsTabShare).setOnClickListener { selectTab(2) }
        content.findViewById<TextView>(R.id.actionsTabVideo).setOnClickListener { selectTab(3) }
        content.findViewById<TextView>(R.id.actionsTabPrefs).setOnClickListener { selectTab(4) }
        selectTab(1)

        val popup = PopupWindow(
            content, (320f * density).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT, true
        )
        popup.isOutsideTouchable = true
        popup.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        popup.elevation = 14f * density
        popup.setOnDismissListener { actionsPopup = null }
        popup.showAsDropDown(canvasActionsButton, 0, (6f * density).toInt())
        animatePopoverIn(content, canvasActionsButton)
        actionsPopup = popup
    }

    // ---- Actions popover prefs ------------------------------------------------
    private var lightInterface = false
    private var rightHanded = false
    private var rapidUndoDelay = 0.65f
    private var selectionMaskVisibility = 0.25f

    private fun setLightInterface(on: Boolean) {
        lightInterface = on
        val root = findViewById<View>(android.R.id.content)
        val bg = if (on) Color.parseColor("#FFF2F2F7") else Color.parseColor("#FF121214")
        val text = if (on) Color.parseColor("#FF1C1C1E") else Color.parseColor("#FFF5F5F7")
        root.setBackgroundColor(bg)
        for (id in intArrayOf(R.id.topBar, R.id.sideBar)) {
            val v = findViewById<View>(id)
            v?.setBackgroundColor(
                if (on) Color.parseColor("#F2F2F2F7") else Color.parseColor("#F21C1C1E")
            )
            if (v is android.view.ViewGroup) {
                for (i in 0 until v.childCount) {
                    val child = v.getChildAt(i)
                    if (child is TextView) child.setTextColor(text)
                }
            }
        }
        Toast.makeText(
            this, if (on) "Light Interface" else "Dark Interface", Toast.LENGTH_SHORT
        ).show()
    }

    private fun setRightHanded(on: Boolean) {
        rightHanded = on
        val bar = findViewById<View>(R.id.sideBar) ?: return
        val lp = bar.layoutParams as? android.widget.FrameLayout.LayoutParams ?: return
        lp.gravity = (if (on) android.view.Gravity.END else android.view.Gravity.START) or
            android.view.Gravity.CENTER_VERTICAL
        bar.layoutParams = lp
    }

    private fun setDynamicBrushScale(on: Boolean) {
        canvasView.dynamicBrushScale = on
    }

    // ---- Share tab exports (JPEG / PDF / multi-page PDF / PNG ZIP) --------------

    private fun flattenLayers(layers: List<LayerSaveData>): Bitmap? {
        if (layers.isEmpty()) return null
        val w = layers.maxOf { it.bitmap.width }.coerceAtLeast(1)
        val h = layers.maxOf { it.bitmap.height }.coerceAtLeast(1)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(out)
        c.drawColor(Color.WHITE)
        for (l in layers) {
            if (!l.visible) continue
            c.drawBitmap(l.bitmap, 0f, 0f, null)
        }
        return out
    }

    private fun exportJpegShare() {
        if (pendingShareExport != 0) return
        pendingShareExport = 1
        canvasView.requestProjectCapture()
    }

    private fun exportPdfShare() {
        if (pendingShareExport != 0) return
        pendingShareExport = 2
        canvasView.requestProjectCapture()
    }

    private fun exportMultiPagePdf() {
        if (pendingShareExport != 0) return
        pendingShareExport = 3
        canvasView.requestProjectCapture()
    }

    private fun exportPngZip() {
        if (pendingShareExport != 0) return
        pendingShareExport = 4
        canvasView.requestProjectCapture()
    }

    /** Writes a one-page PDF of [bitmap] and shares it. */
    private fun writePdf(pages: List<Bitmap>, name: String) {
        try {
            val doc = android.graphics.pdf.PdfDocument()
            for ((i, bmp) in pages.withIndex()) {
                val pageInfo = android.graphics.pdf.PdfDocument.PageInfo.Builder(
                    bmp.width.coerceAtLeast(1), bmp.height.coerceAtLeast(1), i + 1
                ).create()
                val page = doc.startPage(pageInfo)
                page.canvas.drawBitmap(bmp, 0f, 0f, null)
                doc.finishPage(page)
            }
            val out = java.io.ByteArrayOutputStream()
            doc.writeTo(out)
            doc.close()
            val uri = exportManager.saveBytes(out.toByteArray(), name, "application/pdf")
            runOnUiThread {
                if (uri == null) Toast.makeText(this, R.string.pref_export_failed, Toast.LENGTH_SHORT).show()
                else Toast.makeText(this, R.string.pref_export_done, Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            runOnUiThread { Toast.makeText(this, R.string.pref_export_failed, Toast.LENGTH_SHORT).show() }
        }
    }

    /** Zips every visible layer as its own PNG file. */
    private fun writePngZip(layers: List<LayerSaveData>, name: String) {
        try {
            val out = java.io.ByteArrayOutputStream()
            java.util.zip.ZipOutputStream(out).use { zip ->
                for ((i, l) in layers.withIndex()) {
                    if (!l.visible) continue
                    val entry = java.util.zip.ZipEntry("layer_${i + 1}.png")
                    zip.putNextEntry(entry)
                    l.bitmap.compress(Bitmap.CompressFormat.PNG, 100, zip)
                    zip.closeEntry()
                }
            }
            val uri = exportManager.saveBytes(out.toByteArray(), name, "application/zip")
            runOnUiThread {
                if (uri == null) Toast.makeText(this, R.string.pref_export_failed, Toast.LENGTH_SHORT).show()
                else Toast.makeText(this, R.string.pref_export_done, Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            runOnUiThread { Toast.makeText(this, R.string.pref_export_failed, Toast.LENGTH_SHORT).show() }
        }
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
            if (canvasView.brush.tool == ToolMode.ERASER) eraserSize = size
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
            if (canvasView.brush.tool == ToolMode.ERASER) eraserOpacity = value
            previewView.showLabel("${(value * 100f).roundToInt()}%")
        }
        opacitySlider.onTrackingChanged = { tracking ->
            if (!tracking) previewView.hide()
        }

        // Quick tap opens the radial QuickMenu, holding still triggers the Eyedropper.
        val holdRunnable = Runnable {
            val next = !canvasView.eyedropperMode
            canvasView.eyedropperMode = next
            eyedropperButton.isSelected = next
            eyedropper.previousColor = canvasView.brush.color
            eyedropper.sampledColor = canvasView.brush.color
        }
        eyedropperButton.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                    view.postDelayed(holdRunnable, 420L)
                    ProcreateSpringAnimator.press(view)
                }
                MotionEvent.ACTION_UP -> {
                    ProcreateSpringAnimator.release(view)
                    if (view.removeCallbacks(holdRunnable)) {
                        val loc = IntArray(2)
                        view.getLocationOnScreen(loc)
                        showQuickMenu(loc[0] + view.width * 0.5f, loc[1] + view.height * 0.5f)
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    view.removeCallbacks(holdRunnable)
                    ProcreateSpringAnimator.release(view)
                }
            }
            true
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
    // ---- Recent / pinned brushes (SharedPreferences) ---------------------------
    private fun brushPrefs(): android.content.SharedPreferences =
        getSharedPreferences("probrush_brushes", MODE_PRIVATE)

    private fun recentBrushIds(): List<String> =
        brushPrefs().getString("recent", "")!!.split(',').filter { it.isNotEmpty() }

    private fun pinnedBrushIds(): Set<String> =
        brushPrefs().getString("pinned", "")!!.split(',').filter { it.isNotEmpty() }.toSet()

    private fun recordRecentBrush(id: String) {
        val list = ArrayList(recentBrushIds())
        list.remove(id)
        list.add(0, id)
        while (list.size > 10) list.removeAt(list.size - 1)
        brushPrefs().edit().putString("recent", list.joinToString(",")).apply()
    }

    private fun togglePinnedBrush(id: String) {
        val set = LinkedHashSet(pinnedBrushIds())
        if (!set.remove(id)) set.add(id)
        brushPrefs().edit().putString("pinned", set.joinToString(",")).apply()
    }

    private fun applyPreset(preset: BrushPreset) {
        activePreset = preset
        recordRecentBrush(preset.id)
        canvasView.applyBrushPreset(preset)
        sizeSlider.value = sizeValueFor(preset.size)
        opacitySlider.value = preset.opacity
        brushAdapter?.setActive(preset.id)
    }

    private fun showBrushLibraryPopover() {
        try {
            openBrushLibraryPopover()
        } catch (e: Exception) {
            // Never crash the editor because of a popover problem.
            Toast.makeText(this, "Brush library failed to open", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openBrushLibraryPopover() {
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

        // Procreate split-column: category tabs on the left, brushes on the right.
        val column = content.findViewById<LinearLayout>(R.id.brushCategoryColumn)
        val density0 = resources.displayMetrics.density
        val categoryIcons = intArrayOf(
            R.drawable.ic_cat_recent,       // Recent
            R.drawable.ic_cat_sketch,       // Sketching
            R.drawable.ic_cat_ink,          // Inking
            R.drawable.ic_cat_paint,        // Painting
            R.drawable.ic_cat_calligraphy,  // Calligraphy
            R.drawable.ic_cat_airbrush,     // Airbrushing
            R.drawable.ic_cat_fx,           // Luminance & FX
            R.drawable.ic_cat_manga,        // Manga & Screentones
            R.drawable.ic_cat_textures,     // Textures
            R.drawable.ic_cat_organics,     // Organics & Foliage
            R.drawable.ic_cat_spray,        // Spraypaints
            R.drawable.ic_cat_retro,        // Retro & Comic
            R.drawable.ic_cat_water,        // Water & Elements
            R.drawable.ic_cat_industrial,   // Industrial & Tech
            R.drawable.ic_cat_vintage,      // Vintage & Woodcut
            R.drawable.ic_cat_abstract,     // Abstract & FX
            R.drawable.ic_cat_portrait,     // Portrait, Hair & Fur
            R.drawable.ic_cat_sketch,       // Pencils
            R.drawable.ic_cat_ink,          // Pens
            R.drawable.ic_cat_ink,          // Inks
            R.drawable.ic_cat_calligraphy,  // Markers
            R.drawable.ic_cat_paint,        // Pastels
            R.drawable.ic_cat_paint,        // Oils
            R.drawable.ic_cat_paint,        // Gouache
            R.drawable.ic_cat_water,        // Watercolors
            R.drawable.ic_cat_sketch,       // Charcoals
            R.drawable.ic_cat_calligraphy,  // Lettering
            R.drawable.ic_cat_custom        // Imported / Custom
        )
        val categories = listOf(BrushPresets.RECENT) + BrushPresets.CATEGORIES +
            BrushPresets.CUSTOM
        val tabs = ArrayList<TextView>()
        var selectedCategory = activePreset.category
        for (i in categories.indices) {
            val tab = TextView(this)
            tab.text = categories[i]
            tab.textSize = 11f
            tab.gravity = android.view.Gravity.CENTER_VERTICAL
            tab.setCompoundDrawablesWithIntrinsicBounds(
                categoryIcons[i % categoryIcons.size], 0, 0, 0
            )
            tab.compoundDrawablePadding = (6f * density0).toInt()
            tab.setPadding(
                (8f * density0).toInt(), (10f * density0).toInt(),
                (4f * density0).toInt(), (10f * density0).toInt()
            )
            tab.setBackgroundResource(R.drawable.bg_category_tab)
            tab.setTextColor(Color.parseColor("#FFECECF0"))
            tab.setCompoundDrawableTintList(
                android.content.res.ColorStateList.valueOf(Color.parseColor("#FFECECF0"))
            )
            tab.isSelected = categories[i] == selectedCategory
            tab.setOnClickListener { view ->
                selectedCategory = categories[i]
                for (t in tabs) t.isSelected = false
                view.isSelected = true
                adapter.setCustomBrushes(
            customBrushCreator.list() + customBrushCreator.assetPresets(brushAssetLoader)
        )
        adapter.setRecent(recentBrushIds(), pinnedBrushIds())
        adapter.onPinToggle = { preset ->
            togglePinnedBrush(preset.id)
            adapter.setRecent(recentBrushIds(), pinnedBrushIds())
            Toast.makeText(
                this,
                if (pinnedBrushIds().contains(preset.id)) R.string.brush_pinned_toast
                else R.string.brush_unpinned_toast,
                Toast.LENGTH_SHORT
            ).show()
        }
        val searchInput = content.findViewById<android.widget.EditText>(R.id.brushSearchInput)
        searchInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) {
                adapter.setQuery(s?.toString() ?: "")
            }
        })
        adapter.setCategory(selectedCategory)
        content.findViewById<TextView>(R.id.brushAddButton).setOnClickListener {
            showCustomBrushCreator(adapter, list)
        }
                list.setSelection(0)
            }
            tabs.add(tab)
            column.addView(tab)
        }
        adapter.setCustomBrushes(
            customBrushCreator.list() + customBrushCreator.assetPresets(brushAssetLoader)
        )
        adapter.setRecent(recentBrushIds(), pinnedBrushIds())
        adapter.onPinToggle = { preset ->
            togglePinnedBrush(preset.id)
            adapter.setRecent(recentBrushIds(), pinnedBrushIds())
            Toast.makeText(
                this,
                if (pinnedBrushIds().contains(preset.id)) R.string.brush_pinned_toast
                else R.string.brush_unpinned_toast,
                Toast.LENGTH_SHORT
            ).show()
        }
        val searchInput = content.findViewById<android.widget.EditText>(R.id.brushSearchInput)
        searchInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) {
                adapter.setQuery(s?.toString() ?: "")
            }
        })
        adapter.setCategory(selectedCategory)
        content.findViewById<TextView>(R.id.brushAddButton).setOnClickListener {
            showCustomBrushCreator(adapter, list)
        }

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

        val tunePanel = content.findViewById<View>(R.id.brushTunePanel)
        val tuneButton = content.findViewById<TextView>(R.id.brushTuneButton)
        fun setTunePanelVisible(show: Boolean) {
            tunePanel.visibility = if (show) View.VISIBLE else View.GONE
            tuneButton.isSelected = show
        }
        tuneButton.setOnClickListener { v ->
            tick(v)
            setTunePanelVisible(tunePanel.visibility != View.VISIBLE)
        }
        // The brush list gets the full height by default; tapping the already active
        // brush opens the Studio / Tune panel.
        setTunePanelVisible(false)

        adapter.onPresetClick = { preset ->
            if (preset.id == activePreset.id) {
                setTunePanelVisible(tunePanel.visibility != View.VISIBLE)
            }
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

        // Wet Mix (dilution + charge) and Dual Brush secondary texture.
        val dilutionSeek = content.findViewById<SeekBar>(R.id.dilutionSeek)
        val chargeSeek = content.findViewById<SeekBar>(R.id.chargeSeek)
        val dilutionLabel = content.findViewById<TextView>(R.id.dilutionLabel)
        val chargeLabel = content.findViewById<TextView>(R.id.chargeLabel)
        val dualButton = content.findViewById<TextView>(R.id.dualBrushButton)
        val dualNames = intArrayOf(
            R.string.brush_dual_none, R.string.brush_dual_paper, R.string.brush_dual_canvas,
            R.string.brush_dual_splatter, R.string.brush_dual_halftone
        )
        fun refreshWetMix() {
            dilutionLabel.text = getString(R.string.brush_dilution) + "  " +
                (canvasView.brush.dilution * 100f).roundToInt() + "%"
            chargeLabel.text = getString(R.string.brush_charge) + "  " +
                (canvasView.brush.charge * 100f).roundToInt() + "%"
            dualButton.text = getString(dualNames[canvasView.brush.dualBrush.coerceIn(0, 4)])
        }
        dilutionSeek.progress = (canvasView.brush.dilution * 100f).roundToInt().coerceIn(0, 100)
        chargeSeek.progress = (canvasView.brush.charge * 100f).roundToInt().coerceIn(0, 100)
        refreshWetMix()
        dilutionSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                canvasView.brush.dilution = progress / 100f
                refreshWetMix()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        chargeSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                canvasView.brush.charge = progress / 100f
                refreshWetMix()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        dualButton.setOnClickListener {
            canvasView.brush.dualBrush = (canvasView.brush.dualBrush + 1) % 5
            refreshWetMix()
        }

        // Dynamics tab: interactive pressure / velocity response curve.
        val curveView = content.findViewById<PressureCurveView>(R.id.pressureCurve)
        val tuneTab = content.findViewById<TextView>(R.id.brushTuneTab)
        val dynamicsTab = content.findViewById<TextView>(R.id.brushDynamicsTab)
        val tuneViews = listOf(
            content.findViewById<View>(R.id.streamlineLabel),
            content.findViewById<View>(R.id.streamlineSeek),
            content.findViewById<View>(R.id.spacingLabel),
            content.findViewById<View>(R.id.spacingSeek),
            content.findViewById<View>(R.id.taperLabel),
            content.findViewById<View>(R.id.taperSeek)
        )
        fun showDynamics(dynamics: Boolean) {
            curveView.visibility = if (dynamics) View.VISIBLE else View.GONE
            for (v in tuneViews) v.visibility = if (dynamics) View.GONE else View.VISIBLE
            tuneTab.isSelected = !dynamics
            dynamicsTab.isSelected = dynamics
        }
        tuneTab.setOnClickListener { showDynamics(false) }
        dynamicsTab.setOnClickListener { showDynamics(true) }
        showDynamics(false)
        curveView.onCurveChanged = {
            val lut = FloatArray(PressureCurveView.LUT_SIZE)
            curveView.buildLut(lut)
            canvasView.brush.pressureCurve = lut
        }
        // Re-apply the current curve to the live brush settings.
        val lut = FloatArray(PressureCurveView.LUT_SIZE)
        curveView.buildLut(lut)
        canvasView.brush.pressureCurve = lut

        val density = resources.displayMetrics.density
        val popupWidth = (340f * density).toInt()
        val popupHeight = (420f * density).toInt()
        val popup = PopupWindow(content, popupWidth, popupHeight, true)
        popup.isOutsideTouchable = true
        popup.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        popup.elevation = 14f * density
        popup.showAsDropDown(
            brushLibraryButton,
            brushLibraryButton.width - popupWidth + (6f * density).toInt(),
            (6f * density).toInt()
        )
        animatePopoverIn(content, brushLibraryButton)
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
        canvasView.onStrokeEnd = {
            fadeHud(1f, 200L)
            captureTimeLapse()
            if (animation.active) refreshFrameThumbs()
        }

        canvasView.onColorPicked = { color ->
            lastPickedColor = color
            eyedropper.sampledColor = color
        }
        canvasView.onLoupePatch = { patch -> eyedropper.setPatch(patch) }
        canvasView.onEyedropperStart = {
            eyedropper.previousColor = canvasView.brush.color
            eyedropper.sampledColor = canvasView.brush.color
        }

        soundFx.soundEffectsEnabled = getSharedPreferences("probrush_prefs", MODE_PRIVATE)
            .getBoolean("sound_fx", true)
        soundFx.brushAsmrEnabled = getSharedPreferences("probrush_prefs", MODE_PRIVATE)
            .getBoolean("brush_asmr", false)
        canvasView.onQuickShape = { banner ->
            showToastPill(banner)
            soundFx.playQuickShapeSnap()
        }
        canvasView.onBrushScratch = { velocity, textured ->
            soundFx.updateBrushScratch(velocity, textured)
        }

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

    /** Anchor-aware popover morph: the card grows out of its toolbar icon. */
    private fun animatePopoverIn(content: View, anchor: View) {
        content.post {
            val loc = IntArray(2)
            content.getLocationOnScreen(loc)
            val aLoc = IntArray(2)
            anchor.getLocationOnScreen(aLoc)
            val px = (aLoc[0] + anchor.width * 0.5f - loc[0])
                .coerceIn(0f, content.width.toFloat().coerceAtLeast(1f))
            val py = (aLoc[1] + anchor.height * 0.5f - loc[1])
                .coerceIn(0f, content.height.toFloat().coerceAtLeast(1f))
            ProcreateSpringAnimator.popIn(content, px, py)
        }
    }

    /** Requests the highest available display refresh rate (90 / 120 Hz) on Android 11+. */
    private fun requestHighestRefreshRate() {
        try {
            val currentDisplay: android.view.Display? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display
            } else {
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay
            }
            val modes = currentDisplay?.supportedModes ?: return
            val currentMode = currentDisplay.mode
            // Only modes that match the panel's physical resolution are safe to request.
            val sameSize = modes.filter {
                it.physicalWidth == currentMode.physicalWidth &&
                    it.physicalHeight == currentMode.physicalHeight
            }
            val candidates = if (sameSize.isNotEmpty()) sameSize else modes.toList()
            val best = candidates.maxByOrNull { it.refreshRate } ?: return
            val lp = window.attributes
            lp.preferredDisplayModeId = best.modeId
            window.attributes = lp
        } catch (e: Exception) {
            // ignore: some devices do not expose display modes
        }
    }

    private fun fadeHud(alpha: Float, duration: Long) {
        if (fullScreen) return
        if (hudHidden == (alpha == 0f)) return
        hudHidden = alpha == 0f
        val interpolator = DecelerateInterpolator()
        val shift = -8f * resources.displayMetrics.density * (1f - alpha)
        topBar.animate()
            .alpha(alpha)
            .translationY(shift)
            .setDuration(duration)
            .setInterpolator(interpolator)
            .start()
        sideBar.animate()
            .alpha(alpha)
            .translationY(shift)
            .setDuration(duration)
            .setInterpolator(interpolator)
            .start()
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
    // Step 9: project save / load
    // =====================================================================

    /** Reads every layer back from the GPU and writes PNGs + project.json off the UI thread. */
    private fun saveProject() {
        canvasView.requestProjectCapture()
    }

    /**
     * Gallery button / Back: capture on the GL thread, finish immediately (the root
     * GalleryActivity is already underneath), and let the PNG compression finish in
     * the background. Never starts a second GalleryActivity.
     */
    private fun returnToGallery() {
        if (returningToGallery) return
        returningToGallery = true
        canvasView.requestProjectCapture()
        mainHandler.postDelayed({ finishWithTransition() }, 600L)
    }

    private fun finishWithTransition() {
        if (isFinishing) return
        mainHandler.removeCallbacksAndMessages(null)
        finish()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(
                OVERRIDE_TRANSITION_CLOSE,
                android.R.anim.fade_in,
                android.R.anim.fade_out
            )
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        }
    }

    private fun loadProjectIfExists() {
        val json = projectStorage.readJson(projectId) ?: return
        projectName = json.optString("name", "Untitled")
        val arr = json.optJSONArray("layers") ?: return
        val count = arr.length()
        if (count == 0) return
        val background = json.optInt("background", Color.WHITE)
        val activeIndex = json.optInt("activeLayerIndex", 0)

        val ids = IntArray(count)
        val names = arrayOfNulls<String>(count)
        val visible = BooleanArray(count)
        val opacity = FloatArray(count)
        val blend = IntArray(count)
        val alphaLock = BooleanArray(count)
        val clipped = BooleanArray(count)
        for (i in 0 until count) {
            val o = arr.getJSONObject(i)
            ids[i] = o.optInt("id", i + 1)
            names[i] = o.optString("name", "Layer " + (i + 1))
            visible[i] = o.optBoolean("isVisible", true)
            opacity[i] = o.optDouble("opacity", 1.0).toFloat()
            blend[i] = o.optInt("blendMode", 0)
            alphaLock[i] = o.optBoolean("alphaLock", false)
            clipped[i] = o.optBoolean("isClipped", false)
        }

        Thread {
            val data = ArrayList<LayerRestoreData>()
            for (i in 0 until count) {
                val bmp = android.graphics.BitmapFactory.decodeFile(
                    projectStorage.layerFile(projectId, ids[i]).absolutePath
                )
                data.add(
                    LayerRestoreData(
                        ids[i], names[i] ?: "Layer", visible[i], opacity[i], blend[i],
                        alphaLock[i], clipped[i], bmp
                    )
                )
            }
            runOnUiThread {
                canvasView.restoreProject(data, background, activeIndex)
            }
        }.start()
    }

    // =====================================================================
    // Animation Assist: timeline, onion skin, playback, MP4 export
    // =====================================================================

    private fun wireAnimation() {
        animPlayButton.setOnClickListener { toggleAnimationPlayback() }
        findViewById<TextView>(R.id.animSettingsButton).setOnClickListener { showAnimationSettings() }
        findViewById<TextView>(R.id.animAddFrame).setOnClickListener { addAnimationFrame() }

        // Tap selects a frame (tapping the active one opens Frame Options), long-press
        // opens Frame Options, and scrubbing previews frames as the finger slides.
        animTimeline.onFrameTap = { index ->
            val frames = stripLayers()
            if (index in frames.indices) {
                val frame = frames[index]
                if (animation.playing) stopAnimationPlayback()
                if (animation.keyframeMode) {
                    toggleKeyframeAt(frame, index)
                } else if (frame.isActive) {
                    showFrameOptionsPopover(frame, animTimeline)
                } else {
                    canvasView.setActiveLayer(frame.id)
                    applyKeyframeForFrame(frame.id, index)
                    applyOnionSkin()
                    rebuildFrameStrip()
                }
            }
        }
        animTimeline.onLaneTap = { lane, index ->
            val lanes = animTimeline.lanes
            val frames = lanes.getOrNull(lane)?.frames ?: emptyList()
            val frame = frames.getOrNull(index)
            if (frame != null) {
                if (animation.playing) stopAnimationPlayback()
                canvasView.setActiveLayer(frame.layerId)
                applyOnionSkin()
                rebuildFrameStrip()
            }
        }
        animTimeline.onFrameLongPress = { index ->
            val frames = stripLayers()
            if (index in frames.indices) showFrameOptionsPopover(frames[index], animTimeline)
        }
        animTimeline.onFrameScrub = { index ->
            if (!animation.playing) {
                val frames = stripLayers()
                if (index in frames.indices && !frames[index].isActive) {
                    canvasView.setActiveLayer(frames[index].id)
                    applyOnionSkin()
                    rebuildFrameStrip()
                }
            }
        }
    }

    private fun toggleAnimationAssist() {
        animation.active = !animation.active
        if (animation.active) {
            animationTimeline.visibility = View.VISIBLE
            animationTimeline.translationY = animationTimeline.height.toFloat().coerceAtLeast(1f)
            ProcreateSpringAnimator.slideY(animationTimeline, 0f, bouncy = true)
            applyOnionSkin()
            refreshFrameThumbs()
            rebuildFrameStrip()
        } else {
            stopAnimationPlayback()
            ProcreateSpringAnimator.slideY(
                animationTimeline,
                animationTimeline.height.toFloat().coerceAtLeast(1f)
            ) { animationTimeline.visibility = View.GONE }
            canvasView.setOnionSkin(false, 0, 0f)
        }
    }

    /** Every paint layer in the timeline strip (pinned frames included). */
    private fun stripLayers(): List<LayerInfo> = currentLayers.filter { !it.isBackground }

    /** Animation frames = paint layers that are not pinned as static background/foreground. */
    private fun frameLayers(): List<LayerInfo> = currentLayers.filter {
        !it.isBackground && it.id != animation.pinnedBackgroundId && it.id != animation.pinnedForegroundId
    }

    private fun rebuildFrameStrip() {
        val layers = stripLayers()
        val items = ArrayList<AnimationTimelineView.Frame>(layers.size)
        for ((layerIndex, frame) in layers.withIndex()) {
            items.add(
                AnimationTimelineView.Frame(
                    layerId = frame.id,
                    thumb = animThumbs[frame.id],
                    hold = animation.holdFor(frame.id),
                    active = frame.isActive,
                    pinned = frame.id == animation.pinnedBackgroundId ||
                        frame.id == animation.pinnedForegroundId,
                    keyframe = keyframes.hasKeyframe(frame.id, layerIndex)
                )
            )
        }
        animTimeline.setFrames(items)
        rebuildTrackLanes(layers)
    }

    /**
     * Multi-Track playback: every lane shows its frame at [index] and hides the rest,
     * so Character + FX + Background composite together on each tick.
     */
    private fun applyMultiTrackFrame(index: Int) {
        val lanes = animTimeline.lanes
        if (lanes.isEmpty()) return
        for (lane in lanes) {
            for ((i, f) in lane.frames.withIndex()) {
                canvasView.setLayerVisible(f.layerId, i == index)
            }
        }
    }

    /** Builds the stacked parallel track lanes when Multi-Track view is on. */
    private fun rebuildTrackLanes(layers: List<LayerInfo>) {
        if (!animation.multiTrack) {
            animTimeline.applyLanes(emptyList())
            setTimelineHeight(76)
            return
        }
        val byGroup = LinkedHashMap<Int, ArrayList<LayerInfo>>()
        for (l in layers) {
            byGroup.getOrPut(l.groupId) { ArrayList() }.add(l)
        }
        val lanes = ArrayList<AnimationTimelineView.Lane>()
        var trackNo = 1
        for ((gid, list) in byGroup) {
            val frames = ArrayList<AnimationTimelineView.Frame>(list.size)
            for ((i, f) in list.withIndex()) {
                frames.add(
                    AnimationTimelineView.Frame(
                        layerId = f.id,
                        thumb = animThumbs[f.id],
                        hold = animation.holdFor(f.id),
                        active = f.isActive,
                        pinned = f.id == animation.pinnedBackgroundId ||
                            f.id == animation.pinnedForegroundId,
                        keyframe = keyframes.hasKeyframe(f.id, i)
                    )
                )
            }
            val name = if (gid == 0) "Track $trackNo" else "Track $trackNo: Group $gid"
            lanes.add(AnimationTimelineView.Lane(name, frames))
            trackNo++
        }
        animTimeline.applyLanes(lanes)
        setTimelineHeight(if (lanes.size <= 2) 136 else 168)
    }

    private fun setTimelineHeight(dp: Int) {
        val container = findViewById<View>(R.id.animationTimeline) ?: return
        val lp = container.layoutParams
        lp.height = (dp * resources.displayMetrics.density).toInt()
        container.layoutParams = lp
        animTimeline.requestLayout()
    }

    /** Procreate frame options: hold duration, pin as background/foreground, duplicate/clear/delete. */
    private fun showFrameOptionsPopover(frame: LayerInfo, anchor: View) {
        frameOptionsPopup?.dismiss()
        val content = layoutInflater.inflate(R.layout.popover_frame_options, null)
        val title = content.findViewById<TextView>(R.id.frameOptionsTitle)
        val holdLabel = content.findViewById<TextView>(R.id.frameHoldLabel)
        val holdSeek = content.findViewById<SeekBar>(R.id.frameHoldSeek)
        val bgToggle = content.findViewById<TextView>(R.id.frameBgToggle)
        val fgToggle = content.findViewById<TextView>(R.id.frameFgToggle)

        title.text = frame.name
        holdSeek.max = 23
        holdSeek.progress = (animation.holdFor(frame.id) - 1).coerceIn(0, 23)
        holdLabel.text = getString(R.string.frame_hold_label, animation.holdFor(frame.id))

        fun refreshToggles() {
            bgToggle.text = (if (animation.pinnedBackgroundId == frame.id) "\u2713  " else "    ") +
                getString(R.string.frame_pin_background)
            fgToggle.text = (if (animation.pinnedForegroundId == frame.id) "\u2713  " else "    ") +
                getString(R.string.frame_pin_foreground)
        }
        refreshToggles()

        content.findViewById<TextView>(R.id.frameCopyButton).setOnClickListener {
            animation.copiedFrameId = frame.id
            Toast.makeText(this, R.string.frame_copied, Toast.LENGTH_SHORT).show()
        }
        content.findViewById<TextView>(R.id.framePasteButton).setOnClickListener {
            val src = animation.copiedFrameId
            if (src > 0 && currentLayers.any { it.id == src }) {
                canvasView.duplicateLayer(src)
                rebuildFrameStrip()
            }
        }
        content.findViewById<TextView>(R.id.frameReverseButton).setOnClickListener {
            reverseFrames()
        }
        val multiTrackButton = content.findViewById<TextView>(R.id.frameMultiTrackButton)
        multiTrackButton.text = (if (animation.multiTrack) "\u2713  " else "    ") +
            getString(R.string.frame_multi_track)
        multiTrackButton.setOnClickListener {
            animation.multiTrack = !animation.multiTrack
            multiTrackButton.text = (if (animation.multiTrack) "\u2713  " else "    ") +
                getString(R.string.frame_multi_track)
            rebuildFrameStrip()
        }
        content.findViewById<TextView>(R.id.frameExportZipButton).setOnClickListener {
            frameOptionsPopup?.dismiss()
            exportTransparentZip()
        }

        holdSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                animation.setHold(frame.id, progress + 1)
                holdLabel.text = getString(R.string.frame_hold_label, progress + 1)
                rebuildFrameStrip()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        bgToggle.setOnClickListener {
            animation.pinnedBackgroundId =
                if (animation.pinnedBackgroundId == frame.id) -1 else frame.id
            if (animation.pinnedForegroundId == frame.id) animation.pinnedForegroundId = -1
            refreshToggles()
            applyOnionSkin()
            rebuildFrameStrip()
        }
        fgToggle.setOnClickListener {
            animation.pinnedForegroundId =
                if (animation.pinnedForegroundId == frame.id) -1 else frame.id
            if (animation.pinnedBackgroundId == frame.id) animation.pinnedBackgroundId = -1
            refreshToggles()
            applyOnionSkin()
            rebuildFrameStrip()
        }
        content.findViewById<TextView>(R.id.frameDuplicate).setOnClickListener {
            frameOptionsPopup?.dismiss()
            canvasView.duplicateLayer(frame.id)
            refreshFrameThumbs()
            rebuildFrameStrip()
        }
        content.findViewById<TextView>(R.id.frameClear).setOnClickListener {
            frameOptionsPopup?.dismiss()
            canvasView.clearLayer(frame.id)
            refreshFrameThumbs()
            rebuildFrameStrip()
        }
        content.findViewById<TextView>(R.id.frameDelete).setOnClickListener {
            frameOptionsPopup?.dismiss()
            if (animation.pinnedBackgroundId == frame.id) animation.pinnedBackgroundId = -1
            if (animation.pinnedForegroundId == frame.id) animation.pinnedForegroundId = -1
            canvasView.deleteLayer(frame.id)
            applyOnionSkin()
            refreshFrameThumbs()
            rebuildFrameStrip()
        }

        val density = resources.displayMetrics.density
        val popup = PopupWindow(
            content,
            (252f * density).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        )
        popup.isOutsideTouchable = true
        popup.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        popup.elevation = 14f * density
        popup.setOnDismissListener { frameOptionsPopup = null }
        popup.showAsDropDown(anchor, 0, (4f * density).toInt())
        animatePopoverIn(content, anchor)
        frameOptionsPopup = popup
    }

    private fun addAnimationFrame() {
        canvasView.addLayer()
        refreshFrameThumbs()
        rebuildFrameStrip()
    }

    /** Keyframe mode: tap a frame to add / remove a keyframe for that layer. */
    private fun toggleKeyframeAt(frame: LayerInfo, frameIndex: Int) {
        if (keyframes.hasKeyframe(frame.id, frameIndex)) {
            keyframes.removeKeyframe(frame.id, frameIndex)
            Toast.makeText(this, R.string.keyframe_removed, Toast.LENGTH_SHORT).show()
        } else {
            val current = keyframes.sample(frame.id, frameIndex)
                ?: floatArrayOf(0f, 0f, 1f, 0f, 1f)
            showKeyframeEditor(frame, frameIndex, current)
            Toast.makeText(this, R.string.keyframe_added, Toast.LENGTH_SHORT).show()
        }
        rebuildFrameStrip()
        applyKeyframeForFrame(frame.id, frameIndex)
    }

    /** Five-slider editor for a keyframe's transform (X, Y, Scale, Rotation, Opacity). */
    /** Reverses the frame order (top-to-bottom) for seamless return motions. */
    private fun reverseFrames() {
        val ids = frameLayers().map { it.id }
        if (ids.size < 2) return
        for (i in 0 until ids.size - 1) {
            for (k in 0 until ids.size - 1 - i) {
                canvasView.moveLayerDown(ids[i])
            }
        }
        rebuildFrameStrip()
    }

    /** Exports every frame as a numbered transparent PNG inside one ZIP archive. */
    private fun exportTransparentZip() {
        if (animExporting) return
        val frames = frameLayers()
        if (frames.isEmpty()) return
        animExporting = true
        val ids = frames.map { it.id }
        val holds = frames.map { animation.holdFor(it.id) }
        val bgWasVisible = currentLayers.firstOrNull { it.isBackground }?.isVisible ?: true
        canvasView.setBackgroundVisible(false)
        val out = java.io.ByteArrayOutputStream()
        val zip = java.util.zip.ZipOutputStream(out)
        var index = 0

        fun step() {
            if (index >= ids.size) {
                try {
                    zip.close()
                } catch (e: Exception) {
                    // ignore
                }
                canvasView.setBackgroundVisible(bgWasVisible)
                animExporting = false
                val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                Thread {
                    val uri = exportManager.saveBytes(
                        out.toByteArray(), "ProBrush-Frames-$stamp.zip", "application/zip"
                    )
                    runOnUiThread {
                        Toast.makeText(
                            this,
                            if (uri == null) R.string.pref_export_failed else R.string.pref_export_done,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }.start()
                return
            }
            val size = AnimationExporter.SIZE
            canvasView.renderFrameForExport(ids[index], size) { bitmap ->
                Thread {
                    try {
                        synchronized(zip) {
                            zip.putNextEntry(
                                java.util.zip.ZipEntry(
                                    "frame_" + String.format(Locale.US, "%03d", index + 1) + ".png"
                                )
                            )
                            bitmap.compress(Bitmap.CompressFormat.PNG, 100, zip)
                            zip.closeEntry()
                        }
                    } catch (e: Exception) {
                        // ignore a bad frame
                    }
                    index++
                    runOnUiThread { step() }
                }.start()
            }
        }
        step()
    }

    private fun showKeyframeEditor(frame: LayerInfo, frameIndex: Int, values: FloatArray) {
        val density = resources.displayMetrics.density
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20f * density).toInt(), (8f * density).toInt(), (20f * density).toInt(), 0)
        }
        val labels = intArrayOf(
            R.string.keyframe_translate_x, R.string.keyframe_translate_y,
            R.string.keyframe_scale, R.string.keyframe_rotation, R.string.keyframe_opacity
        )
        val mins = floatArrayOf(-1024f, -1024f, 0.1f, -180f, 0f)
        val maxs = floatArrayOf(1024f, 1024f, 3f, 180f, 1f)
        val state = values.copyOf()
        val seeks = ArrayList<SeekBar>()
        val labelViews = ArrayList<TextView>()

        fun fmt(i: Int): String = when (i) {
            0, 1 -> state[i].roundToInt().toString() + " px"
            2 -> (state[i] * 100f).roundToInt().toString() + "%"
            3 -> state[i].roundToInt().toString() + "\u00B0"
            else -> (state[i] * 100f).roundToInt().toString() + "%"
        }

        val easingRow = TextView(this)
        easingRow.text = "Easing: " + keyframes.easingAt(frame.id, frameIndex).label
        easingRow.setTextColor(Color.parseColor("#FF0A84FF"))
        easingRow.textSize = 13f
        easingRow.setPadding(0, (8f * density).toInt(), 0, (4f * density).toInt())
        easingRow.setOnClickListener {
            val next = keyframes.cycleEasing(frame.id, frameIndex)
            easingRow.text = "Easing: " + next.label
            applyKeyframeForFrame(frame.id, frameIndex)
        }
        box.addView(easingRow)

        for (i in 0 until 5) {
            val label = TextView(this)
            label.text = getString(labels[i]) + "  " + fmt(i)
            label.setTextColor(Color.parseColor("#FFECECF0"))
            label.textSize = 12f
            box.addView(label)
            labelViews.add(label)
            val seek = SeekBar(this)
            seek.max = 100
            seek.progress = ((state[i] - mins[i]) / (maxs[i] - mins[i]) * 100f).roundToInt().coerceIn(0, 100)
            box.addView(seek)
            seeks.add(seek)
        }
        for (i in 0 until 5) {
            seeks[i].setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    state[i] = mins[i] + (maxs[i] - mins[i]) * (progress / 100f)
                    labelViews[i].text = getString(labels[i]) + "  " + fmt(i)
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
        }

        AlertDialog.Builder(this)
            .setTitle(getString(R.string.keyframe_title) + "  " + frame.name)
            .setView(box)
            .setPositiveButton(R.string.dialog_ok) { _, _ ->
                keyframes.setKeyframe(frame.id, frameIndex, state[0], state[1], state[2], state[3], state[4])
                rebuildFrameStrip()
                applyKeyframeForFrame(frame.id, frameIndex)
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    /** Applies the interpolated keyframe transform of [layerId] at [frameIndex]. */
    private fun applyKeyframeForFrame(layerId: Int, frameIndex: Int) {
        val sample = keyframes.sample(layerId, frameIndex)
        if (sample == null) {
            canvasView.clearKeyframeTransform()
        } else {
            canvasView.setKeyframeTransform(
                layerId, sample[0], sample[1], sample[2], sample[3], sample[4]
            )
        }
    }

    /** Re-renders the 64x64 white-backed preview of every frame in the timeline. */
    private fun refreshFrameThumbs() {
        if (!animation.active) return
        for (frame in stripLayers()) canvasView.requestFrameThumbnail(frame.id)
    }

    private fun applyOnionSkin() {
        canvasView.setAnimationPins(
            animation.pinnedBackgroundId,
            animation.pinnedForegroundId,
            animation.blendPrimary
        )
        // Animation Assist: only the active / playing frame is composited; all other
        // frames stay hidden (paused onion skins are drawn separately).
        canvasView.setAnimationPreview(animation.active)
        if (!animation.active || animation.playing) {
            canvasView.setOnionSkin(false, 0, 0f)
            return
        }
        canvasView.setOnionSkin(true, animation.onionFrames, animation.onionOpacity)
    }

    private fun toggleAnimationPlayback() {
        if (animation.playing) stopAnimationPlayback() else startAnimationPlayback()
    }

    private fun startAnimationPlayback() {
        val frames = frameLayers()
        if (frames.isEmpty()) return
        animation.playing = true
        animPlayButton.text = getString(R.string.anim_pause)
        if (animationAudio.hasAudio) animationAudio.play(0L)
        animPlayIndex = frames.indexOfFirst { it.isActive }.coerceAtLeast(0)
        animPlayDirection = 1
        canvasView.setOnionSkin(false, 0, 0f)     // no onion skins during playback
        animHandler.removeCallbacksAndMessages(null)
        animHandler.post(animPlayRunnable)
    }

    private val animPlayRunnable = object : Runnable {
        override fun run() {
            if (!animation.playing) return
            val frames = frameLayers()
            if (frames.isEmpty()) {
                stopAnimationPlayback()
                return
            }
            animPlayIndex = animPlayIndex.coerceIn(0, frames.size - 1)
            val frame = frames[animPlayIndex]
            canvasView.setActiveLayer(frame.id)
            applyKeyframeForFrame(frame.id, animPlayIndex)
            applyCameraTrackAt(animPlayIndex)
            if (animation.multiTrack) applyMultiTrackFrame(animPlayIndex)
            val hold = animation.holdFor(frame.id)
            animHandler.postDelayed(this, (1000L / animation.fps.coerceIn(1, 30)) * hold)

            // advance
            when (animation.playbackMode) {
                PlaybackMode.LOOP -> animPlayIndex = (animPlayIndex + 1) % frames.size
                PlaybackMode.PING_PONG -> {
                    if (frames.size > 1) {
                        animPlayIndex += animPlayDirection
                        if (animPlayIndex >= frames.size - 1) {
                            animPlayIndex = frames.size - 1
                            animPlayDirection = -1
                        } else if (animPlayIndex <= 0) {
                            animPlayIndex = 0
                            animPlayDirection = 1
                        }
                    }
                }
                PlaybackMode.ONE_SHOT -> {
                    if (animPlayIndex >= frames.size - 1) {
                        stopAnimationPlayback()
                        return
                    }
                    animPlayIndex++
                }
            }
        }
    }

    private fun stopAnimationPlayback() {
        animationAudio.pause()
        animation.playing = false
        animHandler.removeCallbacksAndMessages(null)
        animPlayButton.text = getString(R.string.anim_play)
        applyOnionSkin()
        rebuildFrameStrip()
    }

    private fun showAnimationSettings() {
        animSettingsPopup?.dismiss()
        val content = layoutInflater.inflate(R.layout.popover_animation_settings, null)
        animFpsSeek = content.findViewById(R.id.animFpsSeek)
        animFpsLabel = content.findViewById(R.id.animFpsLabel)
        animOnionSeek = content.findViewById(R.id.animOnionSeek)
        animOnionLabel = content.findViewById(R.id.animOnionLabel)
        animOnionOpacitySeek = content.findViewById(R.id.animOnionOpacitySeek)
        animOnionOpacityLabel = content.findViewById(R.id.animOnionOpacityLabel)
        animModeButton = content.findViewById(R.id.animModeButton)

        animFpsSeek.max = 59
        animFpsSeek.progress = (animation.fps - 1).coerceIn(0, 59)
        animOnionSeek.max = 4
        animOnionSeek.progress = animation.onionFrames.coerceIn(0, 4)
        animOnionOpacitySeek.max = 100
        animOnionOpacitySeek.progress = (animation.onionOpacity * 100f).roundToInt()
        updateAnimationSettingsLabels()

        animFpsSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                animation.fps = progress + 1
                updateAnimationSettingsLabels()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        animOnionSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                animation.onionFrames = progress.coerceIn(0, 4)
                updateAnimationSettingsLabels()
                applyOnionSkin()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        animOnionOpacitySeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                animation.onionOpacity = (progress / 100f).coerceIn(0f, 1f)
                updateAnimationSettingsLabels()
                applyOnionSkin()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        animModeButton.setOnClickListener {
            val modes = PlaybackMode.values()
            animation.playbackMode = modes[(animation.playbackMode.ordinal + 1) % modes.size]
            updateAnimationSettingsLabels()
        }
        val blendToggle = content.findViewById<TextView>(R.id.animBlendToggle)
        animBlendToggle = blendToggle
        blendToggle.text = (if (animation.blendPrimary) "\u2713  " else "    ") +
            getString(R.string.anim_blend_primary)
        blendToggle.setOnClickListener {
            animation.blendPrimary = !animation.blendPrimary
            blendToggle.text = (if (animation.blendPrimary) "\u2713  " else "    ") +
                getString(R.string.anim_blend_primary)
            applyOnionSkin()
        }
        content.findViewById<TextView>(R.id.animExportButton).setOnClickListener {
            animSettingsPopup?.dismiss()
            exportAnimation()
        }
        content.findViewById<TextView>(R.id.animExportGifButton).setOnClickListener {
            animSettingsPopup?.dismiss()
            exportGifAnimation()
        }
        content.findViewById<TextView>(R.id.animAudioButton).setOnClickListener {
            animSettingsPopup?.dismiss()
            audioPicker.launch("audio/*")
        }

        val cameraToggle = content.findViewById<TextView>(R.id.animCameraTrackToggle)
        cameraToggle.text = (if (cameraTrack.enabled) "\u2713  " else "    ") +
            getString(R.string.anim_camera_track)
        cameraToggle.isSelected = cameraTrack.enabled
        cameraToggle.setOnClickListener {
            cameraTrack.enabled = !cameraTrack.enabled
            cameraToggle.text = (if (cameraTrack.enabled) "\u2713  " else "    ") +
                getString(R.string.anim_camera_track)
            cameraToggle.isSelected = cameraTrack.enabled
            updateCameraTrackUi()
            applyCameraTrackAt(animPlayIndex)
        }

        val keyframeToggle = content.findViewById<TextView>(R.id.animKeyframeToggle)
        keyframeToggle.text = (if (animation.keyframeMode) "\u2713  " else "    ") +
            getString(R.string.anim_keyframe_mode)
        keyframeToggle.setOnClickListener {
            animation.keyframeMode = !animation.keyframeMode
            keyframeToggle.text = (if (animation.keyframeMode) "\u2713  " else "    ") +
                getString(R.string.anim_keyframe_mode)
            if (!animation.keyframeMode) {
                canvasView.clearKeyframeTransform()
                rebuildFrameStrip()
            }
        }

        val density = resources.displayMetrics.density
        // Cap the scrollable popover at 60% of the screen and sit it above the timeline.
        val popupWidth = (272f * density).toInt()
        content.measure(
            View.MeasureSpec.makeMeasureSpec(popupWidth, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val maxHeight = (resources.displayMetrics.heightPixels * 0.6f).toInt()
        val popupHeight = content.measuredHeight.coerceAtMost(maxHeight)
        val popup = PopupWindow(content, popupWidth, popupHeight, true)
        popup.isOutsideTouchable = true
        popup.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        popup.elevation = 14f * density
        popup.setOnDismissListener { animSettingsPopup = null }
        popup.showAsDropDown(
            findViewById(R.id.animSettingsButton),
            0,
            -(popupHeight + (10f * density).toInt())
        )
        animatePopoverIn(content, findViewById(R.id.animSettingsButton))
        animSettingsPopup = popup
    }

    private fun contentHeightGuess(density: Float): Float = 320f * density

    private fun updateAnimationSettingsLabels() {
        animFpsLabel.text = "Frames Per Second  " + animation.fps
        animOnionLabel.text = "Onion Skin Frames  " + animation.onionFrames
        animOnionOpacityLabel.text =
            "Onion Skin Opacity  " + (animation.onionOpacity * 100f).roundToInt() + "%"
        animModeButton.text = "Playback Mode: " + animation.playbackMode.label
    }

    // ---- animation MP4 export ----------------------------------------------------

    private fun exportAnimation() {
        exportAnimationInternal(gif = false)
    }

    private fun exportGifAnimation() {
        exportAnimationInternal(gif = true)
    }

    private fun exportAnimationInternal(gif: Boolean) {
        if (!gif && animationAudio.hasAudio) animationExporter.setAudio(animationAudio.file())
        if (animExporting) return
        val frames = frameLayers()
        if (frames.isEmpty()) return
        stopAnimationPlayback()
        animExporting = true
        animExportGif = gif
        Toast.makeText(this, R.string.anim_exporting, Toast.LENGTH_SHORT).show()

        val started = if (gif) {
            animationExporter.beginGif(GIF_EXPORT_SIZE, GIF_EXPORT_SIZE, animation.fps)
        } else {
            animationExporter.begin(AnimationExporter.SIZE, AnimationExporter.SIZE, animation.fps)
        }
        if (!started) {
            animExporting = false
            Toast.makeText(this, R.string.anim_export_failed, Toast.LENGTH_SHORT).show()
            return
        }
        val ids = frames.map { it.id }
        val holds = frames.map { animation.holdFor(it.id) }
        renderAnimationFrame(ids, holds, 0)
    }

    private fun renderAnimationFrame(ids: List<Int>, holds: List<Int>, index: Int) {
        if (index >= ids.size) {
            Thread {
                val done: (android.net.Uri?) -> Unit = { uri ->
                    animExporting = false
                    if (uri == null) {
                        Toast.makeText(this, R.string.anim_export_failed, Toast.LENGTH_SHORT).show()
                    } else {
                        AlertDialog.Builder(this)
                            .setTitle(R.string.anim_export)
                            .setMessage(R.string.anim_exported)
                            .setPositiveButton(R.string.export_share) { _, _ ->
                                animationExporter.shareVideo(uri)
                            }
                            .setNegativeButton(R.string.dialog_close, null)
                            .show()
                    }
                }
                if (animExportGif) animationExporter.finishGif(done)
                else animationExporter.finish(done)
            }.start()
            return
        }
        val hold = holds[index].coerceIn(1, 24)
        val size = if (animExportGif) GIF_EXPORT_SIZE else AnimationExporter.SIZE
        // Bake the animated camera track (zoom / pan / rotation / shake) into the frame.
        applyCameraTrackAt(index)
        canvasView.renderFrameForExport(ids[index], size) { bitmap ->
            Thread {
                for (h in 0 until hold) {
                    if (animExportGif) animationExporter.pushGifFrame(bitmap)
                    else animationExporter.pushFrame(bitmap)
                }
                runOnUiThread { renderAnimationFrame(ids, holds, index + 1) }
            }.start()
        }
    }

    // =====================================================================
    // Layered PSD export (pure Kotlin PsdExporter)
    // =====================================================================

    private fun exportPsd() {
        if (pendingPsdExport) return
        pendingPsdExport = true
        Toast.makeText(this, R.string.psd_exporting, Toast.LENGTH_SHORT).show()
        canvasView.requestProjectCapture()
    }

    private fun writePsd(layers: List<LayerSaveData>) {
        val w = canvasWidth
        val h = canvasHeight
        val uri: android.net.Uri? = try {
            val psdLayers = ArrayList<PsdExporter.PsdLayer>()
            for (l in layers) {
                val bmp = l.bitmap
                if (bmp.width != w || bmp.height != h) continue
                val pixels = IntArray(w * h)
                bmp.getPixels(pixels, 0, w, 0, 0, w, h)
                psdLayers.add(
                    PsdExporter.PsdLayer(
                        name = l.name,
                        pixels = pixels,
                        opacity = (l.opacity * 255f).roundToInt().coerceIn(0, 255),
                        visible = l.visible,
                        blendKey = PsdExporter.blendKeyFor(l.blendId)
                    )
                )
            }
            // Flattened composite: alpha-over the layers bottom to top.
            val composite = IntArray(w * h)
            for (l in psdLayers) {
                val src = l.pixels
                for (i in 0 until w * h) {
                    val s = src[i]
                    val sa = ((s ushr 24) and 0xFF) / 255f
                    if (sa <= 0f) continue
                    val d = composite[i]
                    val da = ((d ushr 24) and 0xFF) / 255f
                    val outA = sa + da * (1f - sa)
                    if (outA <= 0f) continue
                    val sr = ((s ushr 16) and 0xFF) * sa
                    val sg = ((s ushr 8) and 0xFF) * sa
                    val sb = (s and 0xFF) * sa
                    val dr = ((d ushr 16) and 0xFF) * da * (1f - sa)
                    val dg = ((d ushr 8) and 0xFF) * da * (1f - sa)
                    val db = (d and 0xFF) * da * (1f - sa)
                    val or = ((sr + dr) / outA).toInt().coerceIn(0, 255)
                    val og = ((sg + dg) / outA).toInt().coerceIn(0, 255)
                    val ob = ((sb + db) / outA).toInt().coerceIn(0, 255)
                    val oa = (outA * 255f).toInt().coerceIn(0, 255)
                    composite[i] = (oa shl 24) or (or shl 16) or (og shl 8) or ob
                }
            }
            val file = java.io.File(cacheDir, "probrush_export.psd")
            java.io.FileOutputStream(file).use { out ->
                psdExporter.write(out, w, h, psdLayers, composite)
            }
            savePsdToDocuments(file)
        } catch (e: Exception) {
            null
        }
        val result = uri
        runOnUiThread {
            if (result == null) {
                Toast.makeText(this, R.string.psd_export_failed, Toast.LENGTH_SHORT).show()
            } else {
                AlertDialog.Builder(this)
                    .setTitle(R.string.action_export_psd)
                    .setMessage(R.string.psd_exported)
                    .setPositiveButton(R.string.export_share) { _, _ -> sharePsd(result) }
                    .setNegativeButton(R.string.dialog_close, null)
                    .show()
            }
        }
    }

    private fun savePsdToDocuments(file: java.io.File): android.net.Uri? {
        val name = "ProBrushStudio_" + System.currentTimeMillis() + ".psd"
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Downloads.DISPLAY_NAME, name)
                    put(android.provider.MediaStore.Downloads.MIME_TYPE, "image/vnd.adobe.photoshop")
                    put(
                        android.provider.MediaStore.Downloads.RELATIVE_PATH,
                        android.os.Environment.DIRECTORY_DOCUMENTS + "/ProBrushStudio"
                    )
                    put(android.provider.MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = contentResolver
                val uri = resolver.insert(
                    android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values
                ) ?: return null
                resolver.openOutputStream(uri)?.use { out ->
                    file.inputStream().use { it.copyTo(out) }
                }
                values.clear()
                values.put(android.provider.MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                uri
            } else {
                val dir = java.io.File(
                    android.os.Environment.getExternalStoragePublicDirectory(
                        android.os.Environment.DIRECTORY_DOCUMENTS
                    ),
                    "ProBrushStudio"
                )
                if (!dir.exists() && !dir.mkdirs()) return null
                val target = java.io.File(dir, name)
                file.inputStream().use { input ->
                    java.io.FileOutputStream(target).use { input.copyTo(it) }
                }
                android.net.Uri.fromFile(target)
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun sharePsd(uri: android.net.Uri) {
        try {
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "image/vnd.adobe.photoshop"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "Share PSD"))
        } catch (e: Exception) {
            // ignore
        }
    }

    // =====================================================================
    // 3D PBR painting mode
    // =====================================================================

    private fun loadObjModel(uri: android.net.Uri) {
        Thread {
            val mesh = try {
                val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                if (text != null) ObjModelLoader.parse(text) else null
            } catch (e: Exception) {
                null
            }
            runOnUiThread {
                if (mesh == null) {
                    Toast.makeText(this, R.string.pbr_obj_failed, Toast.LENGTH_SHORT).show()
                } else {
                    enter3dMode(mesh)
                }
            }
        }.start()
    }

    private fun enter3dMode(mesh: ObjMesh) {
        pbrMode = true
        pbrTopBar.visibility = View.VISIBLE
        model3dViewer.visibility = View.VISIBLE
        model3dViewer.onResume()
        model3dViewer.setMesh(mesh)
        canvasView.inputLocked = true
        fadeHud(0f, 150L)
    }

    private fun exit3dMode() {
        if (!pbrMode) return
        pbrMode = false
        pbrMaterialPopup?.dismiss()
        model3dViewer.visibility = View.GONE
        model3dViewer.onPause()
        pbrTopBar.visibility = View.GONE
        canvasView.inputLocked = false
        fadeHud(1f, 200L)
    }

    /** Procreate-style 3-channel material picker (Color / Roughness / Metallic). */
    private fun showPbrMaterialPopover() {
        pbrMaterialPopup?.dismiss()
        val content = layoutInflater.inflate(R.layout.popover_pbr_material, null)
        val albedoRow = content.findViewById<TextView>(R.id.pbrChannelAlbedo)
        val roughRow = content.findViewById<TextView>(R.id.pbrChannelRoughness)
        val metalRow = content.findViewById<TextView>(R.id.pbrChannelMetallic)
        val roughLabel = content.findViewById<TextView>(R.id.pbrRoughnessLabel)
        val metalLabel = content.findViewById<TextView>(R.id.pbrMetallicLabel)
        val roughSeek = content.findViewById<SeekBar>(R.id.pbrRoughnessSeek)
        val metalSeek = content.findViewById<SeekBar>(R.id.pbrMetallicSeek)

        fun refresh() {
            albedoRow.text = (if (model3dViewer.pbr.paintAlbedo) "\u2713  " else "    ") +
                getString(R.string.pbr_channel_albedo)
            roughRow.text = (if (model3dViewer.pbr.paintRoughness) "\u2713  " else "    ") +
                getString(R.string.pbr_channel_roughness)
            metalRow.text = (if (model3dViewer.pbr.paintMetallic) "\u2713  " else "    ") +
                getString(R.string.pbr_channel_metallic)
            roughLabel.text = "Brush Roughness  " +
                (model3dViewer.pbr.brushRoughness * 100f).roundToInt() + "%"
            metalLabel.text = "Brush Metallic  " +
                (model3dViewer.pbr.brushMetallic * 100f).roundToInt() + "%"
        }

        roughSeek.progress = (model3dViewer.pbr.brushRoughness * 100f).roundToInt()
        metalSeek.progress = (model3dViewer.pbr.brushMetallic * 100f).roundToInt()
        refresh()

        albedoRow.setOnClickListener {
            model3dViewer.pbr.paintAlbedo = !model3dViewer.pbr.paintAlbedo
            refresh()
        }
        roughRow.setOnClickListener {
            model3dViewer.pbr.paintRoughness = !model3dViewer.pbr.paintRoughness
            refresh()
        }
        metalRow.setOnClickListener {
            model3dViewer.pbr.paintMetallic = !model3dViewer.pbr.paintMetallic
            refresh()
        }
        roughSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                model3dViewer.pbr.brushRoughness = progress / 100f
                refresh()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        metalSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                model3dViewer.pbr.brushMetallic = progress / 100f
                refresh()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        val presetRows = intArrayOf(
            R.id.pbrPresetGold, R.id.pbrPresetSteel, R.id.pbrPresetClay,
            R.id.pbrPresetPlastic, R.id.pbrPresetChrome
        )
        for (i in presetRows.indices) {
            content.findViewById<TextView>(presetRows[i]).setOnClickListener {
                model3dViewer.pbr.applyPreset(i)
                roughSeek.progress = (model3dViewer.pbr.brushRoughness * 100f).roundToInt()
                metalSeek.progress = (model3dViewer.pbr.brushMetallic * 100f).roundToInt()
                refresh()
                model3dViewer.refreshMaterial()
            }
        }

        val density = resources.displayMetrics.density
        val popup = PopupWindow(content, (260f * density).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT, true)
        popup.isOutsideTouchable = true
        popup.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        popup.elevation = 14f * density
        popup.setOnDismissListener { pbrMaterialPopup = null }
        popup.showAsDropDown(findViewById(R.id.pbrMaterialButton), 0, (4f * density).toInt())
        pbrMaterialPopup = popup
    }

    // =====================================================================
    // Animated camera track (zoom / pan / rotation keyframes + impact shake)
    // =====================================================================

    private fun wireCameraTrack() {
        findViewById<TextView>(R.id.camKeyButton).setOnClickListener { v ->
            tick(v)
            val cam = canvasView.camera
            val panX = (cam.canvasWidth * 0.5f - cam.centerX)
            val panY = (cam.canvasHeight * 0.5f - cam.centerY)
            cameraTrack.setKeyframe(animPlayIndex, cam.zoom, panX, panY, cam.rotation)
            Toast.makeText(this, "Camera keyframe @ " + (animPlayIndex + 1), Toast.LENGTH_SHORT).show()
            applyCameraTrackAt(animPlayIndex)
        }
        findViewById<TextView>(R.id.camShakeButton).setOnClickListener { v ->
            tick(v)
            cameraTrack.addShake(animPlayIndex, 1f)
            applyCameraTrackAt(animPlayIndex)
        }
        updateCameraTrackUi()
    }

    private fun updateCameraTrackUi() {
        val on = cameraTrack.enabled
        findViewById<View>(R.id.cameraBar).visibility = if (on) View.VISIBLE else View.GONE
        findViewById<View>(R.id.cameraFrameOverlay).visibility = if (on) View.VISIBLE else View.GONE
    }

    /** Samples the camera track at [frame] and pushes it to the renderer. */
    private fun applyCameraTrackAt(frame: Int) {
        if (!cameraTrack.enabled) {
            canvasView.setCameraTrack(false, 1f, 0f, 0f, 0f)
            return
        }
        val s = cameraTrack.sample(frame)
        canvasView.setCameraTrack(true, s[0], s[1], s[2], s[3])
    }

    // =====================================================================
    // One-tap landscape / portrait orientation toggle (no reload, no data loss)
    // =====================================================================

    private fun toggleScreenOrientation() {
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        requestedOrientation = if (landscape) {
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    /** configChanges keeps the activity and GL state alive; just re-fit the camera. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        canvasView.refitAfterRotation()
        // Re-apply the immersive bars for the new window insets.
        applyImmersiveMode()
    }

    // =====================================================================
    // Manga Studio pack: panel cutter, speed lines, speech bubbles, screentones
    // =====================================================================

    private fun wireMangaStudio() {
        val overlay = findViewById<MangaToolOverlay>(R.id.mangaOverlay)
        overlay.camera = canvasView.camera
        overlay.onPoint = { x, y ->
            mangaCx = x
            mangaCy = y
            renderMangaPreview()
        }
        overlay.onKnife = { x1, y1, x2, y2 ->
            val tool = panelTool()
            tool.cut(x1, y1, x2, y2)
            mangaPushBitmap(tool.render())
            // Stay in Panel Cutter mode for unlimited consecutive cuts.
            overlay.begin(MangaToolOverlay.MODE_KNIFE, x1, y1, 0f)
        }

        fun bind(id: Int, tool: Int) {
            findViewById<TextView>(id).setOnClickListener { v ->
                tick(v)
                selectMangaTool(tool)
            }
        }
        bind(R.id.mangaPanelButton, 1)
        bind(R.id.mangaSpeedButton, 2)
        bind(R.id.mangaBubbleButton, 3)
        bind(R.id.mangaToneButton, 4)

        findViewById<TextView>(R.id.mangaBorderButton).setOnClickListener { v ->
            tick(v)
            val tool = panelTool()
            tool.resetPageBorder()
            mangaPushBitmap(tool.render())
        }
        findViewById<TextView>(R.id.mangaApplyButton).setOnClickListener { v ->
            tick(v)
            if (mangaLayerReady) {
                canvasView.mangaApply()
                mangaLayerReady = false
            }
            closeMangaStudio()
        }
        findViewById<TextView>(R.id.mangaCloseButton).setOnClickListener { v ->
            tick(v)
            closeMangaStudio()
        }
        findViewById<TextView>(R.id.mangaStyleButton).setOnClickListener { v ->
            tick(v)
            if (mangaTool == 2) {
                mangaStyle = (mangaStyle + 1) % 3
            } else {
                mangaBubbleStyle = (mangaBubbleStyle + 1) % 4
            }
            refreshMangaControls()
            renderMangaPreview()
        }

        val densitySeek = findViewById<SeekBar>(R.id.mangaDensitySeek)
        densitySeek.progress = mangaDensity - 20
        densitySeek.setOnSeekBarChangeListener(simpleSeek { p -> mangaDensity = p + 20; renderMangaPreview() })
        val radiusSeek = findViewById<SeekBar>(R.id.mangaRadiusSeek)
        radiusSeek.progress = mangaInner
        radiusSeek.setOnSeekBarChangeListener(simpleSeek { p -> mangaInner = p; renderMangaPreview() })
        val thickSeek = findViewById<SeekBar>(R.id.mangaThickSeek)
        thickSeek.progress = mangaThick * 10
        thickSeek.setOnSeekBarChangeListener(simpleSeek { p -> mangaThick = (p / 10).coerceAtLeast(1); renderMangaPreview() })
    }

    private fun simpleSeek(onChange: (Int) -> Unit): SeekBar.OnSeekBarChangeListener {
        return object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                onChange(progress)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        }
    }

    /** Shared panel polygon model for the Panel Cutter tool. */
    private fun panelTool(): MangaPanelTool {
        val existing = mangaPanelTool
        if (existing != null && existing.panels.isNotEmpty()) return existing
        val tool = MangaPanelTool(canvasWidth, canvasHeight)
        mangaPanelTool = tool
        return tool
    }

    private fun openMangaStudio() {
        mangaCx = canvasWidth * 0.5f
        mangaCy = canvasHeight * 0.5f
        findViewById<View>(R.id.mangaBar).visibility = View.VISIBLE
        canvasView.inputLocked = true
        refreshMangaControls()
    }

    private fun closeMangaStudio() {
        mangaTool = 0
        mangaLayerReady = false
        mangaPanelTool = null
        findViewById<View>(R.id.mangaBar).visibility = View.GONE
        findViewById<View>(R.id.mangaControls).visibility = View.GONE
        findViewById<MangaToolOverlay>(R.id.mangaOverlay).end()
        canvasView.inputLocked = false
    }

    private fun selectMangaTool(tool: Int) {
        if (tool == 4) {
            // Screentones: jump straight to the Manga brush category.
            closeMangaStudio()
            showBrushLibraryPopover()
            return
        }
        mangaTool = tool
        val overlay = findViewById<MangaToolOverlay>(R.id.mangaOverlay)
        findViewById<View>(R.id.mangaControls).visibility =
            if (tool == 2 || tool == 3) View.VISIBLE else View.GONE
        when (tool) {
            1 -> {
                overlay.begin(MangaToolOverlay.MODE_KNIFE, mangaCx, mangaCy, 0f)
                mangaHint(getString(R.string.manga_knife_hint))
            }
            2 -> {
                overlay.begin(MangaToolOverlay.MODE_POINT, mangaCx, mangaCy, 0f)
                renderMangaPreview()
            }
            3 -> {
                overlay.begin(MangaToolOverlay.MODE_BUBBLE, mangaCx, mangaCy, mangaBubbleRadius())
                renderMangaPreview()
            }
            else -> overlay.end()
        }
        refreshMangaControls()
    }

    private fun mangaBubbleRadius(): Float = 200f

    private fun refreshMangaControls() {
        val styleButton = findViewById<TextView>(R.id.mangaStyleButton)
        styleButton.text = if (mangaTool == 3) {
            getString(
                when (mangaBubbleStyle) {
                    0 -> R.string.manga_bubble_oval
                    1 -> R.string.manga_bubble_thought
                    2 -> R.string.manga_bubble_shout
                    else -> R.string.manga_bubble_narration
                }
            )
        } else {
            getString(
                when (mangaStyle) {
                    0 -> R.string.manga_style_radial
                    1 -> R.string.manga_style_parallel
                    else -> R.string.manga_style_flash
                }
            )
        }
    }

    private fun mangaHint(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    /** Renders the live preview of the active manga tool into the Manga layer. */
    private fun renderMangaPreview() {
        if (mangaTool == 2) {
            val bmp = MangaStudio.speedLines(
                canvasWidth, canvasHeight, mangaStyle, mangaDensity,
                mangaInner.toFloat(), mangaThick.toFloat(), mangaCx, mangaCy
            )
            mangaPushBitmap(bmp)
        } else if (mangaTool == 3) {
            val r = mangaBubbleRadius()
            val tailX = mangaCx + r * 0.9f
            val tailY = mangaCy + r * 1.15f
            val bmp = MangaStudio.speechBubble(
                canvasWidth, canvasHeight, mangaBubbleStyle, mangaCx, mangaCy, r, tailX, tailY
            )
            mangaPushBitmap(bmp)
        }
    }

    /** Creates the Manga layer once, then previews [bmp] into it. */
    private fun mangaPushBitmap(bmp: android.graphics.Bitmap) {
        if (!mangaLayerReady) {
            canvasView.mangaBegin()
            mangaLayerReady = true
        }
        canvasView.mangaPreview(bmp)
    }

    // =====================================================================
    // Live stabilizer HUD control (Off / Soft / Inking / Max + fine tune)
    // =====================================================================

    private fun showStabilizerPopover() {
        stabilizerPopup?.dismiss()
        val content = layoutInflater.inflate(R.layout.popover_stabilizer, null)
        val off = content.findViewById<TextView>(R.id.stabilizerOff)
        val soft = content.findViewById<TextView>(R.id.stabilizerSoft)
        val inking = content.findViewById<TextView>(R.id.stabilizerInking)
        val max = content.findViewById<TextView>(R.id.stabilizerMax)
        val fineLabel = content.findViewById<TextView>(R.id.stabilizerFineLabel)
        val seek = content.findViewById<SeekBar>(R.id.stabilizerSeek)

        fun refresh() {
            val level = canvasView.brush.stabilizerLevel
            fineLabel.text = getString(R.string.stab_fine) + "  " +
                (level * 100f).roundToInt() + "%"
            off.isSelected = level <= 0.001f
            soft.isSelected = level > 0.001f && level < 0.55f
            inking.isSelected = level >= 0.55f && level < 0.85f
            max.isSelected = level >= 0.85f
        }

        seek.progress = (canvasView.brush.stabilizerLevel * 100f).roundToInt().coerceIn(0, 100)
        refresh()

        fun setLevel(level: Float) {
            canvasView.brush.stabilizerLevel = level.coerceIn(0f, 1f)
            seek.progress = (canvasView.brush.stabilizerLevel * 100f).roundToInt()
            refresh()
        }
        off.setOnClickListener { setLevel(0f) }
        soft.setOnClickListener { setLevel(0.35f) }
        inking.setOnClickListener { setLevel(0.70f) }
        max.setOnClickListener { setLevel(0.95f) }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                canvasView.brush.stabilizerLevel = progress / 100f
                refresh()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        val density = resources.displayMetrics.density
        val popup = PopupWindow(content, (252f * density).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT, true)
        popup.isOutsideTouchable = true
        popup.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        popup.elevation = 14f * density
        popup.setOnDismissListener { stabilizerPopup = null }
        val anchor = findViewById<View>(R.id.stabilizerButton)
        popup.showAsDropDown(anchor, -(180f * density).toInt(), (6f * density).toInt())
        animatePopoverIn(content, anchor)
        stabilizerPopup = popup
    }

    // =====================================================================
    // Drawing Assist (magnetic stroke snap to the active guide)
    // =====================================================================

    private fun toggleDrawingAssist() {
        canvasView.assistEnabled = !canvasView.assistEnabled
        pushAssistParams()
    }

    /** Pushes the active guide geometry into the canvas view for the stroke snap. */
    private fun pushAssistParams() {
        canvasView.assistType = when (guideOverlay.type) {
            GuideType.GRID -> 1
            GuideType.ISOMETRIC -> 2
            GuideType.PERSPECTIVE -> 3
            else -> 0
        }
        canvasView.assistVpX = guideOverlay.vanishingX
        canvasView.assistVpY = guideOverlay.vanishingY
    }

    // =====================================================================
    // Crop & Resize canvas
    // =====================================================================

    private fun startCrop() {
        if (cropping) return
        cropping = true
        canvasView.inputLocked = true
        cropOverlay.begin(canvasView.camera.canvasWidth, canvasView.camera.canvasHeight)
        cropSizePill.text = "${canvasWidth} × ${canvasHeight} px"
        cropBar.visibility = View.VISIBLE
        fadeHud(0f, 150L)
    }

    private fun cancelCrop() {
        if (!cropping) return
        cropping = false
        cropOverlay.end()
        cropBar.visibility = View.GONE
        canvasView.inputLocked = false
        fadeHud(1f, 200L)
    }

    private fun applyCrop() {
        if (!cropping) return
        val r = cropOverlay.rect()
        val l = r[0].roundToInt().coerceAtLeast(0)
        val t = r[1].roundToInt().coerceAtLeast(0)
        val w = (r[2] - r[0]).roundToInt().coerceIn(256, 4096)
        val h = (r[3] - r[1]).roundToInt().coerceIn(256, 4096)
        cropping = false
        cropOverlay.end()
        cropBar.visibility = View.GONE
        canvasView.inputLocked = false
        fadeHud(1f, 200L)
        if (w != canvasWidth || h != canvasHeight || l != 0 || t != 0) {
            canvasWidth = w
            canvasHeight = h
            canvasView.resizeCanvas(w, h, l, t)
            Toast.makeText(this, "${w} × ${h} px", Toast.LENGTH_SHORT).show()
        }
    }

    // =====================================================================
    // Step 15: radial QuickMenu, Page Assist, preferences
    // =====================================================================

    /** Four-finger tap: distraction-free full-screen canvas mode. */
    private fun toggleFullScreen() {
        fullScreen = !fullScreen
        val targetAlpha = if (fullScreen) 0f else 1f
        val shift = if (fullScreen) -20f * resources.displayMetrics.density else 0f
        for (v in listOf(topBar, sideBar)) {
            v.animate().cancel()
            if (!fullScreen) v.visibility = View.VISIBLE
            v.animate()
                .alpha(targetAlpha)
                .translationY(shift)
                .setDuration(180L)
                .withEndAction {
                    if (fullScreen) v.visibility = View.INVISIBLE
                }
                .start()
        }
        if (fullScreen) {
            fullScreenRestore.visibility = View.VISIBLE
            showToastPill(getString(R.string.fullscreen_hint))
        } else {
            fullScreenRestore.visibility = View.GONE
        }
    }

    private fun wireQuickMenu() {
        quickMenu.onAction = { action -> runQuickAction(action) }
        quickMenu.onReassign = { index -> showQuickActionPicker(index) }
        quickMenu.onDismiss = { }
        canvasView.onFullScreenTap = { toggleFullScreen() }
        fullScreenRestore = findViewById(R.id.fullScreenRestore)
        fullScreenRestore.setOnClickListener { if (fullScreen) toggleFullScreen() }
    }

    private fun showQuickMenu(_screenX: Float, _screenY: Float) {
        // The radial QuickMenu always opens at the exact centre of the screen so all
        // six slices stay fully visible and never clip off the left edge.
        quickMenu.showCentered()
    }

    private fun runQuickAction(action: String) {
        val activeId = currentLayers.firstOrNull { it.isActive }?.id ?: -1
        when (action) {
            QuickMenuView.ACTION_FLIP -> setCanvasFlip(!flipCanvas)
            QuickMenuView.ACTION_CLEAR -> if (activeId > 0) canvasView.clearLayer(activeId)
            QuickMenuView.ACTION_MERGE -> canvasView.mergeDown()
            QuickMenuView.ACTION_NEW_LAYER -> canvasView.addLayer()
            QuickMenuView.ACTION_DUPLICATE -> if (activeId > 0) canvasView.duplicateLayer(activeId)
            QuickMenuView.ACTION_RESET_VIEW -> canvasView.resetView()
        }
    }

    /** Glassmorphic QuickMenu shortcut picker (replaces the old AlertDialog). */
    private fun showQuickActionPicker(index: Int) {
        val density = resources.displayMetrics.density
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.background = GradientDrawable().apply {
            cornerRadius = 22f * density
            setColor(0xF21C1C1E.toInt())
            setStroke((1f * density).toInt(), 0xFF38383C.toInt())
        }
        card.setPadding(
            (18f * density).toInt(), (16f * density).toInt(),
            (18f * density).toInt(), (14f * density).toInt()
        )

        val title = TextView(this)
        title.text = getString(R.string.quickmenu_shortcut_title)
        title.setTextColor(Color.parseColor("#FFF5F5F7"))
        title.textSize = 16f
        title.setTypeface(title.typeface, android.graphics.Typeface.BOLD)
        card.addView(title)

        val scroll = android.widget.ScrollView(this)
        scroll.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        val list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        scroll.addView(list)

        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(card)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.window?.setDimAmount(0.5f)
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        dialog.window?.setLayout(
            (290f * density).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )

        for (action in QuickMenuView.ALL_ACTIONS) {
            val row = TextView(this)
            row.text = action
            row.setTextColor(Color.parseColor("#FFF5F5F7"))
            row.textSize = 13f
            row.gravity = android.view.Gravity.CENTER_VERTICAL
            row.setPadding((12f * density).toInt(), 0, (12f * density).toInt(), 0)
            row.background = GradientDrawable().apply {
                cornerRadius = 12f * density
                setColor(0xFF2C2C2E.toInt())
            }
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, (40f * density).toInt()
            )
            lp.topMargin = (8f * density).toInt()
            row.layoutParams = lp
            row.isClickable = true
            row.setOnClickListener {
                tick(it)
                quickMenu.actions[index] = action
                dialog.dismiss()
            }
            list.addView(row)
        }
        card.addView(scroll)

        val cancel = TextView(this)
        cancel.text = getString(R.string.dialog_cancel)
        cancel.setTextColor(Color.parseColor("#FFF5F5F7"))
        cancel.textSize = 13f
        cancel.gravity = android.view.Gravity.CENTER
        cancel.background = GradientDrawable().apply {
            cornerRadius = 18f * density
            setColor(0xFF2C2C2E.toInt())
        }
        val clp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, (38f * density).toInt()
        )
        clp.topMargin = (12f * density).toInt()
        cancel.layoutParams = clp
        cancel.isClickable = true
        cancel.setOnClickListener { dialog.dismiss() }
        card.addView(cancel)

        dialog.setOnShowListener {
            card.post {
                ProcreateSpringAnimator.popIn(card, card.width / 2f, card.height / 2f)
            }
        }
        dialog.show()
    }

    // ---- Page Assist --------------------------------------------------------------

    private fun togglePageAssist() {
        pageAssistActive = !pageAssistActive
        pageStrip.visibility = if (pageAssistActive) View.VISIBLE else View.GONE
        if (pageAssistActive) rebuildPageStrip()
    }

    private fun rebuildPageStrip() {
        pageStripRow.removeAllViews()
        val pages = stripLayers()
        val density = resources.displayMetrics.density
        for ((index, page) in pages.withIndex()) {
            val chip = TextView(this)
            chip.text = getString(R.string.page_label, index + 1)
            chip.textSize = 12f
            chip.setPadding(
                (12f * density).toInt(), (8f * density).toInt(),
                (12f * density).toInt(), (8f * density).toInt()
            )
            chip.setBackgroundResource(
                if (page.isActive) R.drawable.bg_frame_thumb_active else R.drawable.bg_frame_thumb
            )
            chip.setTextColor(Color.parseColor("#FFECECF0"))
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.rightMargin = (6f * density).toInt()
            chip.layoutParams = lp
            chip.setOnClickListener {
                canvasView.setActiveLayer(page.id)
                rebuildPageStrip()
            }
            chip.setOnLongClickListener {
                showPageMenu(page)
                true
            }
            pageStripRow.addView(chip)
        }
        val add = TextView(this)
        add.text = getString(R.string.page_add)
        add.textSize = 12f
        add.setPadding(
            (12f * density).toInt(), (8f * density).toInt(),
            (12f * density).toInt(), (8f * density).toInt()
        )
        add.setBackgroundResource(R.drawable.bg_pill)
        add.setTextColor(Color.parseColor("#FF4DA3FF"))
        add.setOnClickListener {
            canvasView.addLayer()
            rebuildPageStrip()
        }
        pageStripRow.addView(add)
    }

    private fun showPageMenu(page: LayerInfo) {
        val items = arrayOf("Move Up", "Move Down", "Delete Page")
        AlertDialog.Builder(this)
            .setTitle(page.name)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> canvasView.moveLayerUp(page.id)
                    1 -> canvasView.moveLayerDown(page.id)
                    2 -> canvasView.deleteLayer(page.id)
                }
                rebuildPageStrip()
            }
            .show()
    }

    // ---- Preferences ----------------------------------------------------------------

    private fun showPrefsPopover() {
        prefsPopup?.dismiss()
        val content = layoutInflater.inflate(R.layout.popover_prefs, null)
        val leftRow = content.findViewById<TextView>(R.id.prefLeftHanded)
        val dynRow = content.findViewById<TextView>(R.id.prefDynamicBrush)
        val flipRow = content.findViewById<TextView>(R.id.prefFlipCanvas)

        fun refresh() {
            leftRow.text = (if (leftHanded) "\u2713  " else "    ") +
                getString(R.string.pref_left_handed)
            dynRow.text = (if (canvasView.dynamicBrushScale) "\u2713  " else "    ") +
                getString(R.string.pref_dynamic_brush)
            flipRow.text = (if (flipCanvas) "\u2713  " else "    ") +
                getString(R.string.pref_flip_canvas)
        }
        refresh()

        leftRow.setOnClickListener {
            leftHanded = !leftHanded
            applyLeftHanded()
            refresh()
        }
        dynRow.setOnClickListener {
            canvasView.dynamicBrushScale = !canvasView.dynamicBrushScale
            refresh()
        }
        flipRow.setOnClickListener {
            setCanvasFlip(!flipCanvas)
            refresh()
        }

        val density = resources.displayMetrics.density
        val popup = PopupWindow(content, (260f * density).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT, true)
        popup.isOutsideTouchable = true
        popup.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        popup.elevation = 14f * density
        popup.setOnDismissListener { prefsPopup = null }
        popup.showAsDropDown(canvasActionsButton, 0, (6f * density).toInt())
        animatePopoverIn(content, canvasActionsButton)
        prefsPopup = popup
    }

    /** Mirrors the size / opacity sidebar capsule to the right edge. */
    private fun applyLeftHanded() {
        val lp = sideBar.layoutParams as? android.widget.FrameLayout.LayoutParams ?: return
        val density = resources.displayMetrics.density
        lp.gravity = if (leftHanded) {
            android.view.Gravity.END or android.view.Gravity.CENTER_VERTICAL
        } else {
            android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
        }
        lp.marginStart = (8f * density).toInt()
        lp.marginEnd = (8f * density).toInt()
        sideBar.layoutParams = lp
    }

    private fun setCanvasFlip(flip: Boolean) {
        flipCanvas = flip
        canvasView.scaleX = if (flip) -1f else 1f
    }

    // =====================================================================
    // Custom PNG stamp brush creator
    // =====================================================================

    private fun showCustomBrushCreator(adapter: BrushAdapter, list: ListView) {
        val content = layoutInflater.inflate(R.layout.dialog_custom_brush, null)
        val nameEdit = content.findViewById<EditText>(R.id.cbName)
        val grainSpinner = content.findViewById<Spinner>(R.id.cbGrain)
        val shapeSpinner = content.findViewById<Spinner>(R.id.cbShape)
        val shapeNames = listOf(getString(R.string.brush_asset_none)) +
            brushAssetLoader.shapeNames().map { brushAssetLoader.labelFor(it) }
        val grainNames = listOf(getString(R.string.brush_asset_none)) +
            brushAssetLoader.grainNames().map { brushAssetLoader.labelFor(it) }
        shapeSpinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_item, shapeNames
        )
        grainSpinner.adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_item, grainNames
        )
        val spacingSeek = content.findViewById<SeekBar>(R.id.cbSpacing)
        val scatterSeek = content.findViewById<SeekBar>(R.id.cbScatter)
        val jitterSeek = content.findViewById<SeekBar>(R.id.cbJitter)
        val streamlineSeek = content.findViewById<SeekBar>(R.id.cbStreamline)
        val taperSeek = content.findViewById<SeekBar>(R.id.cbTaper)
        val spacingLabel = content.findViewById<TextView>(R.id.cbSpacingLabel)
        val scatterLabel = content.findViewById<TextView>(R.id.cbScatterLabel)
        val jitterLabel = content.findViewById<TextView>(R.id.cbJitterLabel)
        val streamlineLabel = content.findViewById<TextView>(R.id.cbStreamlineLabel)
        val taperLabel = content.findViewById<TextView>(R.id.cbTaperLabel)
        val preview = content.findViewById<BrushStrokePreview>(R.id.cbPreview)
        content.findViewById<TextView>(R.id.cbGrainLabel).text =
            getString(R.string.brush_grain_label)

        spacingSeek.progress = 8
        scatterSeek.progress = 10
        jitterSeek.progress = 30
        streamlineSeek.progress = 20
        taperSeek.progress = 50
        customStamp = null

        fun buildPreset(): BrushPreset {
            val preset = BrushPreset(
                id = "custom-preview",
                name = nameEdit.text.toString().ifBlank { "Custom Brush" },
                category = BrushPresets.CUSTOM,
                textureKind = BrushTextureKind.CUSTOM,
                size = 44f,
                opacity = 1f,
                flow = 0.9f,
                spacing = spacingSeek.progress / 100f,
                hardness = 0.8f,
                scatter = scatterSeek.progress / 100f,
                angle = 0f,
                rotationJitter = jitterSeek.progress / 100f,
                grain = 0.4f,
                wetEdge = 0f,
                streamline = streamlineSeek.progress / 100f,
                taper = taperSeek.progress / 100f,
                pressureSize = 0.4f,
                pressureOpacity = 0.3f
            )
            preset.stampBitmap = customStamp
            val shapeIdx = shapeSpinner.selectedItemPosition - 1
            if (shapeIdx >= 0 && shapeIdx < brushAssetLoader.shapeNames().size) {
                preset.assetShape = brushAssetLoader.shapeNames()[shapeIdx]
            }
            val grainIdx = grainSpinner.selectedItemPosition - 1
            if (grainIdx >= 0 && grainIdx < brushAssetLoader.grainNames().size) {
                preset.assetGrain = brushAssetLoader.grainNames()[grainIdx]
            }
            return preset
        }

        fun refresh() {
            spacingLabel.text = getString(R.string.brush_custom_spacing) + "  " +
                spacingSeek.progress + "%"
            scatterLabel.text = getString(R.string.brush_custom_scatter) + "  " +
                scatterSeek.progress + "%"
            jitterLabel.text = getString(R.string.brush_custom_jitter) + "  " +
                (jitterSeek.progress * 3.6f).roundToInt() + "\u00B0"
            streamlineLabel.text = getString(R.string.brush_custom_streamline) + "  " +
                streamlineSeek.progress + "%"
            taperLabel.text = getString(R.string.brush_custom_taper) + "  " +
                taperSeek.progress + "%"
            preview.preset = buildPreset()
            preview.invalidate()
        }

        customStampRefresh = { refresh() }
        refresh()

        content.findViewById<TextView>(R.id.cbImport).setOnClickListener {
            customStampPicker.launch("image/*")
        }
        content.findViewById<TextView>(R.id.cbSelection).setOnClickListener {
            pendingStampCapture = true
            canvasView.requestProjectCapture()
        }
        for (seek in arrayOf(spacingSeek, scatterSeek, jitterSeek, streamlineSeek, taperSeek)) {
            seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    refresh()
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
        }

        AlertDialog.Builder(this)
            .setTitle(R.string.brush_custom_title)
            .setView(content)
            .setPositiveButton(R.string.brush_custom_save) { _, _ ->
                val shapeIdx = shapeSpinner.selectedItemPosition - 1
                val shapeName = if (shapeIdx >= 0 && shapeIdx < brushAssetLoader.shapeNames().size) {
                    brushAssetLoader.shapeNames()[shapeIdx]
                } else null
                val grainIdx = grainSpinner.selectedItemPosition - 1
                val grainName = if (grainIdx >= 0 && grainIdx < brushAssetLoader.grainNames().size) {
                    brushAssetLoader.grainNames()[grainIdx]
                } else null
                val stamp = customStamp
                if (stamp == null && shapeName == null) {
                    Toast.makeText(this, R.string.brush_custom_need_stamp, Toast.LENGTH_SHORT).show()
                } else {
                    val saved = customBrushCreator.save(
                        nameEdit.text.toString(),
                        stamp ?: android.graphics.Bitmap.createBitmap(2, 2, android.graphics.Bitmap.Config.ARGB_8888),
                        grainIdx + 1,
                        spacingSeek.progress / 100f,
                        scatterSeek.progress / 100f,
                        jitterSeek.progress / 100f,
                        streamlineSeek.progress / 100f,
                        taperSeek.progress / 100f,
                        shapeName,
                        grainName
                    )
                    if (saved != null) {
                        adapter.setCustomBrushes(
                            customBrushCreator.list() + customBrushCreator.assetPresets(brushAssetLoader)
                        )
                        adapter.setCategory(BrushPresets.CUSTOM)
                        list.setSelection(0)
                        Toast.makeText(this, R.string.brush_custom_saved, Toast.LENGTH_SHORT).show()
                        applyPreset(saved)
                    }
                }
            }
            .setNegativeButton(R.string.dialog_cancel) { _, _ ->
                customStampRefresh = null
                customStamp = null
            }
            .setOnCancelListener {
                customStampRefresh = null
                customStamp = null
            }
            .show()
    }

    // =====================================================================
    // Step 13: tone curves, GPU filters, distort / mesh warp
    // =====================================================================

    private fun wireCurvesAndFilters() {
        curvesView.onCurveChanged = {
            if (adjustment.active && adjustment.kind == AdjustmentKind.CURVES) {
                pushCurveLut()
                updateAdjustmentPreview()
            }
        }
        findViewById<TextView>(R.id.curveChannelRgb).setOnClickListener { setCurveChannel(0) }
        findViewById<TextView>(R.id.curveChannelRed).setOnClickListener { setCurveChannel(1) }
        findViewById<TextView>(R.id.curveChannelGreen).setOnClickListener { setCurveChannel(2) }
        findViewById<TextView>(R.id.curveChannelBlue).setOnClickListener { setCurveChannel(3) }
        findViewById<TextView>(R.id.curveResetButton).setOnClickListener { curvesView.reset() }
        updateCurveChannelTabs()

        adjustPaletteButton.setOnClickListener {
            adjustment.gradientPalette =
                (adjustment.gradientPalette + 1) % GradientPalettes.NAMES.size
            pushGradientPalette()
            updateAdjustmentLabels()
            updateAdjustmentPreview()
        }

        transformModeUniform.setOnClickListener { setSelectionWarpMode(0) }
        transformModeDistort.setOnClickListener { setSelectionWarpMode(1) }
        transformModeWarp.setOnClickListener { setSelectionWarpMode(2) }
        updateWarpTabs()
    }

    private fun setCurveChannel(channel: Int) {
        curvesView.channel = channel
        updateCurveChannelTabs()
    }

    private fun updateCurveChannelTabs() {
        findViewById<TextView>(R.id.curveChannelRgb).isSelected = curvesView.channel == 0
        findViewById<TextView>(R.id.curveChannelRed).isSelected = curvesView.channel == 1
        findViewById<TextView>(R.id.curveChannelGreen).isSelected = curvesView.channel == 2
        findViewById<TextView>(R.id.curveChannelBlue).isSelected = curvesView.channel == 3
    }

    private fun pushCurveLut() {
        curvesView.buildLut(curveLut)
        canvasView.setCurveLut(curveLut)
    }

    private fun pushGradientPalette() {
        val palette = GradientPalettes.COLORS[adjustment.gradientPalette.coerceIn(
            0, GradientPalettes.COLORS.size - 1
        )]
        canvasView.setGradientPalette(palette[0], palette[1], palette[2])
    }

    private fun setSelectionWarpMode(mode: Int) {
        val sel = canvasView.selection
        sel.warpMode = mode
        if (mode != 0) sel.resetMeshFromTransform()
        canvasView.pushSelectionWarp()
        updateWarpTabs()
    }

    private fun updateWarpTabs() {
        val mode = canvasView.selection.warpMode
        transformModeUniform.isSelected = mode == 0
        transformModeDistort.isSelected = mode == 1
        transformModeWarp.isSelected = mode == 2
    }

    // =====================================================================
    // Step 11: ColorDrop + typography text tool
    // =====================================================================

    private fun wireColorDrop() {
        colorDropSeek.max = 100
        colorDropSeek.progress = 33          // 5% + 33 * 0.9% = 35%
        colorDropSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                colorDrop.threshold = 0.05f + progress * 0.009f   // 5% .. 95%
                updateColorDropLabel()
                scheduleColorDropFill()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        findViewById<TextView>(R.id.colorDropApply).setOnClickListener { applyColorDrop() }
        findViewById<TextView>(R.id.colorDropCancel).setOnClickListener { cancelColorDrop() }
        canvasView.onColorDropPixels = { pixels, w, h -> onColorDropPixels(pixels, w, h) }

        // The disc is both a tap target (colour wheel) and the ColorDrop drag source:
        // a single OnTouchListener decides which, and blocks the toolbar scroll view
        // from stealing the gesture while dragging.
        val dragSlop = 12f * resources.displayMetrics.density
        colorDisc.setOnTouchListener(object : View.OnTouchListener {
            private var downX = 0f
            private var downY = 0f
            private var isDraggingColorDrop = false

            override fun onTouch(v: View, event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.rawX
                        downY = event.rawY
                        isDraggingColorDrop = false
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dist = hypot(event.rawX - downX, event.rawY - downY)
                        if (!isDraggingColorDrop && dist > dragSlop) {
                            isDraggingColorDrop = true
                            colorPopup?.dismiss()      // the wheel stays closed while dragging
                            styleDroplet(canvasView.brush.color)
                            colorDroplet.visibility = View.VISIBLE
                        }
                        if (isDraggingColorDrop) moveDroplet(event.rawX, event.rawY)
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (isDraggingColorDrop) {
                            colorDroplet.visibility = View.GONE
                            startColorDrop(event.rawX, event.rawY)
                        } else {
                            toggleColorWheel()
                        }
                        isDraggingColorDrop = false
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                        return true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        colorDroplet.visibility = View.GONE
                        isDraggingColorDrop = false
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                        return true
                    }
                }
                return false
            }
        })
    }

    /** Tap on the colour disc: open or close the colour wheel popover. */
    private fun toggleColorWheel() {
        val existing = colorPopup
        if (existing != null && existing.isShowing) {
            existing.dismiss()
            return
        }
        tick(colorDisc)
        showColorPopover(canvasView.brush.color) { picked ->
            canvasView.brush.color = picked
            colorDisc.color = picked
        }
    }

    /** Centres the ColorDrop ghost pill under the finger (parent coordinates). */
    private fun moveDroplet(rawX: Float, rawY: Float) {
        val parentView = colorDroplet.parent as? View ?: return
        val loc = IntArray(2)
        parentView.getLocationOnScreen(loc)
        colorDroplet.x = rawX - loc[0] - colorDroplet.width * 0.5f
        colorDroplet.y = rawY - loc[1] - colorDroplet.height * 0.5f
    }

    private fun styleDroplet(color: Int) {
        val d = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(color)
            setStroke((2f * resources.displayMetrics.density).toInt(), Color.WHITE)
        }
        colorDroplet.background = d
    }

    private fun startColorDrop(screenX: Float, screenY: Float) {
        val loc = IntArray(2)
        canvasView.getLocationOnScreen(loc)
        val vx = screenX - loc[0]
        val vy = screenY - loc[1]
        if (vx < 0f || vy < 0f || vx > canvasView.width || vy > canvasView.height) return
        canvasView.camera.screenToCanvas(vx, vy, dropCanvasPoint)
        val cx = dropCanvasPoint[0]
        val cy = dropCanvasPoint[1]
        if (cx < 0f || cy < 0f ||
            cx > canvasView.camera.canvasWidth || cy > canvasView.camera.canvasHeight
        ) return
        colorDropSeedX = cx.toInt()
        colorDropSeedY = cy.toInt()
        colorDrop.threshold = 0.05f + colorDropSeek.progress * 0.009f
        colorDrop.active = true
        canvasView.colorDropBegin()
    }

    private fun onColorDropPixels(pixels: IntArray, w: Int, h: Int) {
        colorDrop.setSource(pixels, w, h)
        colorDropPixels = pixels
        colorDropBar.visibility = View.VISIBLE
        updateColorDropLabel()
        runColorDropFill()
    }

    private fun updateColorDropLabel() {
        colorDropLabel.text =
            getString(R.string.colordrop_threshold, (colorDrop.threshold * 100f).roundToInt())
    }

    private fun scheduleColorDropFill() {
        if (!colorDrop.active) return
        dropHandler.removeCallbacksAndMessages(null)
        dropHandler.postDelayed({ runColorDropFill() }, 90L)
    }

    private fun runColorDropFill() {
        if (!colorDrop.active) return
        val sx = colorDropSeedX
        val sy = colorDropSeedY
        val color = canvasView.brush.color
        val threshold = colorDrop.threshold
        Thread {
            colorDrop.threshold = threshold
            val filled = colorDrop.fill(sx, sy, color)
            if (filled != null) {
                runOnUiThread {
                    if (colorDrop.active) canvasView.colorDropPreview(filled)
                }
            }
        }.start()
    }

    private fun applyColorDrop() {
        canvasView.colorDropCommit()
        soundFx.playColorDrop()
        finishColorDrop()
    }

    private fun cancelColorDrop() {
        canvasView.colorDropCancel()
        finishColorDrop()
    }

    private fun finishColorDrop() {
        colorDrop.active = false
        colorDrop.clearSource()
        colorDropPixels = null
        dropHandler.removeCallbacksAndMessages(null)
        colorDropBar.visibility = View.GONE
    }

    // ---- typography text tool ----------------------------------------------------

    private fun wireTextTool() {
        textSizeSeek.max = 100
        textSizeSeek.progress = 32
        textSpacingSeek.max = 100
        textSpacingSeek.progress = 14

        textSizeSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                textTool.fontSize = 40f + progress * 4.4f
                updateTextLabels()
                updateTextPreview()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        textSpacingSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                textTool.letterSpacing = -0.05f + progress * 0.0035f
                updateTextLabels()
                updateTextPreview()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        textFontButton.setOnClickListener {
            val fonts = TextFont.values()
            textTool.font = fonts[(textTool.font.ordinal + 1) % fonts.size]
            updateTextLabels()
            updateTextPreview()
        }
        textAlignButton.setOnClickListener {
            val aligns = TextAlign.values()
            textTool.align = aligns[(textTool.align.ordinal + 1) % aligns.size]
            updateTextLabels()
            updateTextPreview()
        }
        findViewById<TextView>(R.id.textColorButton).setOnClickListener {
            showColorPopover(canvasView.brush.color) { picked ->
                canvasView.brush.color = picked
                colorDisc.color = picked
                textTool.color = picked
                updateTextPreview()
            }
        }
        findViewById<TextView>(R.id.textApplyButton).setOnClickListener { applyTextTool() }
        findViewById<TextView>(R.id.textCancelButton).setOnClickListener { cancelTextTool() }

        textInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) {
                textTool.text = s?.toString() ?: ""
                updateTextPreview()
            }
        })

        canvasView.onTextTransform = {
            textTool.centerX = canvasView.textCenterX
            textTool.centerY = canvasView.textCenterY
            textTool.scale = canvasView.textScale
            textTool.rotation = canvasView.textRotation
            updateTextPreview()
        }
    }

    private fun startTextTool() {
        if (textTool.active) return
        textTool.active = true
        textTool.reset()
        textTool.color = canvasView.brush.color
        textTool.centerX = canvasView.camera.canvasWidth * 0.5f
        textTool.centerY = canvasView.camera.canvasHeight * 0.5f
        canvasView.textCenterX = textTool.centerX
        canvasView.textCenterY = textTool.centerY
        canvasView.textScale = 1f
        canvasView.textRotation = 0f
        canvasView.textEditing = true
        canvasView.textBegin()

        textEntryBar.visibility = View.VISIBLE
        textBar.visibility = View.VISIBLE
        fadeHud(0f, 150L)
        textInput.setText(textTool.text)
        textInput.setSelection(textTool.text.length)
        textInput.requestFocus()
        updateTextLabels()
        updateTextPreview()
    }

    private fun updateTextLabels() {
        textFontButton.text = textTool.font.label
        textAlignButton.text = textTool.align.label
        textSizeLabel.text = "Size  " + textTool.fontSize.roundToInt() + " px"
        textSpacingLabel.text = "Spacing  " + (textTool.letterSpacing * 100f).roundToInt() + "%"
    }

    private fun updateTextPreview() {
        if (!textTool.active) return
        val bitmap = textTool.rasterize()
        canvasView.textCenterX = textTool.centerX
        canvasView.textCenterY = textTool.centerY
        canvasView.textScale = textTool.scale
        canvasView.textRotation = textTool.rotation
        canvasView.textUpdate(bitmap)
    }

    private fun applyTextTool() {
        canvasView.textApply()
        finishTextTool()
    }

    private fun cancelTextTool() {
        canvasView.textCancel()
        finishTextTool()
    }

    private fun finishTextTool() {
        textTool.active = false
        canvasView.textEditing = false
        textEntryBar.visibility = View.GONE
        textBar.visibility = View.GONE
        textInput.clearFocus()
        val imm = getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
        imm?.hideSoftInputFromWindow(textInput.windowToken, 0)
        textTool.release()
        fadeHud(1f, 200L)
        updateSelectionBars()
    }

    // =====================================================================
    // Step 10: time-lapse + liquify
    // =====================================================================

    /** Asks the renderer for a 720x720 keyframe; the frame is appended when it arrives. */
    private fun captureTimeLapse() {
        canvasView.requestTimeLapseFrame()
    }

    private fun showTimeLapseReplay() {
        val count = timeLapse.frameCount()
        if (count <= 0) {
            Toast.makeText(this, R.string.timelapse_empty, Toast.LENGTH_SHORT).show()
            return
        }
        val content = layoutInflater.inflate(R.layout.dialog_timelapse, null)
        val image = content.findViewById<ImageView>(R.id.tlFrame)
        val counter = content.findViewById<TextView>(R.id.tlCounter)
        val seek = content.findViewById<SeekBar>(R.id.tlSeek)
        val play = content.findViewById<TextView>(R.id.tlPlayButton)

        tlIndex = 0
        tlPlaying = false
        seek.max = (count - 1).coerceAtLeast(0)

        fun showFrame(index: Int) {
            tlIndex = index.coerceIn(0, count - 1)
            val bmp = timeLapse.loadFrame(tlIndex)
            if (bmp != null) image.setImageBitmap(bmp)
            counter.text = "Frame " + (tlIndex + 1) + " / " + count
            seek.progress = tlIndex
        }

        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    stopTimeLapsePlayback()
                    showFrame(progress)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        play.setOnClickListener {
            if (tlPlaying) {
                stopTimeLapsePlayback()
                play.text = getString(R.string.timelapse_play)
            } else {
                tlPlaying = true
                play.text = getString(R.string.timelapse_pause)
                tlHandler.post(object : Runnable {
                    override fun run() {
                        if (!tlPlaying) return
                        val next = if (tlIndex + 1 >= count) 0 else tlIndex + 1
                        showFrame(next)
                        tlHandler.postDelayed(this, 100L)
                    }
                })
            }
        }

        showFrame(0)

        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.action_timelapse_replay)
            .setView(content)
            .setPositiveButton(R.string.dialog_close, null)
            .setOnDismissListener { stopTimeLapsePlayback() }
            .show()
        tlDialog = dialog
    }

    private fun stopTimeLapsePlayback() {
        tlPlaying = false
        tlHandler.removeCallbacksAndMessages(null)
    }

    private fun exportTimeLapse() {
        if (timeLapse.frameCount() <= 0) {
            Toast.makeText(this, R.string.timelapse_empty, Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, R.string.timelapse_exporting, Toast.LENGTH_SHORT).show()
        timeLapse.exportMp4 { uri ->
            if (uri == null) {
                Toast.makeText(this, R.string.timelapse_export_failed, Toast.LENGTH_SHORT).show()
            } else {
                AlertDialog.Builder(this)
                    .setTitle(R.string.action_timelapse_export)
                    .setMessage(R.string.timelapse_exported)
                    .setPositiveButton(R.string.export_share) { _, _ -> timeLapse.shareVideo(uri) }
                    .setNegativeButton(R.string.dialog_close, null)
                    .show()
            }
        }
    }

    private fun wireLiquify() {
        liqSizeSeek.max = 100
        liqSizeSeek.progress = 35
        liqStrengthSeek.max = 100
        liqStrengthSeek.progress = 50
        liqSizeSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                canvasView.liquify.size = progress / 100f
                updateLiquifyLabels()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        liqStrengthSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                canvasView.liquify.strength = progress / 100f
                updateLiquifyLabels()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        liqPushButton.setOnClickListener { setLiquifyMode(LiquifyMode.PUSH) }
        liqTwirlButton.setOnClickListener { setLiquifyMode(LiquifyMode.TWIRL) }
        liqPinchButton.setOnClickListener { setLiquifyMode(LiquifyMode.PINCH) }
        liqExpandButton.setOnClickListener { setLiquifyMode(LiquifyMode.EXPAND) }
        findViewById<TextView>(R.id.liqResetButton).setOnClickListener { canvasView.liquifyReset() }
        findViewById<TextView>(R.id.liqCancelButton).setOnClickListener { cancelLiquify() }
        findViewById<TextView>(R.id.liqApplyButton).setOnClickListener { applyLiquify() }
        updateLiquifyLabels()
    }

    private fun setLiquifyMode(mode: LiquifyMode) {
        canvasView.liquify.mode = mode
        updateLiquifyLabels()
    }

    private fun updateLiquifyLabels() {
        val m = canvasView.liquify.mode
        liqPushButton.isSelected = m == LiquifyMode.PUSH
        liqTwirlButton.isSelected = m == LiquifyMode.TWIRL
        liqPinchButton.isSelected = m == LiquifyMode.PINCH
        liqExpandButton.isSelected = m == LiquifyMode.EXPAND
        liqSizeLabel.text = "Size  " + (canvasView.liquify.size * 100f).roundToInt() + "%"
        liqStrengthLabel.text = "Strength  " + (canvasView.liquify.strength * 100f).roundToInt() + "%"
    }

    private fun startLiquify() {
        if (adjustment.active) cancelAdjustment()
        canvasView.liquify.reset()
        canvasView.liquify.active = true
        canvasView.liquifyBegin()
        fadeHud(0f, 150L)
        selectionBar.visibility = View.GONE
        transformBar.visibility = View.GONE
        adjustmentBar.visibility = View.GONE
        liquifyBar.visibility = View.VISIBLE
        updateLiquifyLabels()
    }

    private fun applyLiquify() {
        canvasView.liquifyApply()
        canvasView.liquify.active = false
        finishLiquify()
    }

    private fun cancelLiquify() {
        canvasView.liquifyCancel()
        canvasView.liquify.active = false
        finishLiquify()
    }

    private fun finishLiquify() {
        liquifyBar.visibility = View.GONE
        fadeHud(1f, 200L)
        updateSelectionBars()
        captureTimeLapse()
    }

    // =====================================================================
    // Step 8: photo import, reference window, drawing guides
    // =====================================================================

    private fun importPhoto(uri: android.net.Uri) {
        Thread {
            val bitmap = photoImportManager.decodeScaled(uri)
            runOnUiThread {
                if (bitmap == null) {
                    Toast.makeText(this, R.string.photo_import_failed, Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                canvasView.insertPhoto(bitmap)
                setTool(ToolMode.SELECTION)
                updateSelectionBars()
            }
        }.start()
    }

    private fun loadReferenceImage(uri: android.net.Uri) {
        Thread {
            val bitmap = photoImportManager.decodeScaled(uri, 1024)
            runOnUiThread {
                if (bitmap != null) {
                    referenceWindow.imageBitmap = bitmap
                    referenceWindow.mode = ReferenceWindowView.MODE_IMAGE
                }
            }
        }.start()
    }

    private fun wireReferenceWindow() {
        referenceWindow.onClose = { closeReferenceWindow() }
        referenceWindow.onPickImage = { referencePicker.launch("image/*") }
        referenceWindow.onColorPicked = { color ->
            setBrushColor(color)
            colorDisc.color = color
            referenceWindow.invalidate()
        }
    }

    private fun toggleReferenceWindow() {
        if (referenceVisible) closeReferenceWindow() else openReferenceWindow()
    }

    private fun openReferenceWindow() {
        referenceVisible = true
        referenceWindow.visibility = View.VISIBLE
        canvasView.requestReferenceSnapshot()
        referenceHandler.removeCallbacks(referenceTick)
        referenceHandler.postDelayed(referenceTick, 700L)
    }

    private fun closeReferenceWindow() {
        referenceVisible = false
        referenceHandler.removeCallbacks(referenceTick)
        referenceWindow.visibility = View.GONE
    }

    private fun wireGuides() {
        guideSizeSeek.max = 100
        guideSizeSeek.progress = 46
        guideOpacitySeek.max = 100
        guideOpacitySeek.progress = 55
        guideSizeSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                guideOverlay.gridSize = 32f + progress * 4.8f
                updateGuideLabels()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        guideOpacitySeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                guideOverlay.opacity = (progress / 100f).coerceIn(0.05f, 1f)
                updateGuideLabels()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        guideGridButton.setOnClickListener { setGuideType(GuideType.GRID); pushAssistParams() }
        guideIsoButton.setOnClickListener { setGuideType(GuideType.ISOMETRIC); pushAssistParams() }
        guidePerspButton.setOnClickListener { setGuideType(GuideType.PERSPECTIVE); pushAssistParams() }
        findViewById<TextView>(R.id.guideAssistButton).setOnClickListener {
            toggleDrawingAssist()
        }
        findViewById<TextView>(R.id.guideDoneButton).setOnClickListener { closeGuideEditor() }
        findViewById<TextView>(R.id.guideColorButton).setOnClickListener {
            guideColorIndex = (guideColorIndex + 1) % guideColors.size
            guideOverlay.color = guideColors[guideColorIndex]
        }
        updateGuideLabels()
    }

    private fun setGuideType(type: GuideType) {
        guideOverlay.type = type
        guideOverlay.editable = type == GuideType.PERSPECTIVE && guideEditorOpen
        updateGuideLabels()
    }

    private fun updateGuideLabels() {
        guideGridButton.isSelected = guideOverlay.type == GuideType.GRID
        guideIsoButton.isSelected = guideOverlay.type == GuideType.ISOMETRIC
        guidePerspButton.isSelected = guideOverlay.type == GuideType.PERSPECTIVE
        guideSizeLabel.text = "Grid Size  " + guideOverlay.gridSize.roundToInt() + " px"
        guideOpacityLabel.text = "Opacity  " + (guideOverlay.opacity * 100f).roundToInt() + "%"
    }

    private fun toggleDrawingGuide() {
        if (guideOverlay.type == GuideType.NONE) {
            guideOverlay.type = GuideType.GRID
        } else {
            guideOverlay.type = GuideType.NONE
            closeGuideEditor()
        }
        guideOverlay.invalidate()
    }

    private fun openGuideEditor() {
        guideEditorOpen = true
        guideBar.visibility = View.VISIBLE
        if (guideOverlay.type == GuideType.NONE) guideOverlay.type = GuideType.GRID
        guideOverlay.editable = guideOverlay.type == GuideType.PERSPECTIVE
        canvasView.inputLocked = true
        updateGuideLabels()
    }

    private fun closeGuideEditor() {
        guideEditorOpen = false
        guideBar.visibility = View.GONE
        guideOverlay.editable = false
        canvasView.inputLocked = false
    }

    // =====================================================================
    // Adjustments (HSB + Color Balance)
    // =====================================================================

    private fun showAdjustmentsPopover() {
        adjustmentsPopup?.dismiss()
        val content = layoutInflater.inflate(R.layout.popover_adjustments, null)
        val density = resources.displayMetrics.density
        val popupWidth = (252f * density).toInt()
        val popup = PopupWindow(content, popupWidth, ViewGroup.LayoutParams.WRAP_CONTENT, true)
        popup.isOutsideTouchable = true
        popup.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        popup.elevation = 14f * density

        content.findViewById<TextView>(R.id.adjustHsb).setOnClickListener {
            popup.dismiss()
            startAdjustment(AdjustmentKind.HSB)
        }
        content.findViewById<TextView>(R.id.adjustColorBalance).setOnClickListener {
            popup.dismiss()
            startAdjustment(AdjustmentKind.COLOR_BALANCE)
        }
        content.findViewById<TextView>(R.id.adjustBlur).setOnClickListener {
            popup.dismiss()
            startAdjustment(AdjustmentKind.GAUSSIAN_BLUR)
        }
        content.findViewById<TextView>(R.id.adjustBloom).setOnClickListener {
            popup.dismiss()
            startAdjustment(AdjustmentKind.BLOOM)
        }
        content.findViewById<TextView>(R.id.adjustSharpen).setOnClickListener {
            popup.dismiss()
            startAdjustment(AdjustmentKind.SHARPEN)
        }
        content.findViewById<TextView>(R.id.adjustLiquify).setOnClickListener {
            popup.dismiss()
            startLiquify()
        }
        content.findViewById<TextView>(R.id.adjustCurves).setOnClickListener {
            popup.dismiss()
            startAdjustment(AdjustmentKind.CURVES)
        }
        content.findViewById<TextView>(R.id.adjustGradientMap).setOnClickListener {
            popup.dismiss()
            startAdjustment(AdjustmentKind.GRADIENT_MAP)
        }
        content.findViewById<TextView>(R.id.adjustChromatic).setOnClickListener {
            popup.dismiss()
            startAdjustment(AdjustmentKind.CHROMATIC)
        }
        content.findViewById<TextView>(R.id.adjustHalftone).setOnClickListener {
            popup.dismiss()
            startAdjustment(AdjustmentKind.HALFTONE)
        }
        popup.setOnDismissListener { adjustmentsPopup = null }
        popup.showAsDropDown(adjustmentsButton, 0, (6f * density).toInt())
        animatePopoverIn(content, adjustmentsButton)
        adjustmentsPopup = popup
    }

    private fun wireAdjustmentBar() {
        adjustmentSeek1.setOnSeekBarChangeListener(adjustmentListener(0))
        adjustmentSeek2.setOnSeekBarChangeListener(adjustmentListener(1))
        adjustmentSeek3.setOnSeekBarChangeListener(adjustmentListener(2))

        adjustmentEye.setOnClickListener {
            adjustment.compare = !adjustment.compare
            adjustmentCompareState.text = getString(
                if (adjustment.compare) R.string.adjustment_before else R.string.adjustment_after
            )
            adjustmentEye.isSelected = adjustment.compare
            updateAdjustmentPreview()
        }
        adjustmentReset.setOnClickListener {
            adjustment.reset()
            configureAdjustmentSliders()
            updateAdjustmentLabels()
            updateAdjustmentPreview()
        }
        adjustmentCancel.setOnClickListener { cancelAdjustment() }
        adjustmentApply.setOnClickListener { applyAdjustment() }
    }

    private fun adjustmentListener(index: Int): SeekBar.OnSeekBarChangeListener {
        return object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                applySeekValue(index, progress)
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        }
    }

    private fun applySeekValue(index: Int, progress: Int) {
        if (!adjustment.active) return
        val p01 = (progress / 100f).coerceIn(0f, 1f)
        when (adjustment.kind) {
            AdjustmentKind.HSB -> when (index) {
                0 -> adjustment.hueShift = (progress - 180).toFloat()
                1 -> adjustment.saturation = progress / 100f
                2 -> adjustment.brightness = (progress - 100) / 100f
            }
            AdjustmentKind.COLOR_BALANCE -> {
                val v = (progress - 100) / 100f
                when (index) {
                    0 -> adjustment.redCyan = v
                    1 -> adjustment.greenMagenta = v
                    2 -> adjustment.blueYellow = v
                }
            }
            AdjustmentKind.GAUSSIAN_BLUR -> adjustment.blurRadius = p01
            AdjustmentKind.BLOOM -> when (index) {
                0 -> adjustment.bloomThreshold = p01
                1 -> adjustment.bloomSize = p01
                2 -> adjustment.bloomBurn = p01
            }
            AdjustmentKind.SHARPEN -> adjustment.sharpen = p01
            AdjustmentKind.CURVES -> Unit
            AdjustmentKind.GRADIENT_MAP -> adjustment.gradientIntensity = p01
            AdjustmentKind.CHROMATIC -> when (index) {
                0 -> adjustment.chromaDisplace = p01
                1 -> adjustment.chromaFalloff = p01
            }
            AdjustmentKind.HALFTONE -> when (index) {
                0 -> adjustment.halftoneSize = p01
                1 -> adjustment.halftoneContrast = p01
            }
        }
        updateAdjustmentLabels()
        updateAdjustmentPreview()
    }

    private fun startAdjustment(kind: AdjustmentKind) {
        if (adjustment.active) cancelAdjustment()
        adjustment.active = true
        adjustment.kind = kind
        adjustment.reset()
        adjustmentTitle.text = kind.title
        adjustmentCompareState.text = getString(R.string.adjustment_after)
        adjustmentEye.isSelected = false

        canvasView.inputLocked = true
        canvasView.beginAdjustment()
        fadeHud(0f, 150L)
        selectionBar.visibility = View.GONE
        transformBar.visibility = View.GONE
        adjustmentBar.visibility = View.VISIBLE

        configureAdjustmentSliders()
        updateAdjustmentLabels()

        // Curves card / gradient palette button are per-kind UI.
        if (kind == AdjustmentKind.CURVES) {
            curvesCard.visibility = View.VISIBLE
            curvesView.reset()
            pushCurveLut()
        } else {
            curvesCard.visibility = View.GONE
        }
        adjustPaletteButton.visibility =
            if (kind == AdjustmentKind.GRADIENT_MAP) View.VISIBLE else View.GONE
        if (kind == AdjustmentKind.GRADIENT_MAP) pushGradientPalette()

        updateAdjustmentPreview()
    }

    private fun configureAdjustmentSliders() {
        adjustmentRow1.visibility = View.VISIBLE
        adjustmentRow2.visibility = View.VISIBLE
        adjustmentRow3.visibility = View.VISIBLE

        when (adjustment.kind) {
            AdjustmentKind.HSB -> {
                adjustmentSeek1.max = 360
                adjustmentSeek1.progress = (adjustment.hueShift + 180f).roundToInt()
                adjustmentSeek2.max = 200
                adjustmentSeek2.progress = (adjustment.saturation * 100f).roundToInt()
                adjustmentSeek3.max = 200
                adjustmentSeek3.progress = ((adjustment.brightness + 1f) * 100f).roundToInt()
            }
            AdjustmentKind.COLOR_BALANCE -> {
                adjustmentSeek1.max = 200
                adjustmentSeek1.progress = ((adjustment.redCyan + 1f) * 100f).roundToInt()
                adjustmentSeek2.max = 200
                adjustmentSeek2.progress = ((adjustment.greenMagenta + 1f) * 100f).roundToInt()
                adjustmentSeek3.max = 200
                adjustmentSeek3.progress = ((adjustment.blueYellow + 1f) * 100f).roundToInt()
            }
            AdjustmentKind.GAUSSIAN_BLUR -> {
                adjustmentRow2.visibility = View.GONE
                adjustmentRow3.visibility = View.GONE
                adjustmentSeek1.max = 100
                adjustmentSeek1.progress = (adjustment.blurRadius * 100f).roundToInt()
            }
            AdjustmentKind.BLOOM -> {
                adjustmentSeek1.max = 100
                adjustmentSeek1.progress = (adjustment.bloomThreshold * 100f).roundToInt()
                adjustmentSeek2.max = 100
                adjustmentSeek2.progress = (adjustment.bloomSize * 100f).roundToInt()
                adjustmentSeek3.max = 100
                adjustmentSeek3.progress = (adjustment.bloomBurn * 100f).roundToInt()
            }
            AdjustmentKind.SHARPEN -> {
                adjustmentRow2.visibility = View.GONE
                adjustmentRow3.visibility = View.GONE
                adjustmentSeek1.max = 100
                adjustmentSeek1.progress = (adjustment.sharpen * 100f).roundToInt()
            }
            AdjustmentKind.CURVES -> {
                adjustmentRow1.visibility = View.GONE
                adjustmentRow2.visibility = View.GONE
                adjustmentRow3.visibility = View.GONE
            }
            AdjustmentKind.GRADIENT_MAP -> {
                adjustmentRow2.visibility = View.GONE
                adjustmentRow3.visibility = View.GONE
                adjustmentSeek1.max = 100
                adjustmentSeek1.progress = (adjustment.gradientIntensity * 100f).roundToInt()
            }
            AdjustmentKind.CHROMATIC -> {
                adjustmentRow3.visibility = View.GONE
                adjustmentSeek1.max = 100
                adjustmentSeek1.progress = (adjustment.chromaDisplace * 100f).roundToInt()
                adjustmentSeek2.max = 100
                adjustmentSeek2.progress = (adjustment.chromaFalloff * 100f).roundToInt()
            }
            AdjustmentKind.HALFTONE -> {
                adjustmentRow3.visibility = View.GONE
                adjustmentSeek1.max = 100
                adjustmentSeek1.progress = (adjustment.halftoneSize * 100f).roundToInt()
                adjustmentSeek2.max = 100
                adjustmentSeek2.progress = (adjustment.halftoneContrast * 100f).roundToInt()
            }
        }
    }

    private fun updateAdjustmentLabels() {
        when (adjustment.kind) {
            AdjustmentKind.HSB -> {
                adjustmentLabel1.text = "Hue  " + signed(adjustment.hueShift.roundToInt()) + "\u00B0"
                adjustmentLabel2.text = "Saturation  " + (adjustment.saturation * 100f).roundToInt() + "%"
                adjustmentLabel3.text = "Brightness  " + signed((adjustment.brightness * 100f).roundToInt()) + "%"
            }
            AdjustmentKind.COLOR_BALANCE -> {
                adjustmentLabel1.text = "Cyan / Red  " + signed((adjustment.redCyan * 100f).roundToInt())
                adjustmentLabel2.text = "Magenta / Green  " + signed((adjustment.greenMagenta * 100f).roundToInt())
                adjustmentLabel3.text = "Yellow / Blue  " + signed((adjustment.blueYellow * 100f).roundToInt())
            }
            AdjustmentKind.GAUSSIAN_BLUR -> {
                adjustmentLabel1.text = "Blur  " + (adjustment.blurRadius * 100f).roundToInt() + "%"
            }
            AdjustmentKind.BLOOM -> {
                adjustmentLabel1.text = "Threshold  " + (adjustment.bloomThreshold * 100f).roundToInt() + "%"
                adjustmentLabel2.text = "Size  " + (adjustment.bloomSize * 100f).roundToInt() + "%"
                adjustmentLabel3.text = "Burn  " + (adjustment.bloomBurn * 100f).roundToInt() + "%"
            }
            AdjustmentKind.SHARPEN -> {
                adjustmentLabel1.text = "Sharpen  " + (adjustment.sharpen * 100f).roundToInt() + "%"
            }
            AdjustmentKind.CURVES -> Unit
            AdjustmentKind.GRADIENT_MAP -> {
                adjustmentLabel1.text = "Intensity  " +
                    (adjustment.gradientIntensity * 100f).roundToInt() + "%"
                adjustPaletteButton.text = GradientPalettes.NAMES[adjustment.gradientPalette]
            }
            AdjustmentKind.CHROMATIC -> {
                adjustmentLabel1.text = "Displace  " +
                    (adjustment.chromaDisplace * 100f).roundToInt() + "%"
                adjustmentLabel2.text = "Falloff  " +
                    (adjustment.chromaFalloff * 100f).roundToInt() + "%"
            }
            AdjustmentKind.HALFTONE -> {
                adjustmentLabel1.text = "Dot Size  " +
                    (adjustment.halftoneSize * 100f).roundToInt() + "%"
                adjustmentLabel2.text = "Contrast  " +
                    (adjustment.halftoneContrast * 100f).roundToInt() + "%"
            }
        }
    }

    private fun signed(v: Int): String = if (v > 0) "+$v" else v.toString()

    private fun updateAdjustmentPreview() {
        if (!::adjustmentBar.isInitialized || !adjustment.active) return
        adjustment.toParams(adjustmentParams)
        canvasView.adjustmentPreview(adjustment.kind.id, adjustmentParams, adjustment.compare)
    }

    private fun applyAdjustment() {
        canvasView.applyAdjustment()
        finishAdjustment()
        captureTimeLapse()
    }

    private fun cancelAdjustment() {
        canvasView.cancelAdjustment()
        finishAdjustment()
    }

    private fun finishAdjustment() {
        adjustment.active = false
        adjustmentBar.visibility = View.GONE
        curvesCard.visibility = View.GONE
        adjustPaletteButton.visibility = View.GONE
        canvasView.inputLocked = false
        fadeHud(1f, 200L)
        updateSelectionBars()
    }

    // =====================================================================
    // Colour popover (hue ring + SV disc + swatches)
    // =====================================================================

    /** Loads the saved colour palettes (built-in defaults + user palettes). */
    private fun loadColorPalettes(): MutableList<Pair<String, MutableList<Int>>> {
        val prefs = getSharedPreferences("probrush_palettes", MODE_PRIVATE)
        val json = prefs.getString("palettes", null)
        val result = ArrayList<Pair<String, MutableList<Int>>>()
        if (json != null) {
            try {
                val arr = org.json.JSONArray(json)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val colors = ArrayList<Int>()
                    val cols = o.optJSONArray("colors") ?: org.json.JSONArray()
                    for (c in 0 until cols.length()) colors.add(cols.optInt(c))
                    result.add(Pair(o.optString("name", "Palette"), colors))
                }
            } catch (e: Exception) {
                // fall through to the defaults
            }
        }
        if (result.isEmpty()) {
            result.add(Pair("Default", mutableListOf(
                Color.BLACK, Color.WHITE, 0xFFE53935.toInt(), 0xFFFB8C00.toInt(),
                0xFFFDD835.toInt(), 0xFF43A047.toInt(), 0xFF1E88E5.toInt(), 0xFF8E24AA.toInt()
            )))
            result.add(Pair("Skin Tones", mutableListOf(
                0xFFFFE0BD.toInt(), 0xFFF1C27D.toInt(), 0xFFE0AC69.toInt(),
                0xFFC68642.toInt(), 0xFF8D5524.toInt(), 0xFF5C3A21.toInt()
            )))
            result.add(Pair("Neon Cyberpunk", mutableListOf(
                0xFF00F0FF.toInt(), 0xFFFF2E88.toInt(), 0xFF8A5CFF.toInt(),
                0xFF39FF14.toInt(), 0xFFFFE600.toInt()
            )))
            result.add(Pair("Pastel", mutableListOf(
                0xFFA8DADC.toInt(), 0xFFF4A6B8.toInt(), 0xFFCDB4DB.toInt(),
                0xFFFFE5BA.toInt(), 0xFFB8E0D2.toInt()
            )))
            saveColorPalettes(result)
        }
        return result
    }

    private fun saveColorPalettes(palettes: List<Pair<String, MutableList<Int>>>) {
        try {
            val arr = org.json.JSONArray()
            for (p in palettes) {
                val o = org.json.JSONObject()
                o.put("name", p.first)
                val cols = org.json.JSONArray()
                for (c in p.second) cols.put(c)
                o.put("colors", cols)
                arr.put(o)
            }
            getSharedPreferences("probrush_palettes", MODE_PRIVATE)
                .edit().putString("palettes", arr.toString()).apply()
        } catch (e: Exception) {
            // ignore
        }
    }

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

        // ---- Disc / Classic / Harmony / Palettes tabs ----------------------------
        val tabDisc = content.findViewById<TextView>(R.id.colorTabDisc)
        val tabClassic = content.findViewById<TextView>(R.id.colorTabClassic)
        val tabHarmony = content.findViewById<TextView>(R.id.colorTabHarmony)
        val tabPalettes = content.findViewById<TextView>(R.id.colorTabPalettes)
        val palettePanel = content.findViewById<LinearLayout>(R.id.colorPalettePanel)
        val paletteNamesRow = content.findViewById<LinearLayout>(R.id.paletteNamesRow)
        val paletteSwatchRow = content.findViewById<LinearLayout>(R.id.paletteSwatchRow)
        val harmonyButton = content.findViewById<TextView>(R.id.harmonyTypeButton)

        val harmonyNames = intArrayOf(
            R.string.color_harmony_complementary, R.string.color_harmony_split,
            R.string.color_harmony_analogous, R.string.color_harmony_triadic,
            R.string.color_harmony_tetradic
        )
        val harmonyOffsets = arrayOf(
            floatArrayOf(180f), floatArrayOf(150f, 210f), floatArrayOf(-30f, 30f),
            floatArrayOf(120f, 240f), floatArrayOf(90f, 180f, 270f)
        )
        var harmonyIndex = 0
        var colorMode = 0

        fun applyColorMode(mode: Int) {
            colorMode = mode
            picker.visibility = if (mode == 3) View.GONE else View.VISIBLE
            palettePanel.visibility = if (mode == 3) View.VISIBLE else View.GONE
            picker.harmonyMode = mode == 2
            picker.harmonyOffsets = harmonyOffsets[harmonyIndex]
            harmonyButton.visibility = if (mode == 2) View.VISIBLE else View.GONE
            harmonyButton.text = getString(harmonyNames[harmonyIndex])
            tabDisc.isSelected = mode == 0
            tabClassic.isSelected = mode == 1
            tabHarmony.isSelected = mode == 2
            tabPalettes.isSelected = mode == 3
        }

        // ---- Saved colour palettes (SharedPreferences JSON) ----------------------
        val palettes = loadColorPalettes()
        var activePalette = 0
        fun renderPalettes() {
            val density2 = resources.displayMetrics.density
            paletteNamesRow.removeAllViews()
            for (i in palettes.indices) {
                val chip = TextView(this)
                chip.text = palettes[i].first
                chip.textSize = 11f
                chip.setPadding(
                    (10f * density2).toInt(), (6f * density2).toInt(),
                    (10f * density2).toInt(), (6f * density2).toInt()
                )
                chip.setBackgroundResource(
                    if (i == activePalette) R.drawable.bg_frame_thumb_active
                    else R.drawable.bg_frame_thumb
                )
                chip.setTextColor(Color.parseColor("#FFECECF0"))
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.rightMargin = (6f * density2).toInt()
                chip.layoutParams = lp
                chip.setOnClickListener {
                    activePalette = i
                    renderPalettes()
                }
                paletteNamesRow.addView(chip)
            }
            val addChip = TextView(this)
            addChip.text = getString(R.string.palette_new)
            addChip.textSize = 11f
            addChip.setPadding(
                (10f * density2).toInt(), (6f * density2).toInt(),
                (10f * density2).toInt(), (6f * density2).toInt()
            )
            addChip.setBackgroundResource(R.drawable.bg_pill)
            addChip.setTextColor(Color.parseColor("#FF4DA3FF"))
            addChip.setOnClickListener {
                val input = EditText(this)
                AlertDialog.Builder(this)
                    .setTitle(R.string.palette_new)
                    .setView(input)
                    .setPositiveButton(R.string.dialog_ok) { _, _ ->
                        val name = input.text.toString().ifBlank { "Palette " + (palettes.size + 1) }
                        palettes.add(Pair(name, mutableListOf(current)))
                        saveColorPalettes(palettes)
                        activePalette = palettes.size - 1
                        renderPalettes()
                    }
                    .setNegativeButton(R.string.dialog_cancel, null)
                    .show()
            }
            paletteNamesRow.addView(addChip)
            if (activePalette in palettes.indices) {
                fillSwatches(paletteSwatchRow, palettes[activePalette].second.toList())
            } else {
                paletteSwatchRow.removeAllViews()
            }
        }
        renderPalettes()

        tabDisc.setOnClickListener { applyColorMode(0) }
        tabClassic.setOnClickListener { applyColorMode(1) }
        tabHarmony.setOnClickListener { applyColorMode(2) }
        tabPalettes.setOnClickListener { applyColorMode(3) }
        harmonyButton.setOnClickListener {
            harmonyIndex = (harmonyIndex + 1) % harmonyNames.size
            applyColorMode(colorMode)
        }
        applyColorMode(0)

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
        animatePopoverIn(content, colorDisc)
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
        layerAdapter.onBlendSelected = { layerId, mode ->
            canvasView.setLayerBlendMode(layerId, mode)
        }
        layerAdapter.onAccordionOpacity = { layerId, opacity ->
            canvasView.setLayerOpacity(layerId, opacity)
        }
        layerAdapter.onSwipeAction = { layerId, action ->
            when (action) {
                "lock" -> canvasView.setLayerAlphaLock(layerId, true)
                "duplicate" -> canvasView.duplicateLayer(layerId)
                "delete" -> canvasView.deleteLayer(layerId)
            }
        }

        // Pinned Background color row: checkbox toggles the background visibility.
        val bgVisible = findViewById<CheckBox>(R.id.bgColorVisible)
        bgVisible?.setOnCheckedChangeListener { _, checked ->
            canvasView.setBackgroundVisible(checked)
        }

        // Pinned Background color row: tap to pick the canvas background colour.
        findViewById<View>(R.id.bgColorRow)?.let { row ->
            row.setOnClickListener {
                tick(row)
                showColorPopover(canvasView.backgroundLayerColor()) { color ->
                    canvasView.setCanvasBackgroundColor(color)
                    val swatch = findViewById<View>(R.id.bgColorSwatch)
                    swatch?.background = GradientDrawable().apply {
                        cornerRadius = 6f * resources.displayMetrics.density
                        setColor(color)
                        setStroke((1f * resources.displayMetrics.density).toInt(), 0x66FFFFFF)
                    }
                }
            }
        }

        addLayerButton.setOnClickListener {
            soundFx.playLayerAction()
            canvasView.addLayer()
        }
        closeDrawerButton.setOnClickListener { closeDrawer() }
        drawerScrim.setOnClickListener { closeDrawer() }

        layerAdapter.onGroupVisibility = { gid, visible ->
            canvasView.setGroupVisible(gid, visible)
        }
        canvasView.onLayersChanged = { list ->
            layerAdapter.submit(list)
            currentLayers = list
            if (animation.active) rebuildFrameStrip()
            if (pageAssistActive) rebuildPageStrip()
        }
        canvasView.onThumbnail = { layerId, bitmap ->
            // Layer drawer thumbnails only: the timeline uses its own 64x64 previews
            // composited over white (see onFrameThumbnail).
            layerAdapter.setThumbnail(layerId, bitmap)
        }
    }

    private fun toggleDrawer() {
        if (layersDrawer.visibility == View.VISIBLE) closeDrawer() else openDrawer()
    }

    private fun openDrawer() {
        layersDrawer.visibility = View.VISIBLE
        drawerScrim.visibility = View.VISIBLE
        layersButton.isSelected = true
        layersDrawer.translationX = layersDrawer.width.toFloat().coerceAtLeast(1f)
        ProcreateSpringAnimator.slideX(layersDrawer, 0f)
    }

    private fun closeDrawer() {
        drawerScrim.visibility = View.GONE
        layersButton.isSelected = false
        ProcreateSpringAnimator.slideX(
            layersDrawer,
            layersDrawer.width.toFloat().coerceAtLeast(1f)
        ) { layersDrawer.visibility = View.GONE }
    }

    private fun wireSelectionBars() {
        canvasView.onSelectionChanged = { updateSelectionBars() }
        selectionOverlay.postInvalidateOnAnimation()

        val lassoButton = findViewById<TextView>(R.id.selectionLassoButton)
        lassoButton.setOnClickListener {
            tick(it)
            canvasView.setSelectionMode(SelectionMode.FREEHAND)
            updateSelectionBars()
        }
        val rectButton = findViewById<TextView>(R.id.selectionRectButton)
        rectButton.setOnClickListener {
            tick(it)
            canvasView.setSelectionMode(SelectionMode.RECTANGLE)
            updateSelectionBars()
        }
        val allButton = findViewById<TextView>(R.id.selectionAllButton)
        allButton.setOnClickListener {
            tick(it)
            canvasView.selectAllLayer()
        }
        val wandButton = findViewById<TextView>(R.id.selectionWandButton)
        wandButton.setOnClickListener {
            tick(it)
            canvasView.setSelectionMode(SelectionMode.MAGIC_WAND)
            updateSelectionBars()
        }
        val invertButton = findViewById<TextView>(R.id.selectionInvertButton)
        invertButton.setOnClickListener {
            tick(it)
            canvasView.selectionInvert()
        }
        val fillButton = findViewById<TextView>(R.id.selectionFillButton)
        fillButton.setOnClickListener {
            tick(it)
            canvasView.selection.colorFill = !canvasView.selection.colorFill
            fillButton.isSelected = canvasView.selection.colorFill
        }
        findViewById<SeekBar>(R.id.selectionFeatherSeek).setOnSeekBarChangeListener(
            object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    canvasView.selection.feather = progress / 100f
                    canvasView.selection.threshold = 0.05f + progress * 0.009f
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            }
        )

        findViewById<TextView>(R.id.transformFlipH).setOnClickListener {
            tick(it)
            canvasView.flipSelectionHorizontal()
        }
        findViewById<TextView>(R.id.transformFlipV).setOnClickListener {
            tick(it)
            canvasView.flipSelectionVertical()
        }
        findViewById<TextView>(R.id.transformDuplicate).setOnClickListener {
            tick(it)
            canvasView.duplicateSelection()
        }
        findViewById<TextView>(R.id.transformCut).setOnClickListener {
            tick(it)
            canvasView.cutSelection()
            updateSelectionBars()
        }
        findViewById<TextView>(R.id.transformApply).setOnClickListener {
            tick(it)
            canvasView.applySelection()
            updateSelectionBars()
        }
        findViewById<TextView>(R.id.transformCancel).setOnClickListener {
            tick(it)
            canvasView.cancelSelection()
            updateSelectionBars()
        }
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

        val assistButton = content.findViewById<TextView>(R.id.layerAssistButton)
        assistButton.isSelected = canvasView.assistEnabled
        assistButton.setOnClickListener {
            toggleDrawingAssist()
            assistButton.isSelected = canvasView.assistEnabled
        }

        val groupButton = content.findViewById<TextView>(R.id.layerGroupButton)
        groupButton.setOnClickListener {
            // Group this layer with the paint layer directly below it.
            val list = currentLayers
            val index = list.indexOfFirst { it.id == layerId }
            val below = if (index >= 0 && index + 1 < list.size) list[index + 1] else null
            if (below != null && !below.isBackground) {
                val gid = if (below.groupId != 0) below.groupId else nextGroupId++
                canvasView.setLayerGroup(layerId, gid)
                canvasView.setLayerGroup(below.id, gid)
                groupButton.text = "Group " + gid
            }
        }

        val maskButton = content.findViewById<TextView>(R.id.layerMaskButton)
        val maskPaintButton = content.findViewById<TextView>(R.id.layerMaskPaintButton)
        maskButton.text = getString(
            if (info.hasMask) R.string.layer_remove_mask else R.string.layer_add_mask
        )
        maskPaintButton.visibility = if (info.hasMask) View.VISIBLE else View.GONE
        maskButton.setOnClickListener {
            if (info.hasMask) {
                canvasView.removeLayerMask(layerId)
                canvasView.setMaskEditLayer(-1)
                maskButton.text = getString(R.string.layer_add_mask)
                maskPaintButton.visibility = View.GONE
            } else {
                canvasView.addLayerMask(layerId)
                maskButton.text = getString(R.string.layer_remove_mask)
                maskPaintButton.visibility = View.VISIBLE
            }
        }
        maskPaintButton.setOnClickListener {
            maskEditActive = !maskEditActive
            canvasView.setMaskEditLayer(if (maskEditActive) layerId else -1)
            maskPaintButton.isSelected = maskEditActive
        }

        // Modern obsidian glassmorphic modal (no more sharp grey AlertDialog).
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(content)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.window?.setDimAmount(0.5f)
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        dialog.window?.setLayout(
            (320f * resources.displayMetrics.density).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        dialog.setOnShowListener {
            content.post {
                ProcreateSpringAnimator.popIn(
                    content, content.width / 2f, content.height / 2f
                )
            }
        }
        dialog.show()
        layerOptionsDialog = dialog

        val doneButton = content.findViewById<TextView>(R.id.layerOptionsDone)
        doneButton.setOnClickListener {
            tick(it)
            dialog.dismiss()
        }

        moveUp.setOnClickListener { tick(it); canvasView.moveLayerUp(layerId) }
        moveDown.setOnClickListener { tick(it); canvasView.moveLayerDown(layerId) }
        clear.setOnClickListener { tick(it); canvasView.clearLayer(layerId) }
        content.findViewById<TextView>(R.id.layerMergeDownButton).setOnClickListener {
            tick(it)
            canvasView.mergeDown()
            dialog.dismiss()
        }
        duplicate.setOnClickListener {
            tick(it)
            canvasView.duplicateLayer(layerId)
            dialog.dismiss()
        }
        delete.setOnClickListener {
            tick(it)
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
