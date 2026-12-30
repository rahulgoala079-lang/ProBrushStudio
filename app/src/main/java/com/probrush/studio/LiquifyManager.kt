package com.probrush.studio

/** Liquify warp modes. [id] is the shader's `uMode`. */
enum class LiquifyMode(val label: String, val id: Int) {
    PUSH("Push", 0),
    TWIRL("Twirl", 1),
    PINCH("Pinch", 2),
    EXPAND("Expand", 3)
}

/** Live liquify state (mode + brush size + strength), read by the renderer. */
class LiquifyManager {

    var active = false
    var mode: LiquifyMode = LiquifyMode.PUSH

    /** 0..1 -> warp brush radius 100..1024 canvas pixels. */
    var size: Float = 0.35f

    /** 0..1 -> warp strength. */
    var strength: Float = 0.5f

    fun reset() {
        mode = LiquifyMode.PUSH
        size = 0.35f
        strength = 0.5f
    }

    fun radiusPx(): Float = (0.05f + size.coerceIn(0f, 1f) * 0.45f) * Camera2D.CANVAS_SIZE
}
