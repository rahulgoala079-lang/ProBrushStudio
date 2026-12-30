package com.probrush.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/**
 * Custom PNG stamp brush creator: turns an imported image (or the current canvas
 * selection) into a 256x256 high-contrast grayscale stamp and stores it, together with
 * its parameters, in `filesDir/custom_brushes/` under the "Imported / Custom" category.
 */
class CustomBrushCreator(private val context: Context) {

    companion object {
        const val STAMP_SIZE = 256
        val GRAIN_NAMES = arrayOf("Smooth", "Canvas", "Paper", "Noise", "Halftone")
        private val GRAIN_VALUES = floatArrayOf(0.1f, 0.45f, 0.6f, 0.85f, 0.7f)
    }

    private val dir: File
        get() = File(context.filesDir, "custom_brushes").apply { mkdirs() }

    private val manifest: File
        get() = File(dir, "brushes.json")

    fun stampFile(id: String): File = File(dir, id + ".png")

    /** Converts any bitmap into the 256x256 grayscale stamp (R = luminance, G = 0.5). */
    fun makeStamp(source: Bitmap): Bitmap {
        val size = STAMP_SIZE
        val scaled = Bitmap.createScaledBitmap(source, size, size, true)
        val src = IntArray(size * size)
        scaled.getPixels(src, 0, size, 0, 0, size, size)
        if (scaled !== source) scaled.recycle()
        val out = IntArray(size * size)
        for (i in 0 until size * size) {
            val c = src[i]
            val a = (c ushr 24) and 0xFF
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            // High-contrast luminance alpha: transparent pixels become empty stamp.
            val lum = ((0.299f * r + 0.587f * g + 0.114f * b) / 255f)
            val mask = (lum * (a / 255f) * 255f).toInt().coerceIn(0, 255)
            out[i] = Color.argb(255, mask, 128, 0)
        }
        val stamp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        stamp.setPixels(out, 0, size, 0, 0, size, size)
        return stamp
    }

    /** Saves a new custom brush and returns its preset. */
    fun save(
        name: String,
        stamp: Bitmap,
        grainIndex: Int,
        spacing: Float,
        scatter: Float,
        rotationJitter: Float,
        streamline: Float,
        taper: Float,
        assetShape: String? = null,
        assetGrain: String? = null
    ): BrushPreset? {
        return try {
            val id = "custom-" + System.currentTimeMillis()
            val file = stampFile(id)
            FileOutputStream(file).use { out ->
                stamp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            val json = JSONObject().apply {
                put("id", id)
                put("name", name.ifBlank { "Custom Brush" })
                put("grain", grainIndex)
                put("spacing", spacing.toDouble())
                put("scatter", scatter.toDouble())
                put("rotationJitter", rotationJitter.toDouble())
                put("streamline", streamline.toDouble())
                put("taper", taper.toDouble())
                put("assetShape", assetShape ?: "")
                put("assetGrain", assetGrain ?: "")
            }
            val array = readManifest()
            array.put(json)
            writeManifest(array)
            toPreset(json)?.also { it.stampBitmap = stamp }
        } catch (e: Exception) {
            null
        }
    }

    fun delete(id: String) {
        try {
            val array = readManifest()
            for (i in array.length() - 1 downTo 0) {
                if (array.getJSONObject(i).optString("id") == id) array.remove(i)
            }
            writeManifest(array)
            stampFile(id).delete()
        } catch (e: Exception) {
            // ignore
        }
    }

    /** Every saved custom brush, newest last. */
    fun list(): List<BrushPreset> {
        val result = ArrayList<BrushPreset>()
        val array = readManifest()
        for (i in 0 until array.length()) {
            val preset = toPreset(array.getJSONObject(i)) ?: continue
            preset.stampBitmap = loadStamp(preset.id)
            result.add(preset)
        }
        return result
    }

    fun loadStamp(id: String): Bitmap? {
        return try {
            val file = stampFile(id)
            if (file.exists()) android.graphics.BitmapFactory.decodeFile(file.absolutePath) else null
        } catch (e: Exception) {
            null
        }
    }

    private fun toPreset(json: JSONObject): BrushPreset? {
        val id = json.optString("id")
        if (id.isEmpty()) return null
        val grainIndex = json.optInt("grain", 0).coerceIn(0, GRAIN_NAMES.size - 1)
        val preset = BrushPreset(
            id = id,
            name = json.optString("name", "Custom Brush"),
            category = BrushPresets.CUSTOM,
            textureKind = BrushTextureKind.CUSTOM,
            size = 44f,
            opacity = 1f,
            flow = 0.9f,
            spacing = json.optDouble("spacing", 0.08).toFloat().coerceIn(0.01f, 1f),
            hardness = 0.8f,
            scatter = json.optDouble("scatter", 0.1).toFloat().coerceIn(0f, 1f),
            angle = 0f,
            rotationJitter = json.optDouble("rotationJitter", 0.3).toFloat().coerceIn(0f, 1f),
            grain = GRAIN_VALUES[grainIndex],
            wetEdge = 0f,
            streamline = json.optDouble("streamline", 0.2).toFloat().coerceIn(0f, 1f),
            taper = json.optDouble("taper", 0.5).toFloat().coerceIn(0f, 1f),
            pressureSize = 0.4f,
            pressureOpacity = 0.3f
        )
        val shape = json.optString("assetShape", "")
        val grain = json.optString("assetGrain", "")
        if (shape.isNotEmpty()) preset.assetShape = shape
        if (grain.isNotEmpty()) preset.assetGrain = grain
        return preset
    }

    /** One preset per bundled shape asset (assets/brushes/shapes). */
    fun assetPresets(loader: BrushAssetLoader): List<BrushPreset> {
        val list = ArrayList<BrushPreset>()
        for (shape in loader.shapeNames()) {
            val preset = BrushPreset(
                id = "asset-" + shape,
                name = loader.labelFor(shape),
                category = BrushPresets.CUSTOM,
                textureKind = BrushTextureKind.CUSTOM,
                size = 48f,
                opacity = 1f,
                flow = 0.9f,
                spacing = 0.09f,
                hardness = 0.8f,
                scatter = 0.1f,
                angle = 0f,
                rotationJitter = 0.4f,
                grain = 0.55f,
                wetEdge = 0f,
                streamline = 0.15f,
                taper = 0.4f,
                pressureSize = 0.45f,
                pressureOpacity = 0.3f
            )
            preset.assetShape = shape
            preset.assetGrain = "cold_press_paper"
            list.add(preset)
        }
        return list
    }

    private fun readManifest(): JSONArray {
        return try {
            if (manifest.exists()) JSONArray(manifest.readText()) else JSONArray()
        } catch (e: Exception) {
            JSONArray()
        }
    }

    private fun writeManifest(array: JSONArray) {
        try {
            manifest.writeText(array.toString())
        } catch (e: Exception) {
            // ignore
        }
    }
}
