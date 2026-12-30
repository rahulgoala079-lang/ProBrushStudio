package com.probrush.studio

import kotlin.math.cos
import kotlin.math.sin

/**
 * Procreate Dreams-style animated camera track: zoom / pan / rotation keyframes at
 * timeline frames, smoothly interpolated (cubic ease-in-out), plus one-tap 4-frame
 * decaying impact shake impulses for anime-style hits.
 */
class CameraTrackManager {

    class Keyframe(
        val frame: Int,
        var zoom: Float,
        var panX: Float,
        var panY: Float,
        var rotDeg: Float
    )

    companion object {
        const val SHAKE_FRAMES = 4
        const val SHAKE_AMPLITUDE = 18f      // canvas pixels at full strength
    }

    var enabled: Boolean = false

    val keys: MutableList<Keyframe> = ArrayList()
    private val shakes: HashMap<Int, Float> = HashMap()

    /** Records (or replaces) a camera keyframe at [frame]. */
    fun setKeyframe(frame: Int, zoom: Float, panX: Float, panY: Float, rotDeg: Float) {
        val existing = keys.firstOrNull { it.frame == frame }
        if (existing != null) {
            existing.zoom = zoom
            existing.panX = panX
            existing.panY = panY
            existing.rotDeg = rotDeg
        } else {
            keys.add(Keyframe(frame, zoom, panX, panY, rotDeg))
            keys.sortBy { it.frame }
        }
    }

    fun hasKeyAt(frame: Int): Boolean = keys.any { it.frame == frame }

    fun removeKeyAt(frame: Int) {
        keys.removeAll { it.frame == frame }
    }

    /** Injects a decaying 4-frame shake starting at [frame]. */
    fun addShake(frame: Int, strength: Float = 1f) {
        shakes[frame] = strength.coerceIn(0.1f, 2f)
    }

    fun hasShakeAt(frame: Int): Boolean {
        for (k in 0 until SHAKE_FRAMES) if (shakes.containsKey(frame - k)) return true
        return false
    }

    fun clear() {
        keys.clear()
        shakes.clear()
    }

    /**
     * Samples the camera at [frame]: returns [zoom, panX, panY, rotDeg] with the shake
     * offsets already folded into panX / panY.
     */
    fun sample(frame: Int): FloatArray {
        val out = floatArrayOf(1f, 0f, 0f, 0f)
        if (keys.isEmpty()) {
            applyShake(frame, out)
            return out
        }
        if (frame <= keys[0].frame) {
            val k = keys[0]
            out[0] = k.zoom
            out[1] = k.panX
            out[2] = k.panY
            out[3] = k.rotDeg
        } else if (frame >= keys[keys.size - 1].frame) {
            val k = keys[keys.size - 1]
            out[0] = k.zoom
            out[1] = k.panX
            out[2] = k.panY
            out[3] = k.rotDeg
        } else {
            var a = keys[0]
            var b = keys[keys.size - 1]
            for (i in 0 until keys.size - 1) {
                if (frame >= keys[i].frame && frame <= keys[i + 1].frame) {
                    a = keys[i]
                    b = keys[i + 1]
                    break
                }
            }
            val span = (b.frame - a.frame).coerceAtLeast(1)
            val t = (frame - a.frame) / span.toFloat()
            val e = t * t * (3f - 2f * t)        // cubic ease-in-out
            out[0] = a.zoom + (b.zoom - a.zoom) * e
            out[1] = a.panX + (b.panX - a.panX) * e
            out[2] = a.panY + (b.panY - a.panY) * e
            out[3] = a.rotDeg + (b.rotDeg - a.rotDeg) * e
        }
        applyShake(frame, out)
        return out
    }

    private fun applyShake(frame: Int, out: FloatArray) {
        var dx = 0f
        var dy = 0f
        for (k in 0 until SHAKE_FRAMES) {
            val strength = shakes[frame - k] ?: continue
            val decay = Math.pow(0.55, k.toDouble()).toFloat()
            val amp = SHAKE_AMPLITUDE * strength * decay
            val seed = (frame - k) * 9301 + 49297
            val a = (seed % 360) * Math.PI.toFloat() / 180f
            dx += cos(a) * amp
            dy += sin(a) * amp
        }
        out[1] += dx
        out[2] += dy
    }
}
