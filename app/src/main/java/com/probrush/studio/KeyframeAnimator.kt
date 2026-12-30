package com.probrush.studio

/**
 * Keyframe motion tweening for animation layers: Translation (X, Y), Scale, Rotation
 * and Opacity keyed at frame indices, interpolated linearly or ease-in-out so playback
 * can move the layer transform on the GPU without redrawing frames.
 */
class KeyframeAnimator {

    enum class Easing { LINEAR, EASE_IN_OUT }

    var easing: Easing = Easing.EASE_IN_OUT

    /** layerId -> list of [frame, tx, ty, scale, rotationDeg, opacity] */
    private val tracks = HashMap<Int, ArrayList<FloatArray>>()

    fun setKeyframe(
        layerId: Int,
        frame: Int,
        tx: Float,
        ty: Float,
        scale: Float,
        rotation: Float,
        opacity: Float
    ) {
        val track = tracks.getOrPut(layerId) { ArrayList() }
        val existing = track.firstOrNull { it[0].toInt() == frame }
        if (existing != null) {
            existing[1] = tx
            existing[2] = ty
            existing[3] = scale
            existing[4] = rotation
            existing[5] = opacity
        } else {
            track.add(floatArrayOf(frame.toFloat(), tx, ty, scale, rotation, opacity))
            track.sortBy { it[0] }
        }
    }

    fun removeKeyframe(layerId: Int, frame: Int) {
        val track = tracks[layerId] ?: return
        track.removeAll { it[0].toInt() == frame }
    }

    fun hasKeyframe(layerId: Int, frame: Int): Boolean {
        val track = tracks[layerId] ?: return false
        return track.any { it[0].toInt() == frame }
    }

    fun keyframeFrames(layerId: Int): List<Int> {
        val track = tracks[layerId] ?: return emptyList()
        return track.map { it[0].toInt() }
    }

    fun hasAny(): Boolean = tracks.any { it.value.isNotEmpty() }

    fun clearLayer(layerId: Int) {
        tracks.remove(layerId)
    }

    fun clear() {
        tracks.clear()
    }

    /**
     * Samples the interpolated transform at [frame]:
     * returns [tx, ty, scale, rotationDeg, opacity] or null when the layer has no keys.
     */
    fun sample(layerId: Int, frame: Int): FloatArray? {
        val track = tracks[layerId] ?: return null
        if (track.isEmpty()) return null
        if (frame <= track.first()[0].toInt()) {
            val k = track.first()
            return floatArrayOf(k[1], k[2], k[3], k[4], k[5])
        }
        if (frame >= track.last()[0].toInt()) {
            val k = track.last()
            return floatArrayOf(k[1], k[2], k[3], k[4], k[5])
        }
        var i = 0
        while (i < track.size - 1 && frame > track[i + 1][0].toInt()) i++
        val a = track[i]
        val b = track[i + 1]
        val span = (b[0] - a[0]).coerceAtLeast(0.0001f)
        var t = (frame - a[0]) / span
        if (easing == Easing.EASE_IN_OUT) {
            t = t * t * (3f - 2f * t)
        }
        return floatArrayOf(
            a[1] + (b[1] - a[1]) * t,
            a[2] + (b[2] - a[2]) * t,
            a[3] + (b[3] - a[3]) * t,
            a[4] + (b[4] - a[4]) * t,
            a[5] + (b[5] - a[5]) * t
        )
    }
}
