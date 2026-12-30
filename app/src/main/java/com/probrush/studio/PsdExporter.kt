package com.probrush.studio

import java.io.ByteArrayOutputStream
import java.io.OutputStream

/**
 * Pure Kotlin Adobe Photoshop .PSD writer (spec version 1).
 *
 * Layout: "8BPS" header (RGB, 8 bit), empty colour-mode and image-resource sections,
 * a Layer and Mask Information section with one record per layer (bounds, name,
 * opacity, visibility flag, blend mode key, PackBits RLE compressed R/G/B/A channels)
 * and a flattened RLE composite image. No third-party library is involved.
 */
class PsdExporter {

    /** One layer to write: full-canvas ARGB pixels (premultiplied). */
    class PsdLayer(
        val name: String,
        val pixels: IntArray,
        val opacity: Int,
        val visible: Boolean,
        val blendKey: String
    )

    companion object {
        fun blendKeyFor(blendId: Int): String = when (blendId) {
            1 -> "mul "
            2 -> "scrn"
            3 -> "over"
            4 -> "lddg"
            5 -> "div "
            else -> "norm"
        }
    }

    private fun writeInt(out: OutputStream, v: Int) {
        out.write((v ushr 24) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write(v and 0xFF)
    }

    private fun writeShort(out: OutputStream, v: Int) {
        out.write((v ushr 8) and 0xFF)
        out.write(v and 0xFF)
    }

    /** PackBits RLE for one row of bytes. */
    private fun packBits(row: ByteArray, length: Int): ByteArray {
        val out = ByteArrayOutputStream(length + 16)
        var i = 0
        while (i < length) {
            // Count the run length at i.
            var run = 1
            while (i + run < length && run < 128 && row[i + run] == row[i]) run++
            if (run >= 3) {
                out.write(257 - run)             // -(run - 1)
                out.write(row[i].toInt() and 0xFF)
                i += run
            } else {
                // Literal run until the next 3-byte repeat or 128 bytes.
                val start = i
                var count = 0
                while (i < length && count < 128) {
                    if (i + 2 < length && row[i] == row[i + 1] && row[i] == row[i + 2]) break
                    i++
                    count++
                }
                out.write(count - 1)
                for (k in start until start + count) out.write(row[k].toInt() and 0xFF)
            }
        }
        return out.toByteArray()
    }

    /** Encodes one channel plane (row-major, `w * h` bytes) as PackBits rows. */
    private fun encodePlane(plane: ByteArray, w: Int, h: Int): ByteArray {
        val rowData = ArrayList<ByteArray>(h)
        for (y in 0 until h) {
            val row = ByteArray(w)
            System.arraycopy(plane, y * w, row, 0, w)
            rowData.add(packBits(row, w))
        }
        val out = ByteArrayOutputStream()
        for (r in rowData) writeShort(out, r.size)
        for (r in rowData) out.write(r)
        return out.toByteArray()
    }

    /**
     * Writes a complete PSD to [out]. [composite] is the flattened ARGB image
     * (`width * height` pixels); layers are written bottom to top.
     */
    fun write(
        out: OutputStream,
        width: Int,
        height: Int,
        layers: List<PsdLayer>,
        composite: IntArray
    ) {
        // ---- File header ----
        out.write("8BPS".toByteArray(Charsets.US_ASCII))
        writeShort(out, 1)                 // version
        for (i in 0 until 6) out.write(0)  // reserved
        writeShort(out, 4)                 // channels (RGBA)
        writeInt(out, height)
        writeInt(out, width)
        writeShort(out, 8)                 // depth
        writeShort(out, 3)                 // colour mode: RGB

        // ---- Colour Mode Data (empty) ----
        writeInt(out, 0)
        // ---- Image Resources (empty) ----
        writeInt(out, 0)

        // ---- Layer and Mask Information ----
        val layerInfo = ByteArrayOutputStream()
        writeShort(layerInfo, layers.size)

        // Layer records
        val channelData = ByteArrayOutputStream()
        for (layer in layers) {
            writeInt(layerInfo, 0)             // top
            writeInt(layerInfo, 0)             // left
            writeInt(layerInfo, height)        // bottom
            writeInt(layerInfo, width)         // right
            writeShort(layerInfo, 4)           // 4 channels: A, R, G, B

            // Channel planes
            val a = ByteArray(width * height)
            val r = ByteArray(width * height)
            val g = ByteArray(width * height)
            val b = ByteArray(width * height)
            for (i in 0 until width * height) {
                val c = layer.pixels[i]
                a[i] = ((c ushr 24) and 0xFF).toByte()
                r[i] = ((c ushr 16) and 0xFF).toByte()
                g[i] = ((c ushr 8) and 0xFF).toByte()
                b[i] = (c and 0xFF).toByte()
            }
            val planes = arrayOf(a, r, g, b)
            val channelIds = intArrayOf(-1, 0, 1, 2)
            for (ci in 0 until 4) {
                val encoded = encodePlane(planes[ci], width, height)
                writeShort(layerInfo, channelIds[ci])
                writeInt(layerInfo, encoded.size + 2)   // compression short + data
                writeShort(channelData, 1)              // RLE compression
                channelData.write(encoded)
            }

            // Blend mode signature + key
            layerInfo.write("8BIM".toByteArray(Charsets.US_ASCII))
            val key = layer.blendKey.take(4).padEnd(4, ' ')
            layerInfo.write(key.toByteArray(Charsets.US_ASCII))
            layerInfo.write(layer.opacity.coerceIn(0, 255))   // opacity
            layerInfo.write(0)                                // clipping
            layerInfo.write(if (layer.visible) 0 else 2)      // flags (bit 1 = hidden)
            layerInfo.write(0)                                // filler

            // Extra data: mask (0), blending ranges (0), pascal name padded to 4
            val nameBytes = layer.name.toByteArray(Charsets.US_ASCII)
            val nameLen = nameBytes.size.coerceAtMost(255)
            val namePadded = (1 + nameLen + 3) / 4 * 4
            val extraLen = 4 + 4 + namePadded
            writeInt(layerInfo, extraLen)
            writeInt(layerInfo, 0)     // layer mask data length
            writeInt(layerInfo, 0)     // blending ranges length
            layerInfo.write(nameLen)
            layerInfo.write(nameBytes, 0, nameLen)
            for (i in 0 until namePadded - 1 - nameLen) layerInfo.write(0)
        }

        // Channel image data follows the records.
        layerInfo.write(channelData.toByteArray())

        // Layer info length (padded to an even number)
        var layerInfoBytes = layerInfo.toByteArray()
        if (layerInfoBytes.size % 2 != 0) {
            layerInfoBytes += 0
        }
        val layerAndMaskLen = 4 + layerInfoBytes.size + 4  // layerInfoLen + data + global mask len

        writeInt(out, layerAndMaskLen)
        writeInt(out, layerInfoBytes.size)
        out.write(layerInfoBytes)
        writeInt(out, 0)             // global layer mask info (empty)

        // ---- Image Data: RLE flattened composite (R, G, B, A) ----
        writeShort(out, 1)           // RLE
        val planes = arrayOf(
            ByteArray(width * height), ByteArray(width * height),
            ByteArray(width * height), ByteArray(width * height)
        )
        for (i in 0 until width * height) {
            val c = composite[i]
            planes[0][i] = ((c ushr 16) and 0xFF).toByte()
            planes[1][i] = ((c ushr 8) and 0xFF).toByte()
            planes[2][i] = (c and 0xFF).toByte()
            planes[3][i] = ((c ushr 24) and 0xFF).toByte()
        }
        val encodedRows = ArrayList<ByteArray>(4 * height)
        for (p in planes) {
            for (y in 0 until height) {
                val row = ByteArray(width)
                System.arraycopy(p, y * width, row, 0, width)
                encodedRows.add(packBits(row, width))
            }
        }
        for (r in encodedRows) writeShort(out, r.size)
        for (r in encodedRows) out.write(r)
        out.flush()
    }
}
