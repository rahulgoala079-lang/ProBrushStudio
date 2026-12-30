package com.probrush.studio

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.Image
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.io.FileOutputStream

/**
 * Streaming H.264 encoder for the animation export: frames are pushed one by one (as
 * 1080x1080 bitmaps) into MediaCodec and muxed by MediaMuxer, then saved to
 * Movies/ProBrushStudio through MediaStore.
 */
class AnimationExporter(private val context: Context) {

    companion object {
        private const val TAG = "AnimationExporter"
        const val SIZE = 1080
    }

    private var codec: MediaCodec? = null
    private var muxer: MediaMuxer? = null
    private var trackIndex = -1
    private var muxerStarted = false
    private var width = 0
    private var height = 0
    private var fps = 12
    private var frameIndex = 0
    private val info = MediaCodec.BufferInfo()
    private var outFile: File? = null
    private var active = false

    // ---- optional audio track (muxed into the exported MP4) --------------------
    private var audioFile: File? = null
    private var audioExtractor: MediaExtractor? = null
    private var audioTrackIndex = -1
    private var audioSrcTrack = -1

    /** Audio file to mux into the next MP4 export (null = silent). */
    fun setAudio(file: File?) {
        audioFile = file
    }

    private fun prepareAudioTrack(m: MediaMuxer) {
        val file = audioFile ?: return
        if (!file.exists()) return
        try {
            val extractor = MediaExtractor()
            extractor.setDataSource(file.absolutePath)
            var track = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    track = i
                    format = f
                    break
                }
            }
            if (track < 0 || format == null) {
                extractor.release()
                return
            }
            extractor.selectTrack(track)
            audioSrcTrack = track
            audioTrackIndex = m.addTrack(format)
            audioExtractor = extractor
        } catch (e: Exception) {
            Log.e(TAG, "audio track prepare failed", e)
            audioExtractor = null
            audioTrackIndex = -1
        }
    }

    /** Copies every sample of the imported audio file into the muxer. */
    private fun writeAudioTrack(m: MediaMuxer) {
        val extractor = audioExtractor ?: return
        if (audioTrackIndex < 0) return
        try {
            val buffer = java.nio.ByteBuffer.allocateDirect(256 * 1024)
            val info = MediaCodec.BufferInfo()
            while (true) {
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                info.offset = 0
                info.size = size
                info.presentationTimeUs = extractor.sampleTime
                info.flags = extractor.sampleFlags
                m.writeSampleData(audioTrackIndex, buffer, info)
                extractor.advance()
            }
        } catch (e: Exception) {
            Log.e(TAG, "audio mux failed", e)
        }
    }

    private fun releaseAudio() {
        try {
            audioExtractor?.release()
        } catch (e: Exception) {
            // ignore
        }
        audioExtractor = null
        audioTrackIndex = -1
        audioSrcTrack = -1
    }

    // ---- animated GIF (pure Kotlin GifEncoder) ---------------------------------
    private var gifEncoder: GifEncoder? = null
    private var gifStream: FileOutputStream? = null
    private var gifFile: File? = null
    private var gifActive = false

    fun begin(width: Int, height: Int, fps: Int): Boolean {
        cancel()
        return try {
            this.width = width
            this.height = height
            this.fps = fps.coerceIn(1, 60)
            this.frameIndex = 0
            this.muxerStarted = false
            this.trackIndex = -1

            val format = MediaFormat.createVideoFormat("video/avc", width, height)
            format.setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
            )
            format.setInteger(MediaFormat.KEY_BIT_RATE, 8_000_000)
            format.setInteger(MediaFormat.KEY_FRAME_RATE, this.fps)
            format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)

            val c = MediaCodec.createEncoderByType("video/avc")
            c.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            c.start()
            codec = c

            val file = File(context.cacheDir, "animation_export.mp4")
            if (file.exists()) file.delete()
            outFile = file
            muxer = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            active = true
            true
        } catch (e: Exception) {
            Log.e(TAG, "encoder begin failed", e)
            cancel()
            false
        }
    }

    /** Encodes one frame (bitmap is scaled to the export size when needed). */
    fun pushFrame(bitmap: Bitmap) {
        if (!active) return
        val c = codec ?: return
        try {
            val frame = if (bitmap.width == width && bitmap.height == height) bitmap
            else Bitmap.createScaledBitmap(bitmap, width, height, true)
            val pixels = IntArray(width * height)
            frame.getPixels(pixels, 0, width, 0, 0, width, height)

            val inIndex = c.dequeueInputBuffer(10_000L)
            if (inIndex >= 0) {
                val image = c.getInputImage(inIndex)
                if (image != null) fillYuv(image, pixels)
                c.queueInputBuffer(inIndex, 0, 0, frameIndex * 1_000_000L / fps, 0)
                frameIndex++
            }
            drain(c, false)
        } catch (e: Exception) {
            Log.e(TAG, "pushFrame failed", e)
        }
    }

    /** Ends the stream, saves the MP4 and reports its MediaStore uri. */
    fun finish(onDone: (Uri?) -> Unit) {
        if (!active) {
            onDone(null)
            return
        }
        active = false
        val uri = try {
            val c = codec
            if (c != null) {
                val eos = c.dequeueInputBuffer(10_000L)
                if (eos >= 0) {
                    c.queueInputBuffer(
                        eos, 0, 0, frameIndex * 1_000_000L / fps,
                        MediaCodec.BUFFER_FLAG_END_OF_STREAM
                    )
                }
                drain(c, true)
                c.stop()
                c.release()
            }
            codec = null
            muxer?.let {
                if (muxerStarted) {
                    writeAudioTrack(it)
                    it.stop()
                }
                it.release()
            }
            releaseAudio()
            muxer = null
            muxerStarted = false
            val file = outFile
            if (file != null && file.exists() && file.length() > 0) saveToMovies(file) else null
        } catch (e: Exception) {
            Log.e(TAG, "finish failed", e)
            null
        }
        onDone(uri)
    }

    /** Starts an animated GIF export (frames are streamed with [pushGifFrame]). */
    fun beginGif(width: Int, height: Int, fps: Int): Boolean {
        cancelGif()
        return try {
            val file = File(context.cacheDir, "animation_export.gif")
            if (file.exists()) file.delete()
            val stream = FileOutputStream(file)
            gifEncoder = GifEncoder(stream, width, height, fps, loop = true, transparent = false)
            gifStream = stream
            gifFile = file
            gifActive = true
            true
        } catch (e: Exception) {
            Log.e(TAG, "gif begin failed", e)
            cancelGif()
            false
        }
    }

    fun pushGifFrame(bitmap: Bitmap) {
        if (!gifActive) return
        try {
            gifEncoder?.addFrame(bitmap)
        } catch (e: Exception) {
            Log.e(TAG, "gif frame failed", e)
        }
    }

    fun finishGif(onDone: (Uri?) -> Unit) {
        if (!gifActive) {
            onDone(null)
            return
        }
        gifActive = false
        val uri = try {
            gifEncoder?.finish()
            gifStream?.close()
            val file = gifFile
            if (file != null && file.exists() && file.length() > 0) saveToPictures(file) else null
        } catch (e: Exception) {
            Log.e(TAG, "gif finish failed", e)
            null
        }
        gifEncoder = null
        gifStream = null
        onDone(uri)
    }

    fun cancelGif() {
        gifActive = false
        try {
            gifStream?.close()
        } catch (e: Exception) {
            // ignore
        }
        gifEncoder = null
        gifStream = null
    }

    /** Saves the GIF to Pictures/ProBrushStudio through MediaStore. */
    private fun saveToPictures(file: File): Uri? {
        val name = "ProBrushStudio_Animation_" + System.currentTimeMillis() + ".gif"
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/gif")
                    put(
                        MediaStore.Images.Media.RELATIVE_PATH,
                        Environment.DIRECTORY_PICTURES + "/ProBrushStudio"
                    )
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return null
                resolver.openOutputStream(uri)?.use { out ->
                    file.inputStream().use { it.copyTo(out) }
                }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                uri
            } else {
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                    "ProBrushStudio"
                )
                if (!dir.exists() && !dir.mkdirs()) return null
                val target = File(dir, name)
                file.inputStream().use { input ->
                    FileOutputStream(target).use { input.copyTo(it) }
                }
                Uri.fromFile(target)
            }
        } catch (e: Exception) {
            Log.e(TAG, "saving gif failed", e)
            null
        }
    }

    fun cancel() {
        active = false
        try {
            codec?.stop()
        } catch (e: Exception) {
            // ignore
        }
        try {
            codec?.release()
        } catch (e: Exception) {
            // ignore
        }
        codec = null
        try {
            muxer?.release()
        } catch (e: Exception) {
            // ignore
        }
        muxer = null
        muxerStarted = false
    }

    private fun drain(c: MediaCodec, endOfStream: Boolean) {
        val m = muxer ?: return
        while (true) {
            val outIndex = c.dequeueOutputBuffer(info, 10_000L)
            if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if (!muxerStarted) {
                    trackIndex = m.addTrack(c.outputFormat)
                    // Optional audio track muxed from the imported audio file.
                    prepareAudioTrack(m)
                    m.start()
                    muxerStarted = true
                }
            } else if (outIndex >= 0) {
                val buf = c.getOutputBuffer(outIndex)
                if (buf != null && info.size > 0 && muxerStarted &&
                    (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                ) {
                    buf.position(info.offset)
                    buf.limit(info.offset + info.size)
                    m.writeSampleData(trackIndex, buf, info)
                }
                c.releaseOutputBuffer(outIndex, false)
                if (endOfStream && (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
            } else {
                break
            }
        }
    }

    /** ARGB -> YUV420 (BT.601) written into the encoder's input planes. */
    private fun fillYuv(image: Image, pixels: IntArray) {
        val w = image.width
        val h = image.height
        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]
        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer
        val yRow = yPlane.rowStride
        val yPix = yPlane.pixelStride
        val uRow = uPlane.rowStride
        val uPix = uPlane.pixelStride
        val vRow = vPlane.rowStride
        val vPix = vPlane.pixelStride

        for (j in 0 until h) {
            for (i in 0 until w) {
                val c = pixels[j * w + i]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                val y = ((66 * r + 129 * g + 25 * b + 128) shr 8) + 16
                yBuf.put(j * yRow + i * yPix, y.coerceIn(0, 255).toByte())
                if ((j and 1) == 0 && (i and 1) == 0) {
                    val u = ((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128
                    val v = ((112 * r - 94 * g - 18 * b + 128) shr 8) + 128
                    uBuf.put((j / 2) * uRow + (i / 2) * uPix, u.coerceIn(0, 255).toByte())
                    vBuf.put((j / 2) * vRow + (i / 2) * vPix, v.coerceIn(0, 255).toByte())
                }
            }
        }
    }

    private fun saveToMovies(file: File): Uri? {
        val name = "ProBrushStudio_Animation_" + System.currentTimeMillis() + ".mp4"
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, name)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(
                        MediaStore.Video.Media.RELATIVE_PATH,
                        Environment.DIRECTORY_MOVIES + "/ProBrushStudio"
                    )
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return null
                resolver.openOutputStream(uri)?.use { out ->
                    file.inputStream().use { it.copyTo(out) }
                }
                values.clear()
                values.put(MediaStore.Video.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                uri
            } else {
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                    "ProBrushStudio"
                )
                if (!dir.exists() && !dir.mkdirs()) return null
                val target = File(dir, name)
                file.inputStream().use { input ->
                    FileOutputStream(target).use { input.copyTo(it) }
                }
                Uri.fromFile(target)
            }
        } catch (e: Exception) {
            Log.e(TAG, "saving animation failed", e)
            null
        }
    }

    fun shareVideo(uri: Uri) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share animation"))
    }
}
