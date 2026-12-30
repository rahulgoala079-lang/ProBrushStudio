package com.probrush.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File

/**
 * Loads the bundled 512x512 grayscale brush assets from `assets/brushes/`:
 * `shapes/<name>.png` (stamp alpha) and `grains/<name>.png` (seamless paper grain).
 * Any PNG dropped into those folders becomes selectable automatically.
 */
class BrushAssetLoader(private val context: Context) {

    companion object {
        const val ROOT = "brushes"
        const val SHAPES = "brushes/shapes"
        const val GRAINS = "brushes/grains"
    }

    private val cache = HashMap<String, Bitmap?>()

    private fun list(folder: String): List<String> {
        return try {
            (context.assets.list(folder) ?: emptyArray())
                .filter { it.endsWith(".png", ignoreCase = true) }
                .map { it.substringBeforeLast('.') }
                .sorted()
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** Shape names (without the .png extension) found in assets/brushes/shapes. */
    fun shapeNames(): List<String> = list(SHAPES)

    /** Grain names found in assets/brushes/grains. */
    fun grainNames(): List<String> = list(GRAINS)

    fun loadShape(name: String): Bitmap? = load(SHAPES, name)

    fun loadGrain(name: String): Bitmap? = load(GRAINS, name)

    private fun load(folder: String, name: String): Bitmap? {
        val key = "$folder/$name"
        if (cache.containsKey(key)) return cache[key]
        val bitmap = try {
            context.assets.open("$key.png").use { BitmapFactory.decodeStream(it) }
        } catch (e: Exception) {
            null
        }
        cache[key] = bitmap
        return bitmap
    }

    fun clearCache() {
        cache.clear()
    }

    /** Human readable label for a name: `cold_press_paper` -> `Cold Press Paper`. */
    fun labelFor(name: String): String {
        return name.split('_').joinToString(" ") { part ->
            if (part.isEmpty()) part else part[0].uppercase() + part.substring(1)
        }
    }
}
