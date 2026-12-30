package com.probrush.studio

/** Which adjustment the bottom slider bar is editing. */
enum class AdjustmentKind(val title: String) {
    HSB("Hue, Saturation, Brightness"),
    COLOR_BALANCE("Color Balance")
}

/**
 * Live colour-adjustment state. The values are plain floats read by the renderer's
 * preview shader; nothing here touches GL.
 */
class AdjustmentManager {

    /** True while an adjustment session is open (preview shown, not yet applied). */
    var active = false

    var kind: AdjustmentKind = AdjustmentKind.HSB

    /** Hue shift in degrees, -180..180. */
    var hueShift = 0f

    /** Saturation multiplier, 0..2 (1 = unchanged). */
    var saturation = 1f

    /** Brightness offset, -1..1. */
    var brightness = 0f

    /** Colour balance offsets, -1..1 (cyan/red, magenta/green, yellow/blue). */
    var redCyan = 0f
    var greenMagenta = 0f
    var blueYellow = 0f

    /** Before/after preview: true shows the untouched source texture. */
    var compare = false

    fun reset() {
        hueShift = 0f
        saturation = 1f
        brightness = 0f
        redCyan = 0f
        greenMagenta = 0f
        blueYellow = 0f
        compare = false
    }

    fun isDefault(): Boolean =
        hueShift == 0f && saturation == 1f && brightness == 0f &&
            redCyan == 0f && greenMagenta == 0f && blueYellow == 0f

    /** Packs the shader uniforms: hue°, saturation, brightness, balance r/g/b. */
    fun toParams(out: FloatArray) {
        out[0] = hueShift
        out[1] = saturation
        out[2] = brightness
        out[3] = redCyan
        out[4] = greenMagenta
        out[5] = blueYellow
    }
}
