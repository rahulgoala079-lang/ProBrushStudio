package com.probrush.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/** In-process signal so the gallery can refresh a card once a background save lands. */
object ProjectEvents {
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    fun notifySaved() {
        for (l in listeners) {
            try {
                l()
            } catch (e: Exception) {
                // ignore
            }
        }
    }
}

/**
 * Project storage: every artwork lives in `filesDir/projects/<projectId>/` with a
 * `project.json` (canvas size, background, active layer, layer metadata) and lossless
 * PNGs — `layer_<id>.png` per layer plus `thumbnail.png` for the gallery card.
 */
class ProjectStorageManager(private val context: Context) {

    class ProjectInfo(
        val id: String,
        val name: String,
        val width: Int,
        val height: Int,
        val modified: Long
    )

    private val root: File
        get() = File(context.filesDir, "projects").apply { mkdirs() }

    fun projectDir(id: String): File = File(root, id).apply { mkdirs() }
    fun jsonFile(id: String): File = File(projectDir(id), "project.json")
    fun thumbFile(id: String): File = File(projectDir(id), "thumbnail.png")
    fun layerFile(id: String, layerId: Int): File = File(projectDir(id), "layer_$layerId.png")

    fun listProjects(): List<ProjectInfo> {
        val dirs = root.listFiles()?.filter { it.isDirectory } ?: return emptyList()
        return dirs.mapNotNull { dir ->
            val json = readJson(dir.name) ?: return@mapNotNull null
            ProjectInfo(
                id = dir.name,
                name = json.optString("name", "Untitled"),
                width = json.optInt("width", 2048),
                height = json.optInt("height", 2048),
                modified = json.optLong("modified", dir.lastModified())
            )
        }.sortedByDescending { it.modified }
    }

    fun createProject(name: String, width: Int, height: Int): String {
        val id = "p" + System.currentTimeMillis()
        projectDir(id)
        val json = JSONObject().apply {
            put("id", id)
            put("name", name)
            put("width", width)
            put("height", height)
            put("background", Color.WHITE)
            put("activeLayerIndex", 1)
            put("layers", JSONArray())
            put("modified", System.currentTimeMillis())
        }
        writeJson(id, json)
        // Initial white thumbnail so a brand new card never shows as blank/black.
        try {
            val thumb = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
            thumb.eraseColor(Color.WHITE)
            FileOutputStream(thumbFile(id)).use { out ->
                thumb.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            thumb.recycle()
        } catch (e: Exception) {
            // ignore
        }
        return id
    }

    fun readJson(id: String): JSONObject? = try {
        val f = jsonFile(id)
        if (f.exists()) JSONObject(f.readText()) else null
    } catch (e: Exception) {
        null
    }

    fun writeJson(id: String, json: JSONObject) {
        try {
            jsonFile(id).writeText(json.toString())
        } catch (e: Exception) {
            // ignore
        }
    }

    fun deleteProject(id: String) {
        try {
            projectDir(id).deleteRecursively()
        } catch (e: Exception) {
            // ignore
        }
    }

    fun duplicateProject(id: String): String? {
        val src = projectDir(id)
        if (!src.exists()) return null
        val newId = "p" + System.currentTimeMillis()
        val dst = projectDir(newId)
        src.listFiles()?.forEach { f ->
            if (f.isFile) f.copyTo(File(dst, f.name), overwrite = true)
        }
        val json = readJson(newId) ?: return newId
        json.put("id", newId)
        json.put("name", json.optString("name", "Untitled") + " copy")
        json.put("modified", System.currentTimeMillis())
        writeJson(newId, json)
        return newId
    }

    fun renameProject(id: String, name: String) {
        val json = readJson(id) ?: return
        json.put("name", name)
        json.put("modified", System.currentTimeMillis())
        writeJson(id, json)
    }

    /** Writes the layer PNGs, thumbnail and project.json for a save. */
    fun writeProject(
        id: String,
        name: String,
        width: Int,
        height: Int,
        background: Int,
        activeLayerIndex: Int,
        layers: List<LayerSaveData>,
        thumbnail: Bitmap?
    ) {
        try {
            val dir = projectDir(id)
            val arr = JSONArray()
            for (l in layers) {
                val file = layerFile(id, l.id)
                FileOutputStream(file).use { out ->
                    l.bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                arr.put(JSONObject().apply {
                    put("id", l.id)
                    put("name", l.name)
                    put("isVisible", l.visible)
                    put("opacity", l.opacity.toDouble())
                    put("blendMode", l.blendId)
                    put("alphaLock", l.alphaLock)
                    put("isClipped", l.clipped)
                })
            }
            if (thumbnail != null) {
                FileOutputStream(thumbFile(id)).use { out ->
                    thumbnail.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
            }
            // remove PNGs of layers that no longer exist
            val keep = layers.map { "layer_${it.id}.png" }.toSet() + setOf("thumbnail.png", "project.json")
            dir.listFiles()?.forEach { f -> if (f.name !in keep) f.delete() }

            val json = JSONObject().apply {
                put("id", id)
                put("name", name)
                put("width", width)
                put("height", height)
                put("background", background)
                put("activeLayerIndex", activeLayerIndex)
                put("layers", arr)
                put("modified", System.currentTimeMillis())
            }
            writeJson(id, json)
        } catch (e: Exception) {
            // ignore
        }
    }
}
