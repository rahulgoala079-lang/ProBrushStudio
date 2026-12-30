package com.probrush.studio

import android.graphics.Bitmap
import java.io.OutputStream

/**
 * Pure Kotlin animated GIF89a encoder (no third-party libraries).
 *
 * - global 6x6x6 web-safe colour cube + 40-step grey ramp (256 colours)
 * - NETSCAPE2.0 application block for infinite looping
 * - per-frame Graphic Control Extension with a delay of 100 / fps centiseconds
 * - optional transparency (index 255) for pixels below the alpha threshold
 * - variable-width LZW image data with sub-blocks of up to 255 bytes
 */
class GifEncoder(
    private val out: OutputStream,
    private val width: Int,
    private val height: Int,
    fps: Int,
    private val loop: Boolean = true,
    private val transparent: Boolean = false
) {

    companion object {
        private const val TRANSPARENT_INDEX = 255
    }

    private val delayCs: Int = (100 / fps.coerceIn(1, 50)).coerceAtLeast(2)
    private val pixels = IntArray(width * height)
    private val indices = ByteArray(width * height)

    /** 6x6x6 cube (216 entries) + 39 greys -> 255 palette entries, 255 = transparent. */
    private val palette = ByteArray(256 * 3)

    private var headerWritten = false

    init {
        buildPalette()
    }

    private fun buildPalette() {
        var i = 0
        for (r in 0 until 6) {
            for (g in 0 until 6) {
                for (b in 0 until 6) {
                    palette[i * 3] = (r * 51).toByte()
                    palette[i * 3 + 1] = (g * 51).toByte()
                    palette[i * 3 + 2] = (b * 51).toByte()
                    i++
                }
            }
        }
        // 39-step grey ramp (216 .. 254)
        for (k in 0 until 39) {
            val v = (k * 255 / 38).coerceIn(0, 255)
            palette[i * 3] = v.toByte()
            palette[i * 3 + 1] = v.toByte()
            palette[i * 3 + 2] = v.toByte()
            i++
        }
        // 255 stays black (unused / transparent slot)
    }

    private fun writeHeaderIfNeeded() {
        if (headerWritten) return
        headerWritten = true
        out.write("GIF89a".toByteArray(Charsets.US_ASCII))
        writeShort(width)
        writeShort(height)
        out.write(0xF7)            // global colour table, 256 entries, 8-bit colour
        out.write(0)               // background colour index
        out.write(0)               // pixel aspect ratio
        out.write(palette)
        if (loop) {
            // NETSCAPE2.0 looping extension (loop forever)
            out.write(0x21)
            out.write(0xFF)
            out.write(0x0B)
            out.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
            out.write(0x03)
            out.write(0x01)
            writeShort(0)
            out.write(0x00)
        }
    }

    private fun writeShort(v: Int) {
        out.write(v and 0xFF)
        out.write((v shr 8) and 0xFF)
    }

    /** Appends one frame (bitmap is scaled to the encoder size when needed). */
    fun addFrame(bitmap: Bitmap) {
        writeHeaderIfNeeded()
        val frame = if (bitmap.width == width && bitmap.height == height) bitmap
        else Bitmap.createScaledBitmap(bitmap, width, height, true)
        frame.getPixels(pixels, 0, width, 0, 0, width, height)
        quantize()

        // Graphic Control Extension
        out.write(0x21)
        out.write(0xF9)
        out.write(0x04)
        val disposal = 2 // restore to background before the next frame
        val transparentFlag = if (transparent) 1 else 0
        out.write((disposal shl 2) or transparentFlag)
        writeShort(delayCs)
        out.write(if (transparent) TRANSPARENT_INDEX else 0)
        out.write(0x00)

        // Image Descriptor
        out.write(0x2C)
        writeShort(0)
        writeShort(0)
        writeShort(width)
        writeShort(height)
        out.write(0x00)            // no local colour table, not interlaced

        // LZW image data
        out.write(8)               // minimum code size
        val lzw = LzwWriter(out)
        lzw.write(indices)
        lzw.finish()
        out.write(0x00)            // block terminator
    }

    fun finish() {
        writeHeaderIfNeeded()
        out.write(0x3B)
        out.flush()
    }

    private fun quantize() {
        for (i in pixels.indices) {
            val c = pixels[i]
            val a = (c ushr 24) and 0xFF
            if (transparent && a < 128) {
                indices[i] = TRANSPARENT_INDEX.toByte()
                continue
            }
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            val ri = ((r + 25) / 51).coerceIn(0, 5)
            val gi = ((g + 25) / 51).coerceIn(0, 5)
            val bi = ((b + 25) / 51).coerceIn(0, 5)
            indices[i] = (ri * 36 + gi * 6 + bi).toByte()
        }
    }

    /** GIF variable-width LZW writer with 255-byte sub-blocks. */
    private inner class LzwWriter(private val stream: OutputStream) {
        private val block = ByteArray(255)
        private var blockLen = 0
        private var bitBuffer = 0
        private var bitCount = 0
        private var codeSize = 9
        private var nextCode = 258
        private val dict = HashMap<Int, Int>(8192)

        private fun flushBlock() {
            if (blockLen == 0) return
            stream.write(blockLen)
            stream.write(block, 0, blockLen)
            blockLen = 0
        }

        private fun emitByte(b: Int) {
            block[blockLen++] = b.toByte()
            if (blockLen == 255) flushBlock()
        }

        private fun emit(code: Int) {
            bitBuffer = bitBuffer or (code shl bitCount)
            bitCount += codeSize
            while (bitCount >= 8) {
                emitByte(bitBuffer and 0xFF)
                bitBuffer = bitBuffer ushr 8
                bitCount -= 8
            }
        }

        fun write(data: ByteArray) {
            dict.clear()
            codeSize = 9
            nextCode = 258
            emit(256)                    // clear code
            if (data.isEmpty()) return

            var prefix = data[0].toInt() and 0xFF
            for (i in 1 until data.size) {
                val k = data[i].toInt() and 0xFF
                val key = (prefix shl 8) or k
                val existing = dict[key]
                if (existing != null) {
                    prefix = existing
                } else {
                    emit(prefix)
                    dict[key] = nextCode
                    nextCode++
                    if (nextCode > (1 shl codeSize) && codeSize < 12) codeSize++
                    if (nextCode >= 4096) {
                        emit(256)
                        dict.clear()
                        codeSize = 9
                        nextCode = 258
                    }
                    prefix = k
                }
            }
            emit(prefix)
            emit(257)                    // end of information
        }

        fun finish() {
            if (bitCount > 0) {
                emitByte(bitBuffer and 0xFF)
                bitBuffer = 0
                bitCount = 0
            }
            flushBlock()
        }
    }
}
