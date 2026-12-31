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

    /** Frames per second, 1..60 (default 12). */
    var fps: Int = 12

    /** Onion skin frames behind / ahead, 0..4. */
    var onionFrames: Int = 2

    /** Scales the onion skin alpha (0..1). */
    var onionOpacity: Float = 1f

    /** Draws the active frame slightly transparent so the onion skin shows through. */
    var blendPrimary = false

    /** Keyframe motion tweening mode: tapping a frame toggles its keyframe. */
    var keyframeMode = false

    var playbackMode: PlaybackMode = PlaybackMode.LOOP

    /** Multi-track view: layer groups play as parallel tracks. */
    var multiTrack = false

    /** Frame layer copied with Copy Frame (-1 none). */
    var copiedFrameId = -1

    /** Layer pinned as a static background (drawn at 100% behind every frame), -1 none. */
    var pinnedBackgroundId: Int = -1

    /** Layer pinned as a static foreground (drawn at 100% in front of every frame), -1 none. */
    var pinnedForegroundId: Int = -1

    /** Per-frame hold duration in frames (1..24), keyed by layer id. */
    private val holds = HashMap<Int, Int>()

    fun holdFor(layerId: Int): Int = holds[layerId] ?: 1

    fun setHold(layerId: Int, hold: Int) {
        holds[layerId] = hold.coerceIn(1, 24)
    }

    fun clearHolds() {
        holds.clear()
    }
}
