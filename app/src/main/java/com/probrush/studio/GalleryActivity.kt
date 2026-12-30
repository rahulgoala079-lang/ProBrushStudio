package com.probrush.studio

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Procreate-style gallery: a 2-column grid of saved artworks with thumbnails, title,
 * canvas size and last-modified time; long-press for Duplicate / Share PNG / Rename /
 * Delete and a "+" popover with canvas presets (Square, Screen, 4K, A4, Custom).
 */
class GalleryActivity : ComponentActivity() {

    private lateinit var storage: ProjectStorageManager
    private lateinit var adapter: ProjectAdapter
    private lateinit var grid: GridView
    private lateinit var emptyView: TextView
    private val exportManager by lazy { ExportManager(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_gallery)
        storage = ProjectStorageManager(this)

        grid = findViewById(R.id.projectGrid)
        emptyView = findViewById(R.id.galleryEmpty)
        adapter = ProjectAdapter()
        grid.adapter = adapter
        grid.setOnItemClickListener { _, _, position, _ ->
            adapter.getItem(position)?.let { openProject(it) }
        }
        grid.setOnItemLongClickListener { _, _, position, _ ->
            adapter.getItem(position)?.let { showProjectMenu(it) }
            true
        }

        findViewById<TextView>(R.id.galleryAddButton).setOnClickListener { showNewCanvasMenu() }
        seedFirstLaunchProject()

        // Gallery is the single root: Back exits the app straight away.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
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
    }

    // ---------------------------------------------------------------- new canvas

    private fun showNewCanvasMenu() {
        val content = layoutInflater.inflate(R.layout.popover_new_canvas, null)
        val density = resources.displayMetrics.density
        val popup = PopupWindow(content, (252f * density).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT, true)
        popup.isOutsideTouchable = true
        popup.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        popup.elevation = 14f * density

        val presets = listOf(
            Triple(R.id.presetSquare, "Square", 2048 to 2048),
            Triple(R.id.presetScreen, "Screen Size", 1080 to 2400),
            Triple(R.id.preset4k, "4K Ultra HD", 3840 to 2160),
            Triple(R.id.presetA4, "A4 Print", 2480 to 3508)
        )
        for ((id, name, size) in presets) {
            content.findViewById<TextView>(id).setOnClickListener {
                popup.dismiss()
                createAndOpen(name, size.first, size.second)
            }
        }
        content.findViewById<TextView>(R.id.presetCustom).setOnClickListener {
            popup.dismiss()
            showCustomSizeDialog()
        }
        popup.showAsDropDown(findViewById(R.id.galleryAddButton), 0, (6f * density).toInt())
    }

    private fun showCustomSizeDialog() {
        val maxSize = maxTextureSize().coerceAtMost(4096)
        val widthEdit = EditText(this).apply {
            hint = "Width"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText("2048")
        }
        val heightEdit = EditText(this).apply {
            hint = "Height"
            inputType = InputType.TYPE_CLASS_NUMBER
            setText("2048")
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 16, 48, 0)
            addView(widthEdit)
            addView(heightEdit)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.gallery_custom_size)
            .setView(box)
            .setPositiveButton(R.string.dialog_ok) { _, _ ->
                val w = (widthEdit.text.toString().toIntOrNull() ?: 2048).coerceIn(64, maxSize)
                val h = (heightEdit.text.toString().toIntOrNull() ?: 2048).coerceIn(64, maxSize)
                createAndOpen("Custom", w, h)
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    private fun createAndOpen(name: String, width: Int, height: Int) {
        val id = storage.createProject(name + " " + width + "×" + height, width, height)
        val intent = Intent(this, MainActivity::class.java)
        intent.putExtra(MainActivity.EXTRA_PROJECT_ID, id)
        intent.putExtra(MainActivity.EXTRA_WIDTH, width)
        intent.putExtra(MainActivity.EXTRA_HEIGHT, height)
        startActivity(intent)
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

    private fun showProjectMenu(info: ProjectStorageManager.ProjectInfo) {
        val items = arrayOf(
            getString(R.string.gallery_duplicate),
            getString(R.string.gallery_share_png),
            getString(R.string.gallery_rename),
            getString(R.string.gallery_delete)
        )
        AlertDialog.Builder(this)
            .setTitle(info.name)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> {
                        storage.duplicateProject(info.id)
                        reload()
                    }
                    1 -> sharePng(info)
                    2 -> showRenameDialog(info)
                    3 -> confirmDelete(info)
                }
            }
            .show()
    }

    private fun showRenameDialog(info: ProjectStorageManager.ProjectInfo) {
        val edit = EditText(this).apply { setText(info.name) }
        AlertDialog.Builder(this)
            .setTitle(R.string.gallery_rename)
            .setView(edit)
            .setPositiveButton(R.string.dialog_ok) { _, _ ->
                val name = edit.text.toString().trim()
                if (name.isNotEmpty()) {
                    storage.renameProject(info.id, name)
                    reload()
                }
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    private fun confirmDelete(info: ProjectStorageManager.ProjectInfo) {
        AlertDialog.Builder(this)
            .setTitle(R.string.gallery_delete)
            .setMessage(getString(R.string.gallery_delete_confirm, info.name))
            .setPositiveButton(R.string.gallery_delete) { _, _ ->
                storage.deleteProject(info.id)
                reload()
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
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

    // ---------------------------------------------------------------- adapter

    private inner class ProjectAdapter : BaseAdapter() {

        private var items: List<ProjectStorageManager.ProjectInfo> = emptyList()
        private val thumbs = HashMap<String, Bitmap?>()
        private val dateFormat = SimpleDateFormat("dd/MM HH:mm", Locale.getDefault())

        fun submit(list: List<ProjectStorageManager.ProjectInfo>) {
            items = list
            thumbs.clear()          // thumbnails may have just been re-saved
            notifyDataSetChanged()
        }

        override fun getCount(): Int = items.size
        override fun getItem(position: Int): ProjectStorageManager.ProjectInfo? = items[position]
        override fun getItemId(position: Int): Long = items[position].id.hashCode().toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val view = convertView ?: LayoutInflater.from(this@GalleryActivity)
                .inflate(R.layout.item_project, parent, false)
            val info = items[position]
            val thumb = view.findViewById<ImageView>(R.id.projectThumb)
            val name = view.findViewById<TextView>(R.id.projectName)
            val meta = view.findViewById<TextView>(R.id.projectMeta)

            val bmp = thumbs.getOrPut(info.id) {
                BitmapFactory.decodeFile(storage.thumbFile(info.id).absolutePath)
            }
            if (bmp != null) thumb.setImageBitmap(bmp) else thumb.setImageDrawable(null)
            name.text = info.name
            meta.text = info.width.toString() + " × " + info.height + " px · " +
                dateFormat.format(Date(info.modified))
            name.setOnClickListener { showRenameDialog(info) }
            return view
        }
    }
}
