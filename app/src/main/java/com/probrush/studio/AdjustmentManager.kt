package com.probrush.studio

/** Which adjustment the bottom slider bar is editing. */
enum class AdjustmentKind(val title: String, val id: Int) {
    HSB("Hue, Saturation, Brightness", 0),
    COLOR_BALANCE("Color Balance", 1),
    GAUSSIAN_BLUR("Gaussian Blur", 2),
    BLOOM("Bloom (Glow)", 3),
    SHARPEN("Sharpen", 4),
    CURVES("Curves", 5),
    GRADIENT_MAP("Gradient Map", 6),
    CHROMATIC("Chromatic Aberration", 7),
    HALFTONE("Comic Halftone", 8)
}

/** Three-stop palettes for the Gradient Map filter. */
object GradientPalettes {
    val NAMES = arrayOf(
        "Cyberpunk Neon", "Golden Sunset", "Vintage Sepia",
        "Emerald Matrix", "Crimson Noir", "Arctic Ice"
    )
    val COLORS = arrayOf(
        intArrayOf(0xFF0B1026.toInt(), 0xFFFF2E88.toInt(), 0xFF00F0FF.toInt()),
        intArrayOf(0xFF2B1055.toInt(), 0xFFFF8A3D.toInt(), 0xFFFFE79B.toInt()),
        intArrayOf(0xFF1E140C.toInt(), 0xFF9C6B3C.toInt(), 0xFFF3E0C1.toInt()),
        intArrayOf(0xFF04160B.toInt(), 0xFF1FA84A.toInt(), 0xFFC8FFD4.toInt()),
        intArrayOf(0xFF12060A.toInt(), 0xFFB3122E.toInt(), 0xFFFFD9DE.toInt()),
        intArrayOf(0xFF0A1A2F.toInt(), 0xFF5AA9E6.toInt(), 0xFFEAF6FF.toInt())
    )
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

    /** Gaussian blur radius, 0..1 (1 = 64 px kernel radius). */
    var blurRadius = 0f

    /** Bloom: highlight threshold 0..1. */
    var bloomThreshold = 0.55f

    /** Bloom: glow size 0..1. */
    var bloomSize = 0.5f

    /** Bloom: additive burn / intensity 0..1. */
    var bloomBurn = 0.6f

    /** Unsharp-mask amount 0..1. */
    var sharpen = 0f

    /** Gradient map: palette index + blend intensity 0..1. */
    var gradientPalette = 0
    var gradientIntensity = 0.85f

    /** Chromatic aberration: RGB split amount + radial falloff, 0..1. */
    var chromaDisplace = 0.35f
    var chromaFalloff = 0.5f

    /** Comic halftone: dot size + contrast, 0..1. */
    var halftoneSize = 0.5f
    var halftoneContrast = 0.6f

    /** Before/after preview: true shows the untouched source texture. */
    var compare = false

    fun reset() {
        hueShift = 0f
        saturation = 1f
        brightness = 0f
        redCyan = 0f
        greenMagenta = 0f
        blueYellow = 0f
        blurRadius = 0f
        bloomThreshold = 0.55f
        bloomSize = 0.5f
        bloomBurn = 0.6f
        sharpen = 0f
        gradientIntensity = 0.85f
        chromaDisplace = 0.35f
        chromaFalloff = 0.5f
        halftoneSize = 0.5f
        halftoneContrast = 0.6f
        compare = false
    }

    fun isDefault(): Boolean =
        hueShift == 0f && saturation == 1f && brightness == 0f &&
            redCyan == 0f && greenMagenta == 0f && blueYellow == 0f &&
            blurRadius == 0f && sharpen == 0f &&
            bloomThreshold == 0.55f && bloomSize == 0.5f && bloomBurn == 0.6f

    /**
     * Packs the shader uniforms:
     * 0 hue°, 1 saturation, 2 brightness, 3..5 colour balance,
     * 6 blur radius, 7 bloom threshold, 8 bloom size, 9 bloom burn, 10 sharpen.
     */
    fun toParams(out: FloatArray) {
        out[0] = hueShift
        out[1] = saturation
        out[2] = brightness
        out[3] = redCyan
        out[4] = greenMagenta
        out[5] = blueYellow
        out[6] = blurRadius
        out[7] = bloomThreshold
        out[8] = bloomSize
        out[9] = bloomBurn
        out[10] = sharpen
        out[11] = gradientIntensity
        out[12] = chromaDisplace
        out[13] = chromaFalloff
        out[14] = halftoneSize
        out[15] = halftoneContrast
    }
}
