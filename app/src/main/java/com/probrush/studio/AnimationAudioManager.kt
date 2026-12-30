package com.probrush.studio

import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import android.util.Log
import java.io.File

/**
 * Animation audio track: copies the picked audio file (mp3 / wav / m4a) into the app
 * cache, previews it in sync with frame playback through [MediaPlayer] and exposes the
 * file so [AnimationExporter] can mux it into the exported MP4.
 */
class AnimationAudioManager(private val context: Context) {

    companion object {
        private const val TAG = "AnimAudio"
    }

    private var player: MediaPlayer? = null
    private var audioFile: File? = null

    var fileName: String = ""
        private set

    var durationMs: Long = 0
        private set

    val hasAudio: Boolean get() = audioFile != null && audioFile!!.exists()

    fun file(): File? = audioFile

    /** Copies [uri] into the cache and prepares the preview player. */
    fun load(uri: Uri): Boolean {
        release()
        return try {
            val ext = when {
                uri.toString().contains("wav", true) -> "wav"
                uri.toString().contains("m4a", true) -> "m4a"
                else -> "mp3"
            }
            val out = File(context.cacheDir, "animation_audio.$ext")
            context.contentResolver.openInputStream(uri)?.use { input ->
                out.outputStream().use { output -> input.copyTo(output) }
            } ?: return false
            audioFile = out
            fileName = out.name
            val p = MediaPlayer()
            p.setDataSource(out.absolutePath)
            p.prepare()
            durationMs = p.duration.toLong()
            player = p
            true
        } catch (e: Exception) {
            Log.e(TAG, "audio load failed", e)
            false
        }
    }

    /** Starts preview playback from [fromMs] (synced with the frame playback). */
    fun play(fromMs: Long = 0L) {
        val p = player ?: return
        try {
            if (p.isPlaying) return
            p.seekTo(fromMs.toInt().coerceAtLeast(0))
            p.start()
        } catch (e: Exception) {
            Log.e(TAG, "audio play failed", e)
        }
    }

    fun pause() {
        try {
            val p = player ?: return
            if (p.isPlaying) p.pause()
        } catch (e: Exception) {
            // ignore
        }
    }

    fun stop() {
        try {
            val p = player ?: return
            if (p.isPlaying) p.stop()
            p.prepare()
            p.seekTo(0)
        } catch (e: Exception) {
            // ignore
        }
    }

    fun release() {
        try {
            player?.release()
        } catch (e: Exception) {
            // ignore
        }
        player = null
    }
}
