package com.probrush.studio

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.Image
import android.media.MediaCodec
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
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Automatic time-lapse: every stroke / layer action / transform drops a compact
 * 720x720 JPEG keyframe into `filesDir/projects/default/timelapse/` (written on a
 * worker thread, so the UI never stalls). [exportMp4] encodes the frames into a
 * 30 FPS H.264 MP4 with MediaCodec + MediaMuxer and saves it to Movies/ProBrushStudio.
 */
class TimeLapseRecorder(private val context: Context) {

    companion object {
        private const val TAG = "TimeLapseRecorder"
        const val FRAME_SIZE = 720
        const val FPS = 30
        const val JPEG_QUALITY = 70
    }

    private val dir = File(context.filesDir, "projects/default/timelapse").apply { mkdirs() }
    private val executor = Executors.newSingleThreadExecutor()
    private val counter = AtomicInteger(0)

    fun frameCount(): Int = counter.get()

    private fun frameFile(index: Int): File = File(dir, "frame_" + index.toString().padStart(5, '0') + ".jpg")

    /** Appends one keyframe (called on the UI thread; the JPEG encode happens off it). */
    fun capture(bitmap: Bitmap) {
        val copy = bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: return
        executor.execute {
            try {
                val index = counter.getAndIncrement()
                FileOutputStream(frameFile(index)).use { out ->
                    copy.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
                }
            } catch (e: Exception) {
                Log.e(TAG, "frame capture failed", e)
            } finally {
                copy.recycle()
            }
        }
    }

    fun loadFrame(index: Int): Bitmap? {
        return try {
            val file = frameFile(index)
            if (file.exists()) BitmapFactory.decodeFile(file.absolutePath) else null
        } catch (e: Exception) {
            null
        }
    }

    fun clear() {
        executor.execute {
            dir.listFiles()?.forEach { it.delete() }
            counter.set(0)
        }
    }

    /** Encodes all recorded frames into an H.264 MP4 and stores it in Movies/ProBrushStudio. */
    fun exportMp4(onDone: (Uri?) -> Unit) {
        executor.execute {
            val uri = try {
                encode()
            } catch (e: Exception) {
                Log.e(TAG, "time-lapse encode failed", e)
                null
            }
            android.os.Handler(android.os.Looper.getMainLooper()).post { onDone(uri) }
        }
    }

    private fun encode(): Uri? {
        val count = counter.get()
        if (count == 0) return null

        val format = MediaFormat.createVideoFormat("video/avc", FRAME_SIZE, FRAME_SIZE)
        format.setInteger(
            MediaFormat.KEY_COLOR_FORMAT,
            MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
        )
        format.setInteger(MediaFormat.KEY_BIT_RATE, 4_000_000)
        format.setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)

        val codec = MediaCodec.createEncoderByType("video/avc")
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()

        val outFile = File(context.cacheDir, "timelapse_export.mp4")
        if (outFile.exists()) outFile.delete()
        val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

        val info = MediaCodec.BufferInfo()
        val timeoutUs = 10_000L
        var trackIndex = -1
        var muxerStarted = false
        val pixels = IntArray(FRAME_SIZE * FRAME_SIZE)

        fun drain(endOfStream: Boolean) {
            while (true) {
                val outIndex = codec.dequeueOutputBuffer(info, timeoutUs)
                if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    trackIndex = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                    muxerStarted = true
                } else if (outIndex >= 0) {
                    val buf = codec.getOutputBuffer(outIndex)
                    if (buf != null && info.size > 0 && muxerStarted &&
                        (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0
                    ) {
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        muxer.writeSampleData(trackIndex, buf, info)
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                    if (endOfStream && (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                } else {
                    break
                }
            }
        }

        var written = 0
        for (i in 0 until count) {
            val bmp = loadFrame(i) ?: continue
            val frame = if (bmp.width == FRAME_SIZE && bmp.height == FRAME_SIZE) bmp
            else Bitmap.createScaledBitmap(bmp, FRAME_SIZE, FRAME_SIZE, true)
            frame.getPixels(pixels, 0, FRAME_SIZE, 0, 0, FRAME_SIZE, FRAME_SIZE)

            val inIndex = codec.dequeueInputBuffer(timeoutUs)
            if (inIndex >= 0) {
                val image = codec.getInputImage(inIndex)
                if (image != null) fillYuv(image, pixels)
                codec.queueInputBuffer(inIndex, 0, 0, written * 1_000_000L / FPS, 0)
                written++
            }
            drain(false)
        }

        val eosIndex = codec.dequeueInputBuffer(timeoutUs)
        if (eosIndex >= 0) {
            codec.queueInputBuffer(
                eosIndex, 0, 0, written * 1_000_000L / FPS,
                MediaCodec.BUFFER_FLAG_END_OF_STREAM
            )
        }
        drain(true)

        codec.stop()
        codec.release()
        muxer.stop()
        muxer.release()

        return saveToMovies(outFile)
    }

    /** ARGB -> YUV420 (BT.601) written straight into the encoder's input planes. */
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
        val name = "ProBrushStudio_TimeLapse_" + System.currentTimeMillis() + ".mp4"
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
            Log.e(TAG, "saving time-lapse failed", e)
            null
        }
    }

    fun shareVideo(uri: Uri) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share time-lapse"))
    }
}
