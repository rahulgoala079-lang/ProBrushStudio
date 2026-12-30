package com.probrush.studio

import kotlin.math.PI

/** Which procedural texture the brush stamp uses (see [BrushTextureGenerator]). */
object BrushTextureKind {
    const val PENCIL = 0
    const val INK = 1
    const val CHISEL = 2
    const val AIRBRUSH = 3
    const val WATERCOLOR = 4
    const val CHARCOAL = 5
}

/**
 * A complete brush definition. [BrushPresets] holds the six built-in brushes; the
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
)

/** The six built-in Procreate-style brushes. */
object BrushPresets {

    val ALL: List<BrushPreset> = listOf(
        BrushPreset(
            id = "hb-pencil",
            name = "HB Sketch Pencil",
            category = "Sketching",
            textureKind = BrushTextureKind.PENCIL,
            size = 18f,
            opacity = 0.90f,
            flow = 0.35f,
            spacing = 0.05f,
            hardness = 0.45f,
            scatter = 0.35f,
            angle = 0f,
            rotationJitter = 0.30f,
            grain = 0.85f,
            wetEdge = 0f,
            streamline = 0.12f,
            taper = 0.75f,
            pressureSize = 0.55f,
            pressureOpacity = 0.80f
        ),
        BrushPreset(
            id = "technical-ink",
            name = "Technical Ink Pen",
            category = "Inking",
            textureKind = BrushTextureKind.INK,
            size = 10f,
            opacity = 1.0f,
            flow = 1.0f,
            spacing = 0.02f,
            hardness = 0.95f,
            scatter = 0f,
            angle = 0f,
            rotationJitter = 0f,
            grain = 0.05f,
            wetEdge = 0f,
            streamline = 0.85f,
            taper = 1.0f,
            pressureSize = 0.85f,
            pressureOpacity = 0.35f
        ),
        BrushPreset(
            id = "chisel-marker",
            name = "Chisel / Copic Marker",
            category = "Markers",
            textureKind = BrushTextureKind.CHISEL,
            size = 42f,
            opacity = 0.80f,
            flow = 0.32f,
            spacing = 0.04f,
            hardness = 0.80f,
            scatter = 0.02f,
            angle = (35.0 * PI / 180.0).toFloat(),
            rotationJitter = 0f,
            grain = 0.12f,
            wetEdge = 0.10f,
            streamline = 0.20f,
            taper = 0.20f,
            pressureSize = 0.30f,
            pressureOpacity = 0.60f
        ),
        BrushPreset(
            id = "soft-airbrush",
            name = "Soft Airbrush",
            category = "Airbrush",
            textureKind = BrushTextureKind.AIRBRUSH,
            size = 80f,
            opacity = 1.0f,
            flow = 0.15f,
            spacing = 0.03f,
            hardness = 0.0f,
            scatter = 0f,
            angle = 0f,
            rotationJitter = 1f,
            grain = 0f,
            wetEdge = 0f,
            streamline = 0.10f,
            taper = 0.10f,
            pressureSize = 0.45f,
            pressureOpacity = 0.70f
        ),
        BrushPreset(
            id = "watercolor-wash",
            name = "Watercolor Wash",
            category = "Painting",
            textureKind = BrushTextureKind.WATERCOLOR,
            size = 60f,
            opacity = 0.85f,
            flow = 0.30f,
            spacing = 0.06f,
            hardness = 0.30f,
            scatter = 0.15f,
            angle = 0f,
            rotationJitter = 1f,
            grain = 0.45f,
            wetEdge = 0.85f,
            streamline = 0.25f,
            taper = 0.30f,
            pressureSize = 0.35f,
            pressureOpacity = 0.65f
        ),
        BrushPreset(
            id = "textured-charcoal",
            name = "Textured Charcoal / Pastel",
            category = "Charcoal",
            textureKind = BrushTextureKind.CHARCOAL,
            size = 34f,
            opacity = 0.95f,
            flow = 0.45f,
            spacing = 0.20f,
            hardness = 0.30f,
            scatter = 0.65f,
            angle = 0f,
            rotationJitter = 1f,
            grain = 1.0f,
            wetEdge = 0f,
            streamline = 0.10f,
            taper = 0.50f,
            pressureSize = 0.40f,
            pressureOpacity = 0.75f
        )
    )

    fun byId(id: String): BrushPreset = ALL.firstOrNull { it.id == id } ?: ALL[0]
}
