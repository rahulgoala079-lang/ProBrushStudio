package com.probrush.studio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import kotlin.math.min

/**
 * Decodes a gallery image for the canvas.
 *
 * The bitmap is downsampled with `inSampleSize` while decoding (never a full-size
 * decode first) so a 4000x3000 photo never blows up memory, then scaled so neither
 * side exceeds [MAX_SIZE] (2048, the canvas size).
 */
class PhotoImportManager(private val context: Context) {

    companion object {
        const val MAX_SIZE = 2048
    }

    fun decodeScaled(uri: Uri, maxSize: Int = MAX_SIZE): Bitmap? {
        return try {
            val resolver = context.contentResolver

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            var sample = 1
            while (bounds.outWidth / sample > maxSize || bounds.outHeight / sample > maxSize) {
                sample *= 2
            }

            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = resolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return null

            if (decoded.width <= maxSize && decoded.height <= maxSize) {
                decoded
            } else {
                val scale = min(maxSize.toFloat() / decoded.width, maxSize.toFloat() / decoded.height)
                val w = (decoded.width * scale).toInt().coerceAtLeast(1)
                val h = (decoded.height * scale).toInt().coerceAtLeast(1)
                val scaled = Bitmap.createScaledBitmap(decoded, w, h, true)
                if (scaled !== decoded) decoded.recycle()
                scaled
            }
        } catch (e: Exception) {
            null
        }
    }
}
