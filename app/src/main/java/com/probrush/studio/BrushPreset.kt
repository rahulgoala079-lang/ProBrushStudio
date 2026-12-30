package com.probrush.studio

/** Which procedural texture the brush stamp uses (see [BrushTextureGenerator]). */
object BrushTextureKind {
    const val PENCIL = 0
    const val INK = 1
    const val CHISEL = 2
    const val AIRBRUSH = 3
    const val WATERCOLOR = 4
    const val CHARCOAL = 5
    const val PASTEL = 6
    const val DRY_INK = 7
    const val BRISTLE = 8
    const val FLAT = 9
    const val GOUACHE = 10
    const val NOZZLE = 11
    const val HARD_AIR = 12
    const val SPRAY = 13
    const val GLOW = 14
    const val BOKEH = 15
    const val SMOKE = 16
    const val SCRIPT = 17
    const val MARKER = 18
    const val CUSTOM = 99
}

/**
 * A complete brush definition. [BrushPresets] holds the 26 built-in brushes; the
 * preset is copied into [BrushSettings] when the user picks it in the Brush Library.
 */
class BrushPreset(
    val id: String,
    val name: String,
    val category: String,
    val textureKind: Int,
    val size: Float,
    val opacity: Float,
    val flow: Float,
    val spacing: Float,
    val hardness: Float,
    val scatter: Float,
    val angle: Float,
    val rotationJitter: Float,
    val grain: Float,
    val wetEdge: Float,
    val streamline: Float,
    val taper: Float,
    val pressureSize: Float,
    val pressureOpacity: Float
) {
    /** Imported / custom brushes carry their own 256x256 stamp bitmap. */
    var stampBitmap: android.graphics.Bitmap? = null

    /** Optional bundled asset names (assets/brushes/shapes|grains) for this brush. */
    var assetShape: String? = null
    var assetGrain: String? = null

    /** Default live motion filter (stage 1) for this brush: 0.35, or 0.75 inking/calligraphy. */
    var motionFilter: Float = 0.35f
}

/**
 * The 26 built-in Procreate-style brushes across six categories:
 * Sketching, Inking, Painting, Calligraphy, Airbrushing and Luminance & FX.
 */
object BrushPresets {

    const val SKETCHING = "Sketching"
    const val INKING = "Inking"
    const val PAINTING = "Painting"
    const val CALLIGRAPHY = "Calligraphy"
    const val AIRBRUSHING = "Airbrushing"
    const val LUMINANCE = "Luminance & FX"
    const val MANGA = "Manga & Screentones"
    const val TEXTURES = "Textures"
    const val ORGANICS = "Organics & Foliage"
    const val SPRAYPAINTS = "Spraypaints"
    const val RETRO = "Retro & Comic"
    const val WATER = "Water & Elements"
    const val INDUSTRIAL = "Industrial & Tech"
    const val VINTAGE = "Vintage & Woodcut"
    const val ABSTRACT = "Abstract & FX"
    const val PORTRAIT = "Portrait, Hair & Fur"
    const val RECENT = "Recent"
    const val PENCILS = "Pencils"
    const val PENS = "Pens"
    const val INKS = "Inks"
    const val MARKERS = "Markers"
    const val PASTELS = "Pastels"
    const val OILS = "Oils"
    const val GOUACHE = "Gouache"
    const val WATERCOLORS = "Watercolors"
    const val CHARCOALS = "Charcoals"
    const val LETTERING = "Lettering"
    const val CUSTOM = "Imported / Custom"

    val CATEGORIES: List<String> = listOf(
        SKETCHING, INKING, PAINTING, CALLIGRAPHY, AIRBRUSHING, LUMINANCE, MANGA,
        TEXTURES, ORGANICS, SPRAYPAINTS, RETRO, WATER,
        INDUSTRIAL, VINTAGE, ABSTRACT, PORTRAIT,
        PENCILS, PENS, INKS, MARKERS, PASTELS, OILS, GOUACHE, WATERCOLORS,
        CHARCOALS, LETTERING
    )

    private fun brush(
        id: String,
        name: String,
        category: String,
        kind: Int,
        size: Float,
        opacity: Float,
        flow: Float,
        spacing: Float,
        hardness: Float,
        scatter: Float = 0f,
        angle: Float = 0f,
        rotationJitter: Float = 0f,
        grain: Float = 0.2f,
        wetEdge: Float = 0f,
        streamline: Float = 0.2f,
        taper: Float = 0.6f,
        pressureSize: Float = 0.4f,
        pressureOpacity: Float = 0.4f
    ): BrushPreset = BrushPreset(
        id, name, category, kind, size, opacity, flow, spacing, hardness, scatter, angle,
        rotationJitter, grain, wetEdge, streamline, taper, pressureSize, pressureOpacity
    )

    val ALL: List<BrushPreset> = listOf(
        // ---- Sketching --------------------------------------------------------
        brush(
            "6b-pencil", "6B Pencil", SKETCHING, BrushTextureKind.PENCIL,
            size = 24f, opacity = 0.85f, flow = 0.30f, spacing = 0.05f, hardness = 0.35f,
            scatter = 0.30f, rotationJitter = 0.30f, grain = 0.95f, streamline = 0.10f,
            taper = 0.70f, pressureSize = 0.55f, pressureOpacity = 0.85f
        ),
        brush(
            "hb-pencil", "HB Sketch Pencil", SKETCHING, BrushTextureKind.PENCIL,
            size = 14f, opacity = 0.90f, flow = 0.35f, spacing = 0.05f, hardness = 0.50f,
            scatter = 0.20f, rotationJitter = 0.20f, grain = 0.70f, streamline = 0.15f,
            taper = 0.75f, pressureSize = 0.55f, pressureOpacity = 0.80f
        ),
        brush(
            "peppermint", "Peppermint", SKETCHING, BrushTextureKind.PENCIL,
            size = 30f, opacity = 0.80f, flow = 0.40f, spacing = 0.06f, hardness = 0.30f,
            scatter = 0.25f, rotationJitter = 0.45f, grain = 0.60f, streamline = 0.25f,
            taper = 0.55f, pressureSize = 0.45f, pressureOpacity = 0.60f
        ),
        brush(
            "soft-pastel", "Soft Pastel", SKETCHING, BrushTextureKind.PASTEL,
            size = 44f, opacity = 0.75f, flow = 0.45f, spacing = 0.08f, hardness = 0.25f,
            scatter = 0.35f, rotationJitter = 0.60f, grain = 0.90f, streamline = 0.10f,
            taper = 0.35f, pressureSize = 0.40f, pressureOpacity = 0.65f
        ),
        brush(
            "willow-charcoal", "Willow Charcoal", SKETCHING, BrushTextureKind.CHARCOAL,
            size = 38f, opacity = 0.85f, flow = 0.50f, spacing = 0.07f, hardness = 0.20f,
            scatter = 0.45f, rotationJitter = 0.85f, grain = 0.95f, streamline = 0.08f,
            taper = 0.40f, pressureSize = 0.50f, pressureOpacity = 0.70f
        ),

        // ---- Inking -----------------------------------------------------------
        brush(
            "technical-pen", "Technical Pen", INKING, BrushTextureKind.INK,
            size = 10f, opacity = 1.0f, flow = 1.0f, spacing = 0.02f, hardness = 0.95f,
            grain = 0.05f, streamline = 0.85f, taper = 1.0f,
            pressureSize = 0.15f, pressureOpacity = 0.10f
        ),
        brush(
            "studio-pen", "Studio Pen", INKING, BrushTextureKind.INK,
            size = 18f, opacity = 1.0f, flow = 0.90f, spacing = 0.03f, hardness = 0.85f,
            grain = 0.05f, streamline = 0.55f, taper = 0.85f,
            pressureSize = 0.70f, pressureOpacity = 0.25f
        ),
        brush(
            "syrup", "Syrup", INKING, BrushTextureKind.INK,
            size = 28f, opacity = 1.0f, flow = 0.95f, spacing = 0.03f, hardness = 0.80f,
            grain = 0.05f, streamline = 0.70f, taper = 1.0f,
            pressureSize = 0.60f, pressureOpacity = 0.20f
        ),
        brush(
            "dry-ink", "Dry Ink", INKING, BrushTextureKind.DRY_INK,
            size = 20f, opacity = 0.90f, flow = 0.70f, spacing = 0.04f, hardness = 0.55f,
            grain = 0.85f, streamline = 0.40f, taper = 0.60f,
            pressureSize = 0.45f, pressureOpacity = 0.50f
        ),
        brush(
            "fine-liner", "Fine Liner", INKING, BrushTextureKind.INK,
            size = 4f, opacity = 1.0f, flow = 1.0f, spacing = 0.02f, hardness = 0.98f,
            grain = 0.02f, streamline = 0.80f, taper = 0.95f,
            pressureSize = 0.20f, pressureOpacity = 0.10f
        ),

        // ---- Painting ---------------------------------------------------------
        brush(
            "round-oil", "Round Oil Brush", PAINTING, BrushTextureKind.BRISTLE,
            size = 46f, opacity = 0.95f, flow = 0.65f, spacing = 0.05f, hardness = 0.50f,
            scatter = 0.15f, rotationJitter = 0.30f, grain = 0.75f, streamline = 0.25f,
            taper = 0.40f, pressureSize = 0.50f, pressureOpacity = 0.55f
        ),
        brush(
            "flat-acrylic", "Flat Acrylic", PAINTING, BrushTextureKind.FLAT,
            size = 56f, opacity = 1.0f, flow = 0.80f, spacing = 0.06f, hardness = 0.70f,
            rotationJitter = 0.10f, grain = 0.55f, streamline = 0.30f,
            taper = 0.25f, pressureSize = 0.40f, pressureOpacity = 0.45f
        ),
        brush(
            "watercolor-wash", "Watercolor Wash", PAINTING, BrushTextureKind.WATERCOLOR,
            size = 64f, opacity = 0.55f, flow = 0.35f, spacing = 0.08f, hardness = 0.15f,
            scatter = 0.25f, rotationJitter = 0.70f, grain = 0.80f, wetEdge = 0.70f,
            streamline = 0.20f, taper = 0.30f, pressureSize = 0.35f, pressureOpacity = 0.60f
        ),
        brush(
            "gouache", "Gouache", PAINTING, BrushTextureKind.GOUACHE,
            size = 48f, opacity = 1.0f, flow = 0.85f, spacing = 0.05f, hardness = 0.60f,
            scatter = 0.10f, rotationJitter = 0.20f, grain = 0.50f, streamline = 0.25f,
            taper = 0.35f, pressureSize = 0.45f, pressureOpacity = 0.50f
        ),
        brush(
            "dry-bristle", "Dry Bristle", PAINTING, BrushTextureKind.BRISTLE,
            size = 52f, opacity = 0.80f, flow = 0.55f, spacing = 0.14f, hardness = 0.40f,
            scatter = 0.30f, rotationJitter = 0.50f, grain = 0.90f, streamline = 0.15f,
            taper = 0.30f, pressureSize = 0.40f, pressureOpacity = 0.65f
        ),

        // ---- Calligraphy ------------------------------------------------------
        brush(
            "monoline", "Monoline", CALLIGRAPHY, BrushTextureKind.INK,
            size = 16f, opacity = 1.0f, flow = 1.0f, spacing = 0.02f, hardness = 0.95f,
            grain = 0.03f, streamline = 1.0f, taper = 1.0f,
            pressureSize = 0.05f, pressureOpacity = 0.05f
        ),
        brush(
            "brush-pen", "Brush Pen", CALLIGRAPHY, BrushTextureKind.INK,
            size = 30f, opacity = 1.0f, flow = 0.95f, spacing = 0.03f, hardness = 0.80f,
            grain = 0.05f, streamline = 0.60f, taper = 0.95f,
            pressureSize = 0.85f, pressureOpacity = 0.30f
        ),
        brush(
            "chisel-marker", "Chisel Marker", CALLIGRAPHY, BrushTextureKind.MARKER,
            size = 34f, opacity = 0.80f, flow = 0.70f, spacing = 0.04f, hardness = 0.75f,
            angle = 35f, rotationJitter = 0.05f, grain = 0.20f, streamline = 0.50f,
            taper = 0.35f, pressureSize = 0.30f, pressureOpacity = 0.30f
        ),
        brush(
            "script", "Script", CALLIGRAPHY, BrushTextureKind.SCRIPT,
            size = 24f, opacity = 1.0f, flow = 0.95f, spacing = 0.03f, hardness = 0.60f,
            grain = 0.10f, streamline = 0.55f, taper = 1.0f,
            pressureSize = 0.80f, pressureOpacity = 0.35f
        ),

        // ---- Airbrushing ------------------------------------------------------
        brush(
            "soft-airbrush", "Soft Airbrush", AIRBRUSHING, BrushTextureKind.AIRBRUSH,
            size = 96f, opacity = 0.55f, flow = 0.20f, spacing = 0.04f, hardness = 0.10f,
            grain = 0.05f, streamline = 0.30f, taper = 0.20f,
            pressureSize = 0.30f, pressureOpacity = 0.60f
        ),
        brush(
            "medium-nozzle", "Medium Nozzle", AIRBRUSHING, BrushTextureKind.NOZZLE,
            size = 70f, opacity = 0.75f, flow = 0.35f, spacing = 0.04f, hardness = 0.35f,
            grain = 0.10f, streamline = 0.30f, taper = 0.20f,
            pressureSize = 0.30f, pressureOpacity = 0.55f
        ),
        brush(
            "hard-airbrush", "Hard Airbrush", AIRBRUSHING, BrushTextureKind.HARD_AIR,
            size = 54f, opacity = 0.90f, flow = 0.50f, spacing = 0.04f, hardness = 0.65f,
            grain = 0.15f, streamline = 0.30f, taper = 0.25f,
            pressureSize = 0.35f, pressureOpacity = 0.50f
        ),
        brush(
            "noise-spray", "Noise Spray", AIRBRUSHING, BrushTextureKind.SPRAY,
            size = 78f, opacity = 0.65f, flow = 0.45f, spacing = 0.10f, hardness = 0.25f,
            scatter = 0.60f, rotationJitter = 1.0f, grain = 0.90f, streamline = 0.15f,
            taper = 0.25f, pressureSize = 0.35f, pressureOpacity = 0.65f
        ),

        // ---- Luminance & FX ---------------------------------------------------
        brush(
            "light-pen", "Light Pen", LUMINANCE, BrushTextureKind.GLOW,
            size = 40f, opacity = 0.90f, flow = 0.70f, spacing = 0.03f, hardness = 0.50f,
            grain = 0.05f, streamline = 0.50f, taper = 0.70f,
            pressureSize = 0.45f, pressureOpacity = 0.40f
        ),
        brush(
            "glimmer-bokeh", "Glimmer / Bokeh", LUMINANCE, BrushTextureKind.BOKEH,
            size = 60f, opacity = 0.70f, flow = 0.45f, spacing = 0.22f, hardness = 0.30f,
            scatter = 0.55f, rotationJitter = 1.0f, grain = 0.80f, streamline = 0.10f,
            taper = 0.20f, pressureSize = 0.40f, pressureOpacity = 0.70f
        ),
        brush(
            "soft-smoke", "Soft Smoke / Cloud", LUMINANCE, BrushTextureKind.SMOKE,
            size = 110f, opacity = 0.45f, flow = 0.25f, spacing = 0.12f, hardness = 0.10f,
            scatter = 0.50f, rotationJitter = 1.0f, grain = 0.60f, streamline = 0.10f,
            taper = 0.20f, pressureSize = 0.35f, pressureOpacity = 0.70f
        ),
        // ---- Manga & Screentones ----------------------------------------------
        brush(
            "g-pen", "G-Pen (Manga Inker)", MANGA, BrushTextureKind.INK,
            size = 14f, opacity = 1f, flow = 1f, spacing = 0.04f, hardness = 0.95f,
            grain = 0.05f, streamline = 0.75f, taper = 0.55f,
            pressureSize = 0.60f, pressureOpacity = 0.30f
        ),
        brush(
            "maru-pen", "Maru-Pen (Fine Detail)", MANGA, BrushTextureKind.INK,
            size = 6f, opacity = 1f, flow = 1f, spacing = 0.03f, hardness = 1f,
            grain = 0.02f, streamline = 0.50f, taper = 0.70f,
            pressureSize = 0.55f, pressureOpacity = 0.30f
        ),
        brush(
            "screentone-20", "Screentone 20% (Light Dots)", MANGA, BrushTextureKind.CUSTOM,
            size = 90f, opacity = 1f, flow = 0.85f, spacing = 0.14f, hardness = 1f,
            grain = 0f, streamline = 0.30f, taper = 0.05f,
            pressureSize = 0.10f, pressureOpacity = 0.10f
        ),
        brush(
            "screentone-50", "Screentone 50% (Shadow Dots)", MANGA, BrushTextureKind.CUSTOM,
            size = 90f, opacity = 1f, flow = 0.85f, spacing = 0.14f, hardness = 1f,
            grain = 0f, streamline = 0.30f, taper = 0.05f,
            pressureSize = 0.10f, pressureOpacity = 0.10f
        ),
        brush(
            "crosshatch-tone", "Crosshatch & Gradient Tone", MANGA, BrushTextureKind.CUSTOM,
            size = 100f, opacity = 1f, flow = 0.85f, spacing = 0.16f, hardness = 1f,
            grain = 0f, streamline = 0.25f, taper = 0.05f,
            pressureSize = 0.10f, pressureOpacity = 0.10f
        )
    ) + specialtyPresets() + specialtyPresets2() + classicPresets() + organicPresets()

    // ---- 5 specialty categories: 30 new brushes (total 65+) ---------------------
    private fun specialtyPresets(): List<BrushPreset> = listOf(
        // Textures (artistic surfaces) -------------------------------------------
        brush(
            "tarraleah", "Tarraleah", TEXTURES, BrushTextureKind.WATERCOLOR,
            size = 70f, opacity = 0.85f, flow = 0.55f, spacing = 0.06f, hardness = 0.25f,
            scatter = 0.25f, rotationJitter = 1.0f, grain = 0.85f, wetEdge = 0.6f,
            streamline = 0.30f, taper = 0.15f, pressureSize = 0.45f, pressureOpacity = 0.55f
        ),
        brush(
            "grunge-wall", "Grunge Wall", TEXTURES, BrushTextureKind.CHARCOAL,
            size = 64f, opacity = 0.90f, flow = 0.50f, spacing = 0.07f, hardness = 0.30f,
            scatter = 0.35f, rotationJitter = 1.0f, grain = 0.95f,
            streamline = 0.15f, taper = 0.10f, pressureSize = 0.40f, pressureOpacity = 0.60f
        ),
        brush(
            "old-paper", "Old Paper / Parchment", TEXTURES, BrushTextureKind.PASTEL,
            size = 60f, opacity = 0.80f, flow = 0.45f, spacing = 0.06f, hardness = 0.20f,
            scatter = 0.20f, rotationJitter = 0.8f, grain = 0.90f,
            streamline = 0.20f, taper = 0.10f, pressureSize = 0.35f, pressureOpacity = 0.55f
        ),
        brush(
            "crosshatch-ink", "Crosshatch Ink", TEXTURES, BrushTextureKind.DRY_INK,
            size = 22f, opacity = 0.95f, flow = 0.75f, spacing = 0.05f, hardness = 0.80f,
            angle = 0.5f, grain = 0.55f, streamline = 0.25f, taper = 0.30f,
            pressureSize = 0.40f, pressureOpacity = 0.50f
        ),
        brush(
            "dotted-stipple", "Dotted Stipple", TEXTURES, BrushTextureKind.SPRAY,
            size = 40f, opacity = 0.90f, flow = 0.60f, spacing = 0.10f, hardness = 0.60f,
            scatter = 0.65f, rotationJitter = 1.0f, grain = 0.30f,
            streamline = 0.10f, taper = 0.05f, pressureSize = 0.30f, pressureOpacity = 0.70f
        ),
        brush(
            "woodgrain", "Woodgrain", TEXTURES, BrushTextureKind.BRISTLE,
            size = 56f, opacity = 0.85f, flow = 0.50f, spacing = 0.05f, hardness = 0.40f,
            grain = 0.80f, streamline = 0.35f, taper = 0.10f,
            pressureSize = 0.35f, pressureOpacity = 0.50f
        ),
        brush(
            "noise-sand", "Noise Sand", TEXTURES, BrushTextureKind.CHARCOAL,
            size = 46f, opacity = 0.85f, flow = 0.55f, spacing = 0.05f, hardness = 0.50f,
            scatter = 0.30f, rotationJitter = 1.0f, grain = 1.0f,
            streamline = 0.10f, taper = 0.05f, pressureSize = 0.30f, pressureOpacity = 0.60f
        ),
        // Organics & Foliage -----------------------------------------------------
        brush(
            "fern-leaf", "Fern Leaf", ORGANICS, BrushTextureKind.CHISEL,
            size = 80f, opacity = 0.95f, flow = 0.70f, spacing = 0.12f, hardness = 0.70f,
            scatter = 0.15f, rotationJitter = 0.5f, grain = 0.35f,
            streamline = 0.40f, taper = 0.20f, pressureSize = 0.40f, pressureOpacity = 0.40f
        ),
        brush(
            "grass-blades", "Grass Blades", ORGANICS, BrushTextureKind.BRISTLE,
            size = 52f, opacity = 0.95f, flow = 0.70f, spacing = 0.14f, hardness = 0.65f,
            scatter = 0.50f, rotationJitter = 1.0f, grain = 0.30f,
            streamline = 0.20f, taper = 0.30f, pressureSize = 0.45f, pressureOpacity = 0.45f
        ),
        brush(
            "tree-foliage", "Tree Foliage / Canopy", ORGANICS, BrushTextureKind.BOKEH,
            size = 96f, opacity = 0.90f, flow = 0.60f, spacing = 0.18f, hardness = 0.55f,
            scatter = 0.60f, rotationJitter = 1.0f, grain = 0.40f,
            streamline = 0.15f, taper = 0.10f, pressureSize = 0.40f, pressureOpacity = 0.55f
        ),
        brush(
            "pine-needles", "Pine Needles", ORGANICS, BrushTextureKind.DRY_INK,
            size = 58f, opacity = 0.95f, flow = 0.70f, spacing = 0.10f, hardness = 0.70f,
            scatter = 0.30f, rotationJitter = 1.0f, grain = 0.45f,
            streamline = 0.25f, taper = 0.25f, pressureSize = 0.40f, pressureOpacity = 0.45f
        ),
        brush(
            "snowflakes-dust", "Snowflakes / Dust", ORGANICS, BrushTextureKind.SPRAY,
            size = 44f, opacity = 0.90f, flow = 0.65f, spacing = 0.14f, hardness = 0.75f,
            scatter = 0.80f, rotationJitter = 1.0f, grain = 0.20f,
            streamline = 0.05f, taper = 0.05f, pressureSize = 0.50f, pressureOpacity = 0.50f
        ),
        brush(
            "rain-streaks", "Rain Streaks", ORGANICS, BrushTextureKind.AIRBRUSH,
            size = 34f, opacity = 0.70f, flow = 0.45f, spacing = 0.06f, hardness = 0.35f,
            angle = 1.2f, grain = 0.25f, streamline = 0.55f, taper = 0.35f,
            pressureSize = 0.30f, pressureOpacity = 0.45f
        ),
        brush(
            "flower-petals", "Flower Petals", ORGANICS, BrushTextureKind.WATERCOLOR,
            size = 72f, opacity = 0.90f, flow = 0.60f, spacing = 0.16f, hardness = 0.50f,
            scatter = 0.55f, rotationJitter = 1.0f, grain = 0.30f, wetEdge = 0.30f,
            streamline = 0.15f, taper = 0.15f, pressureSize = 0.45f, pressureOpacity = 0.50f
        ),
        // Spraypaints ------------------------------------------------------------
        brush(
            "medium-nozzle-spray", "Medium Nozzle Spray", SPRAYPAINTS, BrushTextureKind.NOZZLE,
            size = 44f, opacity = 0.90f, flow = 0.70f, spacing = 0.05f, hardness = 0.55f,
            scatter = 0.45f, grain = 0.35f, streamline = 0.20f, taper = 0.05f,
            pressureSize = 0.30f, pressureOpacity = 0.60f
        ),
        brush(
            "fat-nozzle-drip", "Fat Nozzle Drip", SPRAYPAINTS, BrushTextureKind.NOZZLE,
            size = 80f, opacity = 1.0f, flow = 0.85f, spacing = 0.05f, hardness = 0.75f,
            scatter = 0.25f, grain = 0.20f, streamline = 0.35f, taper = 0.10f,
            pressureSize = 0.25f, pressureOpacity = 0.50f
        ),
        brush(
            "flicks-splatters", "Flicks & Splatters", SPRAYPAINTS, BrushTextureKind.SPRAY,
            size = 52f, opacity = 1.0f, flow = 0.80f, spacing = 0.22f, hardness = 0.80f,
            scatter = 0.90f, rotationJitter = 1.0f, grain = 0.20f,
            streamline = 0.05f, taper = 0.05f, pressureSize = 0.50f, pressureOpacity = 0.60f
        ),
        brush(
            "fine-mist", "Fine Mist", SPRAYPAINTS, BrushTextureKind.HARD_AIR,
            size = 60f, opacity = 0.55f, flow = 0.30f, spacing = 0.04f, hardness = 0.15f,
            grain = 0.45f, streamline = 0.20f, taper = 0.05f,
            pressureSize = 0.25f, pressureOpacity = 0.60f
        ),
        brush(
            "spatter-scatter", "Spatter Scatter", SPRAYPAINTS, BrushTextureKind.SPRAY,
            size = 70f, opacity = 0.95f, flow = 0.70f, spacing = 0.26f, hardness = 0.70f,
            scatter = 1.0f, rotationJitter = 1.0f, grain = 0.25f,
            streamline = 0.05f, taper = 0.05f, pressureSize = 0.50f, pressureOpacity = 0.60f
        ),
        // Retro & Comic ----------------------------------------------------------
        brush(
            "comic-halftone", "60s Comic Halftone", RETRO, BrushTextureKind.NOZZLE,
            size = 64f, opacity = 1.0f, flow = 0.85f, spacing = 0.14f, hardness = 0.90f,
            grain = 0.10f, streamline = 0.20f, taper = 0.05f,
            pressureSize = 0.20f, pressureOpacity = 0.40f
        ),
        brush(
            "newsprint-wash", "Newsprint Wash", RETRO, BrushTextureKind.PASTEL,
            size = 58f, opacity = 0.80f, flow = 0.45f, spacing = 0.07f, hardness = 0.30f,
            scatter = 0.25f, rotationJitter = 0.8f, grain = 0.85f,
            streamline = 0.25f, taper = 0.10f, pressureSize = 0.35f, pressureOpacity = 0.55f
        ),
        brush(
            "vhs-scanlines", "VHS Scanlines", RETRO, BrushTextureKind.FLAT,
            size = 40f, opacity = 0.85f, flow = 0.60f, spacing = 0.05f, hardness = 0.70f,
            angle = 0f, grain = 0.40f, streamline = 0.30f, taper = 0.05f,
            pressureSize = 0.30f, pressureOpacity = 0.50f
        ),
        brush(
            "distressed-stamp", "Distressed Stamp", RETRO, BrushTextureKind.DRY_INK,
            size = 68f, opacity = 0.90f, flow = 0.60f, spacing = 0.09f, hardness = 0.60f,
            scatter = 0.30f, rotationJitter = 0.6f, grain = 0.80f,
            streamline = 0.25f, taper = 0.10f, pressureSize = 0.35f, pressureOpacity = 0.55f
        ),
        brush(
            "chalkboard-dust", "Chalkboard Dust", RETRO, BrushTextureKind.PASTEL,
            size = 46f, opacity = 0.85f, flow = 0.50f, spacing = 0.06f, hardness = 0.45f,
            scatter = 0.35f, rotationJitter = 1.0f, grain = 0.90f,
            streamline = 0.15f, taper = 0.10f, pressureSize = 0.35f, pressureOpacity = 0.60f
        ),
        // Water & Elements -------------------------------------------------------
        brush(
            "ocean-ripples", "Ocean Ripples", WATER, BrushTextureKind.WATERCOLOR,
            size = 72f, opacity = 0.80f, flow = 0.50f, spacing = 0.07f, hardness = 0.30f,
            grain = 0.55f, wetEdge = 0.45f, streamline = 0.40f, taper = 0.10f,
            pressureSize = 0.40f, pressureOpacity = 0.50f
        ),
        brush(
            "billowing-clouds", "Billowing Clouds", WATER, BrushTextureKind.SMOKE,
            size = 120f, opacity = 0.60f, flow = 0.35f, spacing = 0.14f, hardness = 0.12f,
            scatter = 0.55f, rotationJitter = 1.0f, grain = 0.45f,
            streamline = 0.15f, taper = 0.10f, pressureSize = 0.35f, pressureOpacity = 0.65f
        ),
        brush(
            "flame-ember", "Flame / Ember", WATER, BrushTextureKind.GLOW,
            size = 60f, opacity = 0.85f, flow = 0.55f, spacing = 0.08f, hardness = 0.30f,
            scatter = 0.35f, rotationJitter = 1.0f, grain = 0.35f,
            streamline = 0.30f, taper = 0.35f, pressureSize = 0.45f, pressureOpacity = 0.60f
        ),
        brush(
            "lightning-crackle", "Lightning / Crackle", WATER, BrushTextureKind.GLOW,
            size = 30f, opacity = 0.95f, flow = 0.70f, spacing = 0.10f, hardness = 0.85f,
            scatter = 0.45f, rotationJitter = 1.0f, grain = 0.20f,
            streamline = 0.20f, taper = 0.30f, pressureSize = 0.35f, pressureOpacity = 0.50f
        ),
        brush(
            "starfield-galaxy", "Starfield / Galaxy", WATER, BrushTextureKind.BOKEH,
            size = 74f, opacity = 0.90f, flow = 0.60f, spacing = 0.20f, hardness = 0.60f,
            scatter = 0.95f, rotationJitter = 1.0f, grain = 0.20f,
            streamline = 0.05f, taper = 0.05f, pressureSize = 0.50f, pressureOpacity = 0.60f
        ),
        brush(
            "bubbles", "Bubbles", WATER, BrushTextureKind.BOKEH,
            size = 66f, opacity = 0.70f, flow = 0.55f, spacing = 0.22f, hardness = 0.45f,
            scatter = 0.70f, rotationJitter = 1.0f, grain = 0.30f,
            streamline = 0.10f, taper = 0.05f, pressureSize = 0.55f, pressureOpacity = 0.50f
        )
    )

    // ---- 4 more specialty categories: 21 new brushes ----------------------------
    private fun specialtyPresets2(): List<BrushPreset> = listOf(
        // Industrial & Tech ------------------------------------------------------
        brush(
            "concrete-block", "Concrete Block", INDUSTRIAL, BrushTextureKind.CHARCOAL,
            size = 68f, opacity = 0.90f, flow = 0.55f, spacing = 0.07f, hardness = 0.35f,
            scatter = 0.30f, rotationJitter = 1.0f, grain = 0.95f,
            streamline = 0.15f, taper = 0.08f, pressureSize = 0.35f, pressureOpacity = 0.55f
        ),
        brush(
            "brushed-metal", "Brushed Metal", INDUSTRIAL, BrushTextureKind.BRISTLE,
            size = 50f, opacity = 0.90f, flow = 0.60f, spacing = 0.05f, hardness = 0.55f,
            grain = 0.60f, streamline = 0.35f, taper = 0.10f,
            pressureSize = 0.30f, pressureOpacity = 0.50f
        ),
        brush(
            "hexagon-tech", "Hexagon Tech Grid", INDUSTRIAL, BrushTextureKind.FLAT,
            size = 72f, opacity = 0.95f, flow = 0.70f, spacing = 0.16f, hardness = 0.85f,
            grain = 0.20f, streamline = 0.25f, taper = 0.05f,
            pressureSize = 0.20f, pressureOpacity = 0.40f
        ),
        brush(
            "blueprint-line", "Blueprint Line", INDUSTRIAL, BrushTextureKind.INK,
            size = 10f, opacity = 1f, flow = 1f, spacing = 0.04f, hardness = 1f,
            grain = 0f, streamline = 0.70f, taper = 0f,
            pressureSize = 0f, pressureOpacity = 0f
        ),
        brush(
            "rusted-iron", "Rusted Iron", INDUSTRIAL, BrushTextureKind.CHARCOAL,
            size = 64f, opacity = 0.95f, flow = 0.60f, spacing = 0.06f, hardness = 0.40f,
            scatter = 0.35f, rotationJitter = 1.0f, grain = 1.0f,
            streamline = 0.15f, taper = 0.10f, pressureSize = 0.35f, pressureOpacity = 0.60f
        ),
        brush(
            "carbon-fiber", "Carbon Fiber", INDUSTRIAL, BrushTextureKind.FLAT,
            size = 60f, opacity = 0.95f, flow = 0.70f, spacing = 0.12f, hardness = 0.80f,
            angle = 0.6f, grain = 0.35f, streamline = 0.25f, taper = 0.05f,
            pressureSize = 0.20f, pressureOpacity = 0.40f
        ),
        // Vintage & Woodcut ------------------------------------------------------
        brush(
            "linocut-print", "Linocut Print", VINTAGE, BrushTextureKind.DRY_INK,
            size = 46f, opacity = 1f, flow = 0.80f, spacing = 0.05f, hardness = 0.85f,
            grain = 0.65f, streamline = 0.30f, taper = 0.15f,
            pressureSize = 0.35f, pressureOpacity = 0.45f
        ),
        brush(
            "woodblock-grain", "Woodblock Grain", VINTAGE, BrushTextureKind.BRISTLE,
            size = 58f, opacity = 0.90f, flow = 0.55f, spacing = 0.06f, hardness = 0.45f,
            grain = 0.85f, streamline = 0.35f, taper = 0.10f,
            pressureSize = 0.35f, pressureOpacity = 0.50f
        ),
        brush(
            "letterpress-ink", "Letterpress Ink", VINTAGE, BrushTextureKind.MARKER,
            size = 40f, opacity = 0.95f, flow = 0.70f, spacing = 0.05f, hardness = 0.80f,
            grain = 0.55f, streamline = 0.30f, taper = 0.10f,
            pressureSize = 0.30f, pressureOpacity = 0.45f
        ),
        brush(
            "engraving-hatch", "Engraving Hatch", VINTAGE, BrushTextureKind.DRY_INK,
            size = 26f, opacity = 0.95f, flow = 0.75f, spacing = 0.04f, hardness = 0.85f,
            angle = 0.4f, grain = 0.50f, streamline = 0.35f, taper = 0.20f,
            pressureSize = 0.30f, pressureOpacity = 0.45f
        ),
        brush(
            "distressed-roller", "Distressed Roller", VINTAGE, BrushTextureKind.PASTEL,
            size = 62f, opacity = 0.85f, flow = 0.50f, spacing = 0.07f, hardness = 0.45f,
            scatter = 0.30f, rotationJitter = 0.9f, grain = 0.90f,
            streamline = 0.20f, taper = 0.08f, pressureSize = 0.30f, pressureOpacity = 0.55f
        ),
        // Abstract & FX ----------------------------------------------------------
        brush(
            "prism-ribbon", "Prism Ribbon", ABSTRACT, BrushTextureKind.GLOW,
            size = 44f, opacity = 0.85f, flow = 0.55f, spacing = 0.05f, hardness = 0.35f,
            grain = 0.25f, streamline = 0.45f, taper = 0.25f,
            pressureSize = 0.40f, pressureOpacity = 0.55f
        ),
        brush(
            "glitch-blocks", "Glitch Blocks", ABSTRACT, BrushTextureKind.FLAT,
            size = 54f, opacity = 0.95f, flow = 0.75f, spacing = 0.18f, hardness = 0.95f,
            scatter = 0.85f, rotationJitter = 1.0f, grain = 0.20f,
            streamline = 0.05f, taper = 0.05f, pressureSize = 0.30f, pressureOpacity = 0.50f
        ),
        brush(
            "ink-bloom", "Ink Bloom", ABSTRACT, BrushTextureKind.WATERCOLOR,
            size = 84f, opacity = 0.85f, flow = 0.50f, spacing = 0.09f, hardness = 0.20f,
            scatter = 0.30f, rotationJitter = 1.0f, grain = 0.45f, wetEdge = 0.80f,
            streamline = 0.20f, taper = 0.10f, pressureSize = 0.40f, pressureOpacity = 0.55f
        ),
        brush(
            "crystal-shards", "Crystal Shards", ABSTRACT, BrushTextureKind.CHISEL,
            size = 62f, opacity = 0.95f, flow = 0.70f, spacing = 0.16f, hardness = 0.90f,
            scatter = 0.70f, rotationJitter = 1.0f, grain = 0.15f,
            streamline = 0.10f, taper = 0.05f, pressureSize = 0.40f, pressureOpacity = 0.50f
        ),
        brush(
            "stitch-chain", "Stitch / Chain", ABSTRACT, BrushTextureKind.DRY_INK,
            size = 30f, opacity = 1f, flow = 0.80f, spacing = 0.22f, hardness = 0.90f,
            grain = 0.25f, streamline = 0.50f, taper = 0.05f,
            pressureSize = 0.20f, pressureOpacity = 0.30f
        ),
        // Portrait, Hair & Fur ---------------------------------------------------
        brush(
            "skin-pores", "Skin Pores", PORTRAIT, BrushTextureKind.PASTEL,
            size = 40f, opacity = 0.55f, flow = 0.30f, spacing = 0.05f, hardness = 0.20f,
            scatter = 0.25f, rotationJitter = 1.0f, grain = 0.70f,
            streamline = 0.20f, taper = 0.05f, pressureSize = 0.25f, pressureOpacity = 0.45f
        ),
        brush(
            "fine-hair-strands", "Fine Hair Strands", PORTRAIT, BrushTextureKind.BRISTLE,
            size = 34f, opacity = 0.95f, flow = 0.70f, spacing = 0.05f, hardness = 0.75f,
            grain = 0.30f, streamline = 0.55f, taper = 0.55f,
            pressureSize = 0.45f, pressureOpacity = 0.40f
        ),
        brush(
            "fluffy-fur", "Fluffy Fur", PORTRAIT, BrushTextureKind.BOKEH,
            size = 76f, opacity = 0.90f, flow = 0.60f, spacing = 0.14f, hardness = 0.45f,
            scatter = 0.65f, rotationJitter = 1.0f, grain = 0.45f,
            streamline = 0.15f, taper = 0.20f, pressureSize = 0.45f, pressureOpacity = 0.55f
        ),
        brush(
            "feather-plume", "Feather Plume", PORTRAIT, BrushTextureKind.CHISEL,
            size = 70f, opacity = 0.90f, flow = 0.60f, spacing = 0.12f, hardness = 0.55f,
            scatter = 0.30f, rotationJitter = 0.7f, grain = 0.35f,
            streamline = 0.35f, taper = 0.30f, pressureSize = 0.40f, pressureOpacity = 0.50f
        ),
        brush(
            "dragon-scales", "Dragon / Fish Scales", PORTRAIT, BrushTextureKind.CHISEL,
            size = 64f, opacity = 0.95f, flow = 0.70f, spacing = 0.18f, hardness = 0.85f,
            scatter = 0.20f, rotationJitter = 0.5f, grain = 0.30f,
            streamline = 0.30f, taper = 0.05f, pressureSize = 0.30f, pressureOpacity = 0.45f
        )
    )

    // ---- Classic Procreate-inspired medium categories (39 presets) --------------
    private fun classicPresets(): List<BrushPreset> = listOf(
        // Pencils ---------------------------------------------------------------
        brush("cl-6b", "6B Pencil", PENCILS, BrushTextureKind.PENCIL,
            size = 22f, opacity = 0.90f, flow = 0.35f, spacing = 0.05f, hardness = 0.35f,
            scatter = 0.25f, rotationJitter = 0.3f, grain = 0.90f, streamline = 0.10f,
            taper = 0.60f, pressureSize = 0.55f, pressureOpacity = 0.85f),
        brush("cl-hb", "HB Pencil", PENCILS, BrushTextureKind.PENCIL,
            size = 14f, opacity = 0.80f, flow = 0.30f, spacing = 0.05f, hardness = 0.55f,
            scatter = 0.15f, rotationJitter = 0.3f, grain = 0.75f, streamline = 0.15f,
            taper = 0.70f, pressureSize = 0.55f, pressureOpacity = 0.80f),
        brush("cl-peppermint", "Peppermint", PENCILS, BrushTextureKind.PENCIL,
            size = 18f, opacity = 0.85f, flow = 0.40f, spacing = 0.06f, hardness = 0.45f,
            scatter = 0.20f, rotationJitter = 0.5f, grain = 0.70f, streamline = 0.20f,
            taper = 0.55f, pressureSize = 0.50f, pressureOpacity = 0.75f),
        brush("cl-bruny", "Bruny", PENCILS, BrushTextureKind.CHARCOAL,
            size = 26f, opacity = 0.85f, flow = 0.35f, spacing = 0.06f, hardness = 0.30f,
            scatter = 0.30f, rotationJitter = 0.6f, grain = 0.90f, streamline = 0.10f,
            taper = 0.50f, pressureSize = 0.50f, pressureOpacity = 0.80f),
        brush("cl-derwent", "Derwent", PENCILS, BrushTextureKind.PENCIL,
            size = 20f, opacity = 0.85f, flow = 0.32f, spacing = 0.05f, hardness = 0.50f,
            scatter = 0.18f, rotationJitter = 0.3f, grain = 0.80f, streamline = 0.18f,
            taper = 0.65f, pressureSize = 0.50f, pressureOpacity = 0.80f),
        // Pens ------------------------------------------------------------------
        brush("cl-technical", "Technical Pen", PENS, BrushTextureKind.INK,
            size = 10f, opacity = 1f, flow = 1f, spacing = 0.04f, hardness = 1f,
            grain = 0.02f, streamline = 0.60f, taper = 0.10f,
            pressureSize = 0.25f, pressureOpacity = 0.20f),
        brush("cl-studio-pen", "Studio Pen", PENS, BrushTextureKind.INK,
            size = 12f, opacity = 1f, flow = 1f, spacing = 0.04f, hardness = 0.95f,
            grain = 0.04f, streamline = 0.45f, taper = 0.45f,
            pressureSize = 0.50f, pressureOpacity = 0.30f),
        brush("cl-fine-liner", "Fine Liner", PENS, BrushTextureKind.INK,
            size = 6f, opacity = 1f, flow = 1f, spacing = 0.03f, hardness = 1f,
            grain = 0.02f, streamline = 0.55f, taper = 0.30f,
            pressureSize = 0.30f, pressureOpacity = 0.20f),
        brush("cl-jaegar", "Jaegar", PENS, BrushTextureKind.INK,
            size = 16f, opacity = 1f, flow = 1f, spacing = 0.05f, hardness = 0.90f,
            grain = 0.05f, streamline = 0.40f, taper = 0.55f,
            pressureSize = 0.60f, pressureOpacity = 0.35f),
        brush("cl-monoline", "Monoline", PENS, BrushTextureKind.INK,
            size = 10f, opacity = 1f, flow = 1f, spacing = 0.04f, hardness = 1f,
            grain = 0f, streamline = 0.50f, taper = 0f,
            pressureSize = 0f, pressureOpacity = 0f),
        // Inks ------------------------------------------------------------------
        brush("cl-syrup", "Syrup", INKS, BrushTextureKind.INK,
            size = 14f, opacity = 1f, flow = 1f, spacing = 0.04f, hardness = 0.95f,
            grain = 0.05f, streamline = 0.50f, taper = 0.70f,
            pressureSize = 0.70f, pressureOpacity = 0.30f),
        brush("cl-dry-ink", "Dry Ink", INKS, BrushTextureKind.DRY_INK,
            size = 18f, opacity = 0.95f, flow = 0.70f, spacing = 0.05f, hardness = 0.70f,
            grain = 0.65f, streamline = 0.25f, taper = 0.40f,
            pressureSize = 0.45f, pressureOpacity = 0.55f),
        brush("cl-g-pen", "G-Pen", INKS, BrushTextureKind.INK,
            size = 12f, opacity = 1f, flow = 1f, spacing = 0.04f, hardness = 0.95f,
            grain = 0.04f, streamline = 0.75f, taper = 0.55f,
            pressureSize = 0.60f, pressureOpacity = 0.30f),
        brush("cl-maru-pen", "Maru-Pen", INKS, BrushTextureKind.INK,
            size = 8f, opacity = 1f, flow = 1f, spacing = 0.03f, hardness = 1f,
            grain = 0.02f, streamline = 0.55f, taper = 0.65f,
            pressureSize = 0.55f, pressureOpacity = 0.30f),
        brush("cl-tinderbox", "Tinderbox", INKS, BrushTextureKind.DRY_INK,
            size = 22f, opacity = 0.95f, flow = 0.65f, spacing = 0.06f, hardness = 0.65f,
            grain = 0.75f, streamline = 0.30f, taper = 0.50f,
            pressureSize = 0.50f, pressureOpacity = 0.55f),
        // Markers ---------------------------------------------------------------
        brush("cl-chisel-marker", "Chisel Marker", MARKERS, BrushTextureKind.CHISEL,
            size = 30f, opacity = 0.95f, flow = 0.85f, spacing = 0.05f, hardness = 0.85f,
            angle = 0.5f, grain = 0.15f, streamline = 0.35f, taper = 0.05f,
            pressureSize = 0.15f, pressureOpacity = 0.25f),
        brush("cl-copic", "Copic Broad", MARKERS, BrushTextureKind.MARKER,
            size = 36f, opacity = 0.90f, flow = 0.80f, spacing = 0.05f, hardness = 0.80f,
            grain = 0.20f, streamline = 0.30f, taper = 0.10f,
            pressureSize = 0.25f, pressureOpacity = 0.35f),
        brush("cl-felt-tip", "Felt Tip", MARKERS, BrushTextureKind.MARKER,
            size = 22f, opacity = 0.95f, flow = 0.85f, spacing = 0.04f, hardness = 0.90f,
            grain = 0.10f, streamline = 0.35f, taper = 0.15f,
            pressureSize = 0.30f, pressureOpacity = 0.30f),
        // Pastels ---------------------------------------------------------------
        brush("cl-soft-pastel", "Soft Pastel", PASTELS, BrushTextureKind.PASTEL,
            size = 34f, opacity = 0.90f, flow = 0.45f, spacing = 0.06f, hardness = 0.30f,
            scatter = 0.35f, rotationJitter = 0.8f, grain = 0.90f, streamline = 0.15f,
            taper = 0.20f, pressureSize = 0.45f, pressureOpacity = 0.70f),
        brush("cl-oil-pastel", "Oil Pastel", PASTELS, BrushTextureKind.PASTEL,
            size = 40f, opacity = 0.95f, flow = 0.55f, spacing = 0.06f, hardness = 0.45f,
            scatter = 0.25f, rotationJitter = 0.6f, grain = 0.80f, streamline = 0.20f,
            taper = 0.15f, pressureSize = 0.45f, pressureOpacity = 0.60f),
        brush("cl-chalk-dust", "Chalk Dust", PASTELS, BrushTextureKind.PASTEL,
            size = 30f, opacity = 0.85f, flow = 0.40f, spacing = 0.05f, hardness = 0.25f,
            scatter = 0.45f, rotationJitter = 1.0f, grain = 0.95f, streamline = 0.10f,
            taper = 0.20f, pressureSize = 0.40f, pressureOpacity = 0.65f),
        // Oils ------------------------------------------------------------------
        brush("cl-round-oil", "Round Oil", OILS, BrushTextureKind.BRISTLE,
            size = 34f, opacity = 0.95f, flow = 0.70f, spacing = 0.05f, hardness = 0.60f,
            grain = 0.55f, streamline = 0.30f, taper = 0.20f,
            pressureSize = 0.50f, pressureOpacity = 0.45f),
        brush("cl-oil-bristle", "Oil Bristle", OILS, BrushTextureKind.BRISTLE,
            size = 46f, opacity = 0.95f, flow = 0.65f, spacing = 0.06f, hardness = 0.50f,
            grain = 0.70f, streamline = 0.25f, taper = 0.15f,
            pressureSize = 0.45f, pressureOpacity = 0.50f),
        brush("cl-impasto", "Impasto Palette", OILS, BrushTextureKind.GOUACHE,
            size = 54f, opacity = 0.98f, flow = 0.75f, spacing = 0.05f, hardness = 0.70f,
            grain = 0.65f, wetEdge = 0.35f, streamline = 0.30f, taper = 0.15f,
            pressureSize = 0.45f, pressureOpacity = 0.45f),
        brush("cl-kombu", "Kombu", OILS, BrushTextureKind.BRISTLE,
            size = 40f, opacity = 0.92f, flow = 0.60f, spacing = 0.06f, hardness = 0.55f,
            grain = 0.60f, streamline = 0.35f, taper = 0.30f,
            pressureSize = 0.50f, pressureOpacity = 0.50f),
        // Gouache ---------------------------------------------------------------
        brush("cl-velvet-gouache", "Velvet Gouache", GOUACHE, BrushTextureKind.GOUACHE,
            size = 44f, opacity = 0.98f, flow = 0.80f, spacing = 0.05f, hardness = 0.75f,
            grain = 0.25f, streamline = 0.35f, taper = 0.20f,
            pressureSize = 0.45f, pressureOpacity = 0.40f),
        brush("cl-dry-gouache", "Dry Gouache", GOUACHE, BrushTextureKind.GOUACHE,
            size = 38f, opacity = 0.95f, flow = 0.65f, spacing = 0.05f, hardness = 0.60f,
            grain = 0.60f, streamline = 0.25f, taper = 0.20f,
            pressureSize = 0.45f, pressureOpacity = 0.50f),
        brush("cl-sanderling", "Sanderling", GOUACHE, BrushTextureKind.GOUACHE,
            size = 36f, opacity = 0.95f, flow = 0.70f, spacing = 0.05f, hardness = 0.65f,
            grain = 0.45f, streamline = 0.30f, taper = 0.25f,
            pressureSize = 0.45f, pressureOpacity = 0.45f),
        // Watercolors -----------------------------------------------------------
        brush("cl-watercolor-wash", "Watercolor Wash", WATERCOLORS, BrushTextureKind.WATERCOLOR,
            size = 60f, opacity = 0.70f, flow = 0.40f, spacing = 0.06f, hardness = 0.20f,
            grain = 0.55f, wetEdge = 0.55f, streamline = 0.35f, taper = 0.15f,
            pressureSize = 0.45f, pressureOpacity = 0.60f),
        brush("cl-wet-bleed", "Wet Bleed", WATERCOLORS, BrushTextureKind.WATERCOLOR,
            size = 54f, opacity = 0.75f, flow = 0.45f, spacing = 0.06f, hardness = 0.25f,
            grain = 0.65f, wetEdge = 0.75f, streamline = 0.25f, taper = 0.15f,
            pressureSize = 0.45f, pressureOpacity = 0.60f),
        brush("cl-scallop", "Scallop", WATERCOLORS, BrushTextureKind.WATERCOLOR,
            size = 48f, opacity = 0.80f, flow = 0.50f, spacing = 0.07f, hardness = 0.30f,
            grain = 0.45f, wetEdge = 0.40f, streamline = 0.40f, taper = 0.25f,
            pressureSize = 0.50f, pressureOpacity = 0.55f),
        brush("cl-mintbush", "Mintbush", WATERCOLORS, BrushTextureKind.WATERCOLOR,
            size = 66f, opacity = 0.65f, flow = 0.35f, spacing = 0.08f, hardness = 0.20f,
            grain = 0.70f, wetEdge = 0.60f, streamline = 0.30f, taper = 0.20f,
            pressureSize = 0.45f, pressureOpacity = 0.60f),
        // Charcoals -------------------------------------------------------------
        brush("cl-willow-charcoal", "Willow Charcoal", CHARCOALS, BrushTextureKind.CHARCOAL,
            size = 34f, opacity = 0.85f, flow = 0.40f, spacing = 0.06f, hardness = 0.25f,
            scatter = 0.35f, rotationJitter = 0.9f, grain = 0.95f, streamline = 0.12f,
            taper = 0.35f, pressureSize = 0.50f, pressureOpacity = 0.70f),
        brush("cl-compressed-charcoal", "Compressed Charcoal", CHARCOALS, BrushTextureKind.CHARCOAL,
            size = 40f, opacity = 0.95f, flow = 0.55f, spacing = 0.06f, hardness = 0.35f,
            scatter = 0.30f, rotationJitter = 0.8f, grain = 0.85f, streamline = 0.15f,
            taper = 0.30f, pressureSize = 0.45f, pressureOpacity = 0.65f),
        brush("cl-trevallyn", "Trevallyn", CHARCOALS, BrushTextureKind.CHARCOAL,
            size = 30f, opacity = 0.90f, flow = 0.45f, spacing = 0.06f, hardness = 0.30f,
            scatter = 0.40f, rotationJitter = 1.0f, grain = 0.90f, streamline = 0.10f,
            taper = 0.40f, pressureSize = 0.50f, pressureOpacity = 0.70f),
        // Lettering -------------------------------------------------------------
        brush("cl-brush-pen", "Brush Pen", LETTERING, BrushTextureKind.INK,
            size = 26f, opacity = 1f, flow = 1f, spacing = 0.04f, hardness = 0.90f,
            grain = 0.08f, streamline = 0.60f, taper = 0.70f,
            pressureSize = 0.70f, pressureOpacity = 0.35f),
        brush("cl-script", "Script", LETTERING, BrushTextureKind.SCRIPT,
            size = 20f, opacity = 1f, flow = 0.95f, spacing = 0.04f, hardness = 0.85f,
            grain = 0.10f, streamline = 0.55f, taper = 0.80f,
            pressureSize = 0.65f, pressureOpacity = 0.40f),
        brush("cl-calligraphy-nib", "Calligraphy Nib", LETTERING, BrushTextureKind.CHISEL,
            size = 28f, opacity = 1f, flow = 0.95f, spacing = 0.04f, hardness = 0.95f,
            angle = 0.6f, grain = 0.05f, streamline = 0.50f, taper = 0.40f,
            pressureSize = 0.55f, pressureOpacity = 0.30f),
        brush("cl-swift", "Swift", LETTERING, BrushTextureKind.MARKER,
            size = 18f, opacity = 1f, flow = 0.95f, spacing = 0.04f, hardness = 0.90f,
            grain = 0.05f, streamline = 0.65f, taper = 0.55f,
            pressureSize = 0.50f, pressureOpacity = 0.35f)
    )

    /** Classic Procreate "Organic" nature brushes. */
    private fun organicPresets(): List<BrushPreset> = listOf(
        brush("org-rainforest", "Rainforest", ORGANICS, BrushTextureKind.BOKEH,
            size = 80f, opacity = 0.92f, flow = 0.60f, spacing = 0.14f, hardness = 0.50f,
            scatter = 0.55f, rotationJitter = 1.0f, grain = 0.40f, streamline = 0.15f,
            taper = 0.15f, pressureSize = 0.45f, pressureOpacity = 0.55f),
        brush("org-snow-gum", "Snow Gum", ORGANICS, BrushTextureKind.CHISEL,
            size = 72f, opacity = 0.92f, flow = 0.62f, spacing = 0.12f, hardness = 0.60f,
            scatter = 0.30f, rotationJitter = 0.7f, grain = 0.35f, streamline = 0.35f,
            taper = 0.25f, pressureSize = 0.40f, pressureOpacity = 0.50f),
        brush("org-mountain-ash", "Mountain Ash", ORGANICS, BrushTextureKind.WATERCOLOR,
            size = 76f, opacity = 0.88f, flow = 0.55f, spacing = 0.13f, hardness = 0.45f,
            scatter = 0.45f, rotationJitter = 1.0f, grain = 0.50f, wetEdge = 0.30f,
            streamline = 0.25f, taper = 0.20f, pressureSize = 0.45f, pressureOpacity = 0.55f),
        brush("org-paper-daisy", "Paper Daisy", ORGANICS, BrushTextureKind.BOKEH,
            size = 64f, opacity = 0.95f, flow = 0.65f, spacing = 0.16f, hardness = 0.65f,
            scatter = 0.60f, rotationJitter = 1.0f, grain = 0.25f, streamline = 0.10f,
            taper = 0.10f, pressureSize = 0.50f, pressureOpacity = 0.50f),
        brush("org-swordgrass", "Swordgrass", ORGANICS, BrushTextureKind.BRISTLE,
            size = 56f, opacity = 0.95f, flow = 0.70f, spacing = 0.10f, hardness = 0.70f,
            scatter = 0.35f, rotationJitter = 1.0f, grain = 0.30f, streamline = 0.25f,
            taper = 0.40f, pressureSize = 0.45f, pressureOpacity = 0.45f),
        brush("org-wildgrass", "Wildgrass", ORGANICS, BrushTextureKind.BRISTLE,
            size = 48f, opacity = 0.92f, flow = 0.65f, spacing = 0.12f, hardness = 0.60f,
            scatter = 0.55f, rotationJitter = 1.0f, grain = 0.35f, streamline = 0.20f,
            taper = 0.35f, pressureSize = 0.45f, pressureOpacity = 0.50f),
        brush("org-twig", "Twig", ORGANICS, BrushTextureKind.DRY_INK,
            size = 26f, opacity = 0.95f, flow = 0.70f, spacing = 0.08f, hardness = 0.70f,
            scatter = 0.25f, rotationJitter = 0.8f, grain = 0.50f, streamline = 0.40f,
            taper = 0.45f, pressureSize = 0.45f, pressureOpacity = 0.45f),
        brush("org-reed", "Reed", ORGANICS, BrushTextureKind.CHISEL,
            size = 40f, opacity = 0.95f, flow = 0.70f, spacing = 0.10f, hardness = 0.70f,
            scatter = 0.20f, rotationJitter = 0.5f, grain = 0.30f, streamline = 0.45f,
            taper = 0.40f, pressureSize = 0.45f, pressureOpacity = 0.45f),
        brush("org-bamboo", "Bamboo", ORGANICS, BrushTextureKind.INK,
            size = 30f, opacity = 0.95f, flow = 0.80f, spacing = 0.08f, hardness = 0.80f,
            scatter = 0.10f, rotationJitter = 0.3f, grain = 0.20f, streamline = 0.55f,
            taper = 0.35f, pressureSize = 0.40f, pressureOpacity = 0.40f),
        brush("org-sable", "Sable", ORGANICS, BrushTextureKind.WATERCOLOR,
            size = 44f, opacity = 0.95f, flow = 0.70f, spacing = 0.06f, hardness = 0.65f,
            grain = 0.35f, wetEdge = 0.35f, streamline = 0.45f, taper = 0.55f,
            pressureSize = 0.60f, pressureOpacity = 0.45f)
    )

    /** Bundled screentone pattern assets for the Manga brushes. */
    fun applyMangaAssets(presets: List<BrushPreset>) {
        for (p in presets) {
            when (p.id) {
                "screentone-20" -> p.assetShape = "screentone_20"
                "screentone-50" -> p.assetShape = "screentone_50"
                "crosshatch-tone" -> p.assetShape = "crosshatch_tone"
            }
        }
    }

    /** Inking and Calligraphy brushes get a stronger 75% motion filter out of the box. */
    init {
        for (p in ALL) {
            if (p.category == INKING || p.category == CALLIGRAPHY) p.motionFilter = 0.75f
        }
        applyMangaAssets(ALL)
    }

    fun byCategory(category: String): List<BrushPreset> = ALL.filter { it.category == category }

    /** The default brush (6B Pencil). */
    val DEFAULT: BrushPreset get() = ALL[0]
}
