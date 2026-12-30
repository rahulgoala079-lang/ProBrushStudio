package com.probrush.studio

import android.app.Dialog
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.GridView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback

/**
 * Procreate-style gallery: a crisp header with the glowing blue + button, a 2-column
 * grid of elevated artwork cards and spring-animated glassmorphic context menus
 * (Duplicate / Share PNG / Rename / Delete) instead of the old grey AlertDialogs.
 */
class GalleryActivity : ComponentActivity() {

    private lateinit var storage: ProjectStorageManager
    private lateinit var adapter: GalleryAdapter
    private lateinit var grid: GridView
    private lateinit var emptyView: TextView
    private val exportManager by lazy { ExportManager(this) }
    private var selectMode = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_gallery)
        storage = ProjectStorageManager(this)

        grid = findViewById(R.id.projectGrid)
        emptyView = findViewById(R.id.galleryEmpty)
        adapter = GalleryAdapter(this, storage)
        adapter.onOpen = { info -> openProject(info) }
        adapter.onMore = { info, _ -> showProjectMenu(info) }
        adapter.onToggleSelect = { info ->
            if (adapter.selected.contains(info.id)) adapter.selected.remove(info.id)
            else adapter.selected.add(info.id)
            adapter.notifyDataSetChanged()
            updateSelectionBar()
        }
        grid.adapter = adapter
        grid.setOnItemClickListener { _, _, position, _ ->
            adapter.getItem(position)?.let { openProject(it) }
        }
        grid.setOnItemLongClickListener { _, _, position, _ ->
            adapter.getItem(position)?.let { showProjectMenu(it) }
            true
        }

        findViewById<TextView>(R.id.gallerySelectButton).setOnClickListener {
            setSelectMode(!selectMode)
        }
        findViewById<TextView>(R.id.gallerySelectCancel).setOnClickListener {
            setSelectMode(false)
        }
        findViewById<TextView>(R.id.galleryDeleteSelected).setOnClickListener {
            deleteSelected()
        }

        val addButton = findViewById<TextView>(R.id.galleryAddButton)
        addButton.setOnClickListener {
            ProcreateSpringAnimator.release(it)
            showNewCanvasMenu()
        }
        addButton.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> ProcreateSpringAnimator.press(v)
                android.view.MotionEvent.ACTION_UP,
                android.view.MotionEvent.ACTION_CANCEL -> ProcreateSpringAnimator.release(v)
            }
            false
        }
        seedFirstLaunchProject()

        // Gallery is the single root: Back exits the app straight away.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (selectMode) {
                    setSelectMode(false)
                    return
                }
                finishAffinity()
            }
        })
    }

    private val saveListener: () -> Unit = { runOnUiThread { reload() } }

    override fun onResume() {
        super.onResume()
        ProjectEvents.addListener(saveListener)
        reload()
    }

    override fun onPause() {
        super.onPause()
        ProjectEvents.removeListener(saveListener)
    }

    /**
     * First launch: if there is no artwork yet, create a ready-to-draw 2048x2048
     * "Artwork 1" with a white background so the gallery is never empty.
     */
    private fun seedFirstLaunchProject() {
        val prefs = getSharedPreferences("probrush_gallery", MODE_PRIVATE)
        if (prefs.getBoolean("seeded", false)) return
        prefs.edit().putBoolean("seeded", true).apply()
        if (storage.listProjects().isEmpty()) {
            storage.createProject("Artwork 1", 2048, 2048)
        }
    }

    private fun reload() {
        val projects = storage.listProjects()
        adapter.submit(projects)
        emptyView.visibility = if (projects.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun openProject(info: ProjectStorageManager.ProjectInfo) {
        val intent = Intent(this, MainActivity::class.java)
        intent.putExtra(MainActivity.EXTRA_PROJECT_ID, info.id)
        intent.putExtra(MainActivity.EXTRA_WIDTH, info.width)
        intent.putExtra(MainActivity.EXTRA_HEIGHT, info.height)
        startActivity(intent)
        applyOpenTransition()
    }

    /** Smooth fade-zoom transition into the canvas. */
    private fun applyOpenTransition() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(
                OVERRIDE_TRANSITION_OPEN, android.R.anim.fade_in, android.R.anim.fade_out
            )
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        }
    }

    // ---------------------------------------------------------------- glass dialogs

    /** Shows [content] inside a transparent, dimmed, spring-animated dialog. */
    private fun showGlassDialog(content: View): Dialog {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(content)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.window?.setDimAmount(0.5f)                    // #80000000 backdrop
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        dialog.window?.setLayout(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
        dialog.setOnShowListener {
            content.post {
                ProcreateSpringAnimator.popIn(
                    content, content.width / 2f, content.height / 2f
                )
            }
        }
        dialog.show()
        return dialog
    }

    // ---------------------------------------------------------------- select mode

    /** Procreate-style bulk delete: tap cards to tick them, then delete in one go. */
    private fun setSelectMode(on: Boolean) {
        selectMode = on
        adapter.selectMode = on
        if (!on) adapter.selected.clear()
        findViewById<TextView>(R.id.gallerySelectButton).text =
            getString(if (on) R.string.gallery_select_done else R.string.gallery_select)
        adapter.notifyDataSetChanged()
        updateSelectionBar()
    }

    private fun updateSelectionBar() {
        val bar = findViewById<View>(R.id.gallerySelectionBar)
        bar.visibility = if (selectMode) View.VISIBLE else View.GONE
        val count = adapter.selected.size
        findViewById<TextView>(R.id.gallerySelectCount).text =
            getString(R.string.gallery_selected_count, count)
        findViewById<TextView>(R.id.galleryDeleteSelected).text =
            getString(R.string.gallery_delete_selected, count)
        findViewById<TextView>(R.id.galleryDeleteSelected).isEnabled = count > 0
        findViewById<TextView>(R.id.galleryDeleteSelected).alpha = if (count > 0) 1f else 0.4f
    }

    private fun deleteSelected() {
        if (adapter.selected.isEmpty()) return
        val ids = adapter.selected.toList()
        for (id in ids) storage.deleteProject(id)
        adapter.selected.clear()
        setSelectMode(false)
        reload()
    }

    // ---------------------------------------------------------------- new canvas

    private fun showNewCanvasMenu() {
        val content = layoutInflater.inflate(R.layout.dialog_new_canvas, null)
        val density = resources.displayMetrics.density
        val popup = PopupWindow(
            content, (272f * density).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT, true
        )
        popup.isOutsideTouchable = true
        popup.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        popup.elevation = 16f * density

        val presets = listOf(
            Triple(R.id.newCanvasScreen, "Screen Size", 1080 to 2400),
            Triple(R.id.newCanvasSquare, "Square", 2048 to 2048),
            Triple(R.id.newCanvas4k, "4K Ultra HD", 3840 to 2160),
            Triple(R.id.newCanvasA4, "A4 Print", 2480 to 3508)
        )
        for ((id, name, size) in presets) {
            content.findViewById<TextView>(id).setOnClickListener {
                popup.dismiss()
                createAndOpen(name, size.first, size.second)
            }
        }
        content.findViewById<TextView>(R.id.newCanvasCustom).setOnClickListener {
            popup.dismiss()
            showCustomSizeDialog()
        }
        popup.showAsDropDown(findViewById(R.id.galleryAddButton), -(180f * density).toInt(), (8f * density).toInt())
        content.post {
            ProcreateSpringAnimator.popIn(
                content, content.width.toFloat(), 0f
            )
        }
    }

    private fun showCustomSizeDialog() {
        val maxSize = maxTextureSize().coerceAtMost(4096)
        val density = resources.displayMetrics.density
        val box = LinearLayout(this)
        box.orientation = LinearLayout.VERTICAL
        box.setBackgroundResource(R.drawable.bg_glass_card)
        box.setPadding(
            (18f * density).toInt(), (18f * density).toInt(),
            (18f * density).toInt(), (16f * density).toInt()
        )

        val title = TextView(this)
        title.text = getString(R.string.gallery_custom_size)
        title.setTextColor(Color.parseColor("#FFF5F5F7"))
        title.textSize = 16f
        title.setTypeface(title.typeface, android.graphics.Typeface.BOLD)
        box.addView(title)

        val widthEdit = EditText(this)
        widthEdit.hint = "Width"
        widthEdit.inputType = InputType.TYPE_CLASS_NUMBER
        widthEdit.setText("2048")
        widthEdit.setTextColor(Color.parseColor("#FFF5F5F7"))
        widthEdit.setHintTextColor(Color.parseColor("#FF8E8E93"))
        widthEdit.setBackgroundResource(R.drawable.bg_input_round)
        val wlp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, (46f * density).toInt()
        )
        wlp.topMargin = (12f * density).toInt()
        widthEdit.layoutParams = wlp
        widthEdit.setPadding((14f * density).toInt(), 0, (14f * density).toInt(), 0)
        box.addView(widthEdit)

        val heightEdit = EditText(this)
        heightEdit.hint = "Height"
        heightEdit.inputType = InputType.TYPE_CLASS_NUMBER
        heightEdit.setText("2048")
        heightEdit.setTextColor(Color.parseColor("#FFF5F5F7"))
        heightEdit.setHintTextColor(Color.parseColor("#FF8E8E93"))
        heightEdit.setBackgroundResource(R.drawable.bg_input_round)
        val hlp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, (46f * density).toInt()
        )
        hlp.topMargin = (10f * density).toInt()
        heightEdit.layoutParams = hlp
        heightEdit.setPadding((14f * density).toInt(), 0, (14f * density).toInt(), 0)
        box.addView(heightEdit)

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = android.view.Gravity.END
        val rlp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        )
        rlp.topMargin = (14f * density).toInt()
        row.layoutParams = rlp
        box.addView(row)

        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(box)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.window?.setDimAmount(0.5f)
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        dialog.window?.setLayout((280f * density).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)

        val cancel = TextView(this)
        cancel.text = getString(R.string.dialog_cancel)
        cancel.setTextColor(Color.parseColor("#FFF5F5F7"))
        cancel.textSize = 13f
        cancel.gravity = android.view.Gravity.CENTER
        cancel.setBackgroundResource(R.drawable.bg_pill_dark)
        cancel.setPadding(
            (18f * density).toInt(), 0, (18f * density).toInt(), 0
        )
        cancel.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, (36f * density).toInt()
        )
        cancel.setOnClickListener { dialog.dismiss() }
        row.addView(cancel)

        val create = TextView(this)
        create.text = getString(R.string.gallery_custom_confirm)
        create.setTextColor(Color.WHITE)
        create.textSize = 13f
        create.setTypeface(create.typeface, android.graphics.Typeface.BOLD)
        create.gravity = android.view.Gravity.CENTER
        create.setBackgroundResource(R.drawable.bg_pill_blue)
        create.setPadding(
            (22f * density).toInt(), 0, (22f * density).toInt(), 0
        )
        val clp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, (36f * density).toInt()
        )
        clp.leftMargin = (8f * density).toInt()
        create.layoutParams = clp
        create.setOnClickListener {
            val w = (widthEdit.text.toString().toIntOrNull() ?: 2048).coerceIn(64, maxSize)
            val h = (heightEdit.text.toString().toIntOrNull() ?: 2048).coerceIn(64, maxSize)
            dialog.dismiss()
            createAndOpen("Custom", w, h)
        }
        row.addView(create)

        dialog.setOnShowListener {
            box.post { ProcreateSpringAnimator.popIn(box, box.width / 2f, box.height / 2f) }
        }
        dialog.show()
    }

    private fun createAndOpen(name: String, width: Int, height: Int) {
        val id = storage.createProject(name + " " + width + "×" + height, width, height)
        val intent = Intent(this, MainActivity::class.java)
        intent.putExtra(MainActivity.EXTRA_PROJECT_ID, id)
        intent.putExtra(MainActivity.EXTRA_WIDTH, width)
        intent.putExtra(MainActivity.EXTRA_HEIGHT, height)
        startActivity(intent)
        applyOpenTransition()
    }

    /** Queries GL_MAX_TEXTURE_SIZE on a throwaway EGL context (falls back to 4096). */
    private fun maxTextureSize(): Int {
        return try {
            val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val version = IntArray(2)
            EGL14.eglInitialize(display, version, 0, version, 1)
            val configAttribs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0)
            val config = configs[0] ?: return 4096
            val contextAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE)
            val context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, contextAttribs, 0)
            val surfaceAttribs = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
            val surface = EGL14.eglCreatePbufferSurface(display, config, surfaceAttribs, 0)
            EGL14.eglMakeCurrent(display, surface, surface, context)
            val arr = IntArray(1)
            GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, arr, 0)
            EGL14.eglMakeCurrent(
                display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT
            )
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
            EGL14.eglTerminate(display)
            if (arr[0] > 0) arr[0] else 4096
        } catch (e: Exception) {
            4096
        }
    }

    // ---------------------------------------------------------------- card actions

    /** Glassmorphic floating context menu (replaces the old grey AlertDialog). */
    private fun showProjectMenu(info: ProjectStorageManager.ProjectInfo) {
        val content = layoutInflater.inflate(R.layout.dialog_gallery_actions, null)
        content.findViewById<TextView>(R.id.actionsTitle).text = info.name
        val dialog = showGlassDialog(content)

        content.findViewById<TextView>(R.id.actionDuplicate).setOnClickListener {
            dialog.dismiss()
            storage.duplicateProject(info.id)
            reload()
        }
        content.findViewById<TextView>(R.id.actionShare).setOnClickListener {
            dialog.dismiss()
            sharePng(info)
        }
        content.findViewById<TextView>(R.id.actionRename).setOnClickListener {
            dialog.dismiss()
            showRenameDialog(info)
        }
        content.findViewById<TextView>(R.id.actionDelete).setOnClickListener {
            dialog.dismiss()
            confirmDelete(info)
        }
        content.findViewById<TextView>(R.id.actionDeleteAll).setOnClickListener {
            dialog.dismiss()
            confirmDeleteAll()
        }
    }

    private fun showRenameDialog(info: ProjectStorageManager.ProjectInfo) {
        val content = layoutInflater.inflate(R.layout.dialog_rename_artwork, null)
        val edit = content.findViewById<EditText>(R.id.renameInput)
        edit.setText(info.name)
        edit.setSelection(edit.text.length)
        val dialog = showGlassDialog(content)
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        edit.requestFocus()

        content.findViewById<TextView>(R.id.renameCancel).setOnClickListener { dialog.dismiss() }
        content.findViewById<TextView>(R.id.renameSave).setOnClickListener {
            val name = edit.text.toString().trim()
            if (name.isNotEmpty()) {
                storage.renameProject(info.id, name)
                reload()
            }
            dialog.dismiss()
        }
    }

    private fun confirmDelete(info: ProjectStorageManager.ProjectInfo) {
        val content = layoutInflater.inflate(R.layout.dialog_delete_confirm, null)
        content.findViewById<TextView>(R.id.deleteMessage).text =
            getString(R.string.gallery_delete_confirm, info.name)
        val dialog = showGlassDialog(content)
        content.findViewById<TextView>(R.id.deleteCancel).setOnClickListener { dialog.dismiss() }
        content.findViewById<TextView>(R.id.deleteConfirm).setOnClickListener {
            dialog.dismiss()
            storage.deleteProject(info.id)
            reload()
        }
    }

    /** Delete All: confirmation card, then wipes every project folder. */
    private fun confirmDeleteAll() {
        val content = layoutInflater.inflate(R.layout.dialog_delete_confirm, null)
        content.findViewById<TextView>(R.id.deleteTitle).text =
            getString(R.string.gallery_delete_all_title)
        content.findViewById<TextView>(R.id.deleteMessage).text =
            getString(R.string.gallery_delete_all_message)
        content.findViewById<TextView>(R.id.deleteConfirm).text =
            getString(R.string.gallery_delete_all)
        val dialog = showGlassDialog(content)
        content.findViewById<TextView>(R.id.deleteCancel).setOnClickListener { dialog.dismiss() }
        content.findViewById<TextView>(R.id.deleteConfirm).setOnClickListener {
            dialog.dismiss()
            deleteAllProjects()
        }
    }

    /** Removes every project folder under filesDir/projects and refreshes the gallery. */
    private fun deleteAllProjects() {
        for (info in storage.listProjects()) storage.deleteProject(info.id)
        val root = java.io.File(filesDir, "projects")
        if (root.exists()) {
            val children = root.listFiles()
            if (children != null) {
                for (child in children) {
                    try {
                        child.deleteRecursively()
                    } catch (e: Exception) {
                        // ignore
                    }
                }
            }
        }
        adapter.selected.clear()
        if (selectMode) setSelectMode(false)
        reload()
    }

    private fun sharePng(info: ProjectStorageManager.ProjectInfo) {
        val file = storage.thumbFile(info.id)
        val bitmap = BitmapFactory.decodeFile(file.absolutePath)
        if (bitmap == null) {
            Toast.makeText(this, R.string.gallery_share_failed, Toast.LENGTH_SHORT).show()
            return
        }
        Thread {
            val uri = exportManager.savePng(bitmap, info.name + ".png")
            runOnUiThread {
                if (uri == null) {
                    Toast.makeText(this, R.string.gallery_share_failed, Toast.LENGTH_SHORT).show()
                } else if (uri.scheme == "content") {
                    exportManager.share(uri)
                } else {
                    Toast.makeText(this, R.string.timelapse_exported, Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }
}
