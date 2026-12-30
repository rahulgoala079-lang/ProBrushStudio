package com.probrush.studio

/** Animation playback modes. */
enum class PlaybackMode(val label: String) {
    LOOP("Loop"),
    PING_PONG("Ping-Pong"),
    ONE_SHOT("One Shot")
}

/**
 * Animation Assist state. The paint layers of the document (everything above the
 * background) double as animation frames, so no separate storage is needed.
 */
class AnimationManager {

    var active = false
    var playing = false

    /** Frames per second, 1..30 (default 12). */
    var fps: Int = 12

    /** Onion skin frames behind / ahead, 0..3. */
    var onionFrames: Int = 2

    /** Scales the onion skin alpha (0..1). */
    var onionOpacity: Float = 1f

    var playbackMode: PlaybackMode = PlaybackMode.LOOP

    /** Per-frame hold duration in frames (1..10), keyed by layer id. */
    private val holds = HashMap<Int, Int>()

    fun holdFor(layerId: Int): Int = holds[layerId] ?: 1

    fun setHold(layerId: Int, hold: Int) {
        holds[layerId] = hold.coerceIn(1, 10)
    }

    fun clearHolds() {
        holds.clear()
    }
}
