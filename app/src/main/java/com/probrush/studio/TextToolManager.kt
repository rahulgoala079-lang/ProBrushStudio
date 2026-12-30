package com.probrush.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import kotlin.math.max

/** Built-in system typefaces offered by the text tool. */
enum class TextFont(val label: String, val family: String, val style: Int) {
    SANS("Sans-Serif", "sans-serif", Typeface.NORMAL),
    SERIF("Serif", "serif", Typeface.NORMAL),
    MONO("Monospace", "monospace", Typeface.NORMAL),
    CURSIVE("Cursive", "cursive", Typeface.NORMAL),
    CONDENSED_BOLD("Condensed Bold", "sans-serif-condensed", Typeface.BOLD)
}

enum class TextAlign(val label: String) {
    LEFT("Left"),
    CENTER("Center"),
    RIGHT("Right")
}

/**
 * Typography text tool state. The text is rasterised once per style change into a
 * high-resolution bitmap which the renderer draws into the text layer with the live
 * move / scale / rotate transform.
 */
class TextToolManager {

    var active = false

    var text: String = "Your text"

    var font: TextFont = TextFont.SANS

    /** Text size in canvas pixels. */
    var fontSize: Float = 180f

    /** Letter spacing (tracking) in em units. */
    var letterSpacing: Float = 0f

    var align: TextAlign = TextAlign.LEFT

    var color: Int = Color.BLACK

    /** Canvas-space transform of the text block. */
    var centerX: Float = 1024f
    var centerY: Float = 1024f
    var scale: Float = 1f
    var rotation: Float = 0f

    private var cached: Bitmap? = null
    private var cacheKey: String = ""

    fun reset() {
        text = "Your text"
        font = TextFont.SANS
        fontSize = 180f
        letterSpacing = 0f
        align = TextAlign.LEFT
        scale = 1f
        rotation = 0f
    }

    fun release() {
        cached?.recycle()
        cached = null
        cacheKey = ""
    }

    private fun cacheKeyString(): String =
        text + "|" + font.name + "|" + fontSize + "|" + letterSpacing + "|" + align.name + "|" + color

    /** Rasterises the text (cached until the text or style changes). */
    fun rasterize(): Bitmap {
        val key = cacheKeyString()
        val current = cached
        if (current != null && !current.isRecycled && key == cacheKey) return current
        current?.recycle()
        val bmp = buildBitmap()
        cached = bmp
        cacheKey = key
        return bmp
    }

    private fun buildBitmap(): Bitmap {
        val safeText = if (text.isEmpty()) " " else text
        val lines = safeText.split('\n')
        var size = fontSize.coerceIn(8f, 1200f)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(font.family, font.style)
            letterSpacing = this@TextToolManager.letterSpacing
            color = this@TextToolManager.color
            textAlign = when (align) {
                TextAlign.LEFT -> Paint.Align.LEFT
                TextAlign.CENTER -> Paint.Align.CENTER
                TextAlign.RIGHT -> Paint.Align.RIGHT
            }
        }

        // Shrink very long text so the bitmap stays within 4096 px.
        paint.textSize = size
        var maxW = 1f
        for (line in lines) maxW = max(maxW, paint.measureText(line))
        val limit = 4000f
        if (maxW > limit) {
            size *= limit / maxW
            paint.textSize = size
            maxW = 1f
            for (line in lines) maxW = max(maxW, paint.measureText(line))
        }

        val fm = paint.fontMetrics
        val lineHeight = (fm.descent - fm.ascent) * 1.15f
        val pad = size * 0.15f
        val w = (maxW + pad * 2f).toInt().coerceIn(2, 4096)
        val h = (lineHeight * lines.size + pad * 2f).toInt().coerceIn(2, 4096)

        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val x = when (align) {
            TextAlign.LEFT -> pad
            TextAlign.CENTER -> w / 2f
            TextAlign.RIGHT -> w - pad
        }
        var y = pad - fm.ascent
        for (line in lines) {
            canvas.drawText(line, x, y, paint)
            y += lineHeight
        }
        return bitmap
    }
}
