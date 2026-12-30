package com.probrush.studio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.HandlerThread
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/**
 * Procreate-style tactile sound effects synthesised in pure Kotlin (no audio files):
 * every cue is a tiny 16-bit mono 44.1 kHz PCM buffer generated once at startup and
 * played asynchronously on a background audio thread with an AudioTrack, so drawing
 * never blocks on audio.
 */
class SoundFxManager(private val context: Context) {

    companion object {
        private const val RATE = 44100

        /** Builds a short sine sweep with an exponential decay envelope. */
        private fun sweep(
            f0: Float, f1: Float, ms: Int, amp: Float, decay: Float = 6f
        ): ShortArray {
            val n = RATE * ms / 1000
            val out = ShortArray(n)
            var phase = 0.0
            for (i in 0 until n) {
                val t = i.toFloat() / n
                val f = f0 + (f1 - f0) * t
                phase += 2.0 * PI * f / RATE
                val env = exp(-decay * t) * amp
                out[i] = (sin(phase) * env * 32767f).toInt().coerceIn(-32768, 32767).toShort()
            }
            return out
        }

        /** Damped impulse click. */
        private fun click(freq: Float, ms: Int, amp: Float): ShortArray {
            val n = RATE * ms / 1000
            val out = ShortArray(n)
            for (i in 0 until n) {
                val t = i.toFloat() / n
                val env = exp(-14f * t) * amp
                out[i] = (sin(2.0 * PI * freq * i / RATE) * env * 32767f)
                    .toInt().coerceIn(-32768, 32767).toShort()
            }
            return out
        }

        /** Soft pink-ish noise for the brush scratch loop. */
        private fun noiseBuffer(ms: Int, amp: Float): ShortArray {
            val n = RATE * ms / 1000
            val out = ShortArray(n)
            var b0 = 0f
            var b1 = 0f
            val rnd = Random(7)
            for (i in 0 until n) {
                val white = rnd.nextFloat() * 2f - 1f
                b0 = 0.997f * b0 + 0.03f * white
                b1 = 0.985f * b1 + 0.02f * white
                val pink = (b0 + b1) * 0.5f
                val fade = if (i < 400) i / 400f else if (i > n - 400) (n - i) / 400f else 1f
                out[i] = (pink * amp * fade * 32767f).toInt().coerceIn(-32768, 32767).toShort()
            }
            return out
        }
    }

    private val quickShape = sweep(420f, 680f, 35, 0.45f, 9f)
    private val colorDrop = sweep(300f, 540f, 45, 0.40f, 7f)
    private val undoClick = click(260f, 18, 0.35f)
    private val redoClick = click(320f, 18, 0.35f)
    private val layerTick = click(500f, 15, 0.32f)
    private val scratch = noiseBuffer(300, 0.5f)

    var soundEffectsEnabled: Boolean = true
    var brushAsmrEnabled: Boolean = false

    private val thread = HandlerThread("SoundFx").also { it.start() }
    private val handler = Handler(thread.looper)
    private var scratchTrack: AudioTrack? = null
    private var scratchVolume = 0f

    private fun muted(): Boolean {
        return try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (am == null) true
            else am.isStreamMute(AudioManager.STREAM_MUSIC) ||
                am.ringerMode == AudioManager.RINGER_MODE_SILENT
        } catch (e: Exception) {
            false
        }
    }

    private fun playBuffer(buffer: ShortArray) {
        if (!soundEffectsEnabled || muted()) return
        handler.post {
            var track: AudioTrack? = null
            try {
                val bytes = buffer.size * 2
                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(bytes)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                track.write(buffer, 0, buffer.size)
                track.play()
                // Release once the tiny buffer has played out.
                handler.postDelayed({
                    try {
                        track.stop()
                        track.release()
                    } catch (e: Exception) {
                        // ignore
                    }
                }, (buffer.size * 1000L / RATE) + 60L)
            } catch (e: Exception) {
                try {
                    track?.release()
                } catch (inner: Exception) {
                    // ignore
                }
            }
        }
    }

    fun playQuickShapeSnap() = playBuffer(quickShape)

    fun playColorDrop() = playBuffer(colorDrop)

    fun playUndoRedo(isRedo: Boolean) = playBuffer(if (isRedo) redoClick else undoClick)

    fun playLayerAction() = playBuffer(layerTick)

    /**
     * Brush ASMR: velocity-modulated paper scratch whisper. Volume follows the stroke
     * speed and fades to 0 when the finger pauses or lifts.
     */
    fun updateBrushScratch(velocity: Float, isTexturedBrush: Boolean) {
        if (!brushAsmrEnabled || muted()) {
            setScratchVolume(0f)
            return
        }
        val v = if (isTexturedBrush) velocity.coerceIn(0f, 1f) else velocity * 0.35f
        setScratchVolume(v.coerceIn(0f, 1f) * 0.55f)
    }

    private fun setScratchVolume(volume: Float) {
        if (volume <= 0.001f && scratchTrack == null) return
        handler.post {
            try {
                var track = scratchTrack
                if (track == null && volume > 0.001f) {
                    track = AudioTrack.Builder()
                        .setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build()
                        )
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(RATE)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .build()
                        )
                        .setBufferSizeInBytes(scratch.size * 2)
                        .setTransferMode(AudioTrack.MODE_STATIC)
                        .build()
                    track.write(scratch, 0, scratch.size)
                    track.setLoopPoints(0, scratch.size, -1)
                    track.play()
                    scratchTrack = track
                }
                if (track != null) {
                    track.setVolume(volume)
                    if (volume <= 0.001f) {
                        track.pause()
                    } else if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                        track.play()
                    }
                }
                scratchVolume = volume
            } catch (e: Exception) {
                // ignore
            }
        }
    }

    fun release() {
        try {
            scratchTrack?.stop()
            scratchTrack?.release()
        } catch (e: Exception) {
            // ignore
        }
        scratchTrack = null
        try {
            thread.quitSafely()
        } catch (e: Exception) {
            // ignore
        }
    }
}
