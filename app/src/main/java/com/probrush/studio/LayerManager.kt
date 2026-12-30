package com.probrush.studio

import android.graphics.Color
import android.opengl.GLES30
import android.util.Log

/** GPU blend modes supported by the layer compositor. [id] is the shader's `uMode`. */
enum class BlendMode(val id: Int, val label: String) {
    NORMAL(0, "Normal"),
    MULTIPLY(1, "Multiply"),
    SCREEN(2, "Screen"),
    OVERLAY(3, "Overlay"),
    ADD(4, "Add"),
    COLOR_DODGE(5, "Color Dodge"),
    DARKEN(6, "Darken"),
    COLOR_BURN(7, "Color Burn"),
    LINEAR_BURN(8, "Linear Burn"),
    LIGHTEN(9, "Lighten"),
    LIGHTER_COLOR(10, "Lighter Color"),
    SOFT_LIGHT(11, "Soft Light"),
    HARD_LIGHT(12, "Hard Light"),
    DIFFERENCE(13, "Difference"),
    EXCLUSION(14, "Exclusion"),
    HUE(15, "Hue"),
    SATURATION(16, "Saturation"),
    COLOR(17, "Color"),
    LUMINOSITY(18, "Luminosity");

    companion object {
        fun fromId(id: Int): BlendMode {
            for (m in values()) if (m.id == id) return m
            return NORMAL
        }
    }
}

/**
 * One layer of the stack.
 *
 * A paint layer owns its own `GL_TEXTURE_2D` + FBO (canvas size). The background layer
 * (`isBackground`) is a non-destructive solid colour: it has no texture and its
 * [color] is composited at the bottom of the stack.
 */
class PaintLayer(
    val id: Int,
    var name: String,
    var texture: Int,
    var fbo: Int,
    var maskTexture: Int = 0,
    var maskFbo: Int = 0,
    var groupId: Int = 0,
    var isVisible: Boolean = true,
    var opacity: Float = 1f,
    var alphaLock: Boolean = false,
    var isClipped: Boolean = false,
    var blendMode: BlendMode = BlendMode.NORMAL,
    val isBackground: Boolean = false,
    var color: Int = Color.WHITE
)

/** Immutable copy of a layer's state, handed to the UI thread for the layers panel. */
class LayerInfo(
    val id: Int,
    val name: String,
    val isVisible: Boolean,
    val opacity: Float,
    val alphaLock: Boolean,
    val isClipped: Boolean,
    val blendMode: BlendMode,
    val isBackground: Boolean,
    val color: Int,
    val isActive: Boolean,
    val hasMask: Boolean = false,
    val groupId: Int = 0
)

/**
 * Owns the ordered layer stack and every per-layer GL object.
 *
 * The background layer is always index 0 (id [BACKGROUND_ID]) and is never moved or
 * deleted. All methods that touch GL must be called on the GL thread.
 */
class LayerManager(
    private var width: Int,
    private var height: Int,
    private val maxLayers: Int = 16
) {

    /** Current canvas size (mutable: Crop & Resize changes it at runtime). */
    val canvasWidth: Int get() = width
    val canvasHeight: Int get() = height

    companion object {
        private const val TAG = "LayerManager"
        const val BACKGROUND_ID = 0
    }

    private val layers = ArrayList<PaintLayer>()
    private var nextId = 1
    private var nextName = 1

    /** Id of the layer that receives strokes. */
    var activeLayerId: Int = BACKGROUND_ID
        private set

    /** Creates the stack: background layer + one empty paint layer. */
    fun initialize() {
        val bg = PaintLayer(
            id = BACKGROUND_ID,
            name = "Background",
            texture = 0,
            fbo = 0,
            isVisible = true,
            isBackground = true,
            color = Color.WHITE
        )
        layers.add(bg)
        val first = createLayer("Layer 1", layers.size)
        nextName = 2
        activeLayerId = first.id
    }

    val count: Int get() = layers.size
    val paintLayerCount: Int get() = layers.count { !it.isBackground }

    fun findById(id: Int): PaintLayer? {
        for (l in layers) if (l.id == id) return l
        return null
    }

    fun indexOf(id: Int): Int {
        for (i in layers.indices) if (layers[i].id == id) return i
        return -1
    }

    fun get(index: Int): PaintLayer = layers[index]

    val activeLayer: PaintLayer?
        get() = findById(activeLayerId)

    fun setActive(id: Int): Boolean {
        if (findById(id) == null) return false
        activeLayerId = id
        return true
    }

    /**
     * Creates a paint layer and inserts it at [index] (clamped). [id] = 0 lets the
     * manager assign the next id; a specific id is used when undoing a delete.
     */
    fun createLayer(
        name: String,
        index: Int,
        id: Int = 0,
        opacity: Float = 1f,
        blend: BlendMode = BlendMode.NORMAL,
        visible: Boolean = true,
        alphaLock: Boolean = false,
        clipped: Boolean = false
    ): PaintLayer {
        val layerId = if (id != 0) id else nextId++
        if (id != 0 && id >= nextId) nextId = id + 1

        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        val texture = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, width, height, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        GLES30.glGenFramebuffers(1, ids, 0)
        val fbo = ids[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
            GLES30.GL_TEXTURE_2D, texture, 0
        )
        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        if (status != GLES30.GL_FRAMEBUFFER_COMPLETE) {
            Log.e(TAG, "Layer FBO not complete: 0x" + Integer.toHexString(status))
        }
        GLES30.glViewport(0, 0, width, height)
        GLES30.glClearColor(0f, 0f, 0f, 0f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)

        val layer = PaintLayer(
            id = layerId,
            name = name,
            texture = texture,
            fbo = fbo,
            isVisible = visible,
            opacity = opacity,
            alphaLock = alphaLock,
            isClipped = clipped,
            blendMode = blend
        )
        val at = index.coerceIn(1, layers.size)
        layers.add(at, layer)
        return layer
    }

    /** Next unused "Layer N" name (never repeats an existing layer name). */
    private fun nextUniqueName(): String {
        val used = HashSet<String>()
        for (l in layers) used.add(l.name)
        var n = maxOf(nextName, layers.size)
        while (used.contains("Layer " + n)) n++
        nextName = n + 1
        return "Layer " + n
    }

    /** Creates a new empty paint layer directly above the active layer. */
    fun createLayerAboveActive(): PaintLayer {
        val activeIndex = indexOf(activeLayerId).let { if (it < 0) layers.size - 1 else it }
        val name = nextUniqueName()
        val layer = createLayer(name, activeIndex + 1)
        activeLayerId = layer.id
        return layer
    }

    /** Deletes a paint layer and its GL objects. The background layer cannot be deleted. */
    /**
     * Crop & Resize: re-creates every layer's GL texture / FBO at the new size
     * (the pixel contents are re-uploaded afterwards by the renderer).
     */
    fun rebuildGl(newW: Int, newH: Int) {
        width = newW
        height = newH
        val ids = IntArray(1)
        for (l in layers) {
            if (l.isBackground) continue
            GLES30.glDeleteFramebuffers(1, intArrayOf(l.fbo), 0)
            GLES30.glDeleteTextures(1, intArrayOf(l.texture), 0)
            if (l.maskFbo != 0) {
                GLES30.glDeleteFramebuffers(1, intArrayOf(l.maskFbo), 0)
                GLES30.glDeleteTextures(1, intArrayOf(l.maskTexture), 0)
                l.maskFbo = 0
                l.maskTexture = 0
            }
            GLES30.glGenTextures(1, ids, 0)
            l.texture = ids[0]
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, l.texture)
            GLES30.glTexImage2D(
                GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, newW, newH, 0,
                GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null
            )
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
            GLES30.glGenFramebuffers(1, ids, 0)
            l.fbo = ids[0]
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, l.fbo)
            GLES30.glFramebufferTexture2D(
                GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
                GLES30.GL_TEXTURE_2D, l.texture, 0
            )
            GLES30.glViewport(0, 0, newW, newH)
            GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
            GLES30.glDisable(GLES30.GL_BLEND)
            GLES30.glClearColor(0f, 0f, 0f, 0f)
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        }
    }

    /** Assigns a layer to a folder group (0 removes it from any group). */
    fun setGroup(layerId: Int, groupId: Int): Boolean {
        val layer = findById(layerId) ?: return false
        if (layer.isBackground) return false
        layer.groupId = groupId
        return true
    }

    /** Group visibility toggle: shows / hides every layer of the folder at once. */
    fun setGroupVisible(groupId: Int, visible: Boolean): Boolean {
        if (groupId == 0) return false
        var changed = false
        for (l in layers) {
            if (l.groupId == groupId) {
                l.isVisible = visible
                changed = true
            }
        }
        return changed
    }

    /** Attaches a non-destructive 2048x2048 mask (initialised to white = fully visible). */
    fun addMask(id: Int): Boolean {
        val layer = findById(id) ?: return false
        if (layer.isBackground || layer.maskFbo != 0) return false
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        val tex = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, tex)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA8, width, height, 0,
            GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glGenFramebuffers(1, ids, 0)
        val fbo = ids[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, tex, 0
        )
        GLES30.glViewport(0, 0, width, height)
        GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glClearColor(1f, 1f, 1f, 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        layer.maskTexture = tex
        layer.maskFbo = fbo
        return true
    }

    fun removeMask(id: Int): Boolean {
        val layer = findById(id) ?: return false
        if (layer.maskFbo == 0) return false
        GLES30.glDeleteFramebuffers(1, intArrayOf(layer.maskFbo), 0)
        GLES30.glDeleteTextures(1, intArrayOf(layer.maskTexture), 0)
        layer.maskFbo = 0
        layer.maskTexture = 0
        return true
    }

    fun removeLayer(id: Int): Boolean {
        val index = indexOf(id)
        if (index <= 0) return false
        val layer = layers.removeAt(index)
        if (layer.maskFbo != 0) {
            GLES30.glDeleteFramebuffers(1, intArrayOf(layer.maskFbo), 0)
            GLES30.glDeleteTextures(1, intArrayOf(layer.maskTexture), 0)
        }
        GLES30.glDeleteFramebuffers(1, intArrayOf(layer.fbo), 0)
        GLES30.glDeleteTextures(1, intArrayOf(layer.texture), 0)
        if (activeLayerId == id) {
            activeLayerId = layers[(index - 1).coerceIn(0, layers.size - 1)].id
        }
        return true
    }

    /** Moves a paint layer by [delta] positions (+1 = up the stack). */
    fun moveLayer(id: Int, delta: Int): Boolean {
        val from = indexOf(id)
        if (from <= 0) return false
        val to = (from + delta).coerceIn(1, layers.size - 1)
        if (to == from) return false
        val layer = layers.removeAt(from)
        layers.add(to, layer)
        return true
    }

    /** Duplicates a paint layer (its pixels are copied by the renderer's blitter). */
    fun duplicateLayer(id: Int): PaintLayer? {
        val index = indexOf(id)
        if (index <= 0) return null
        val source = layers[index]
        val copy = createLayer(
            name = source.name + " copy",
            index = index + 1,
            opacity = source.opacity,
            blend = source.blendMode,
            visible = source.isVisible,
            alphaLock = source.alphaLock,
            clipped = source.isClipped
        )
        return copy
    }

    /** A top-first snapshot for the layers panel. */
    fun snapshot(): List<LayerInfo> {
        val out = ArrayList<LayerInfo>(layers.size)
        for (i in layers.indices.reversed()) {
            val l = layers[i]
            out.add(
                LayerInfo(
                    id = l.id,
                    name = l.name,
                    isVisible = l.isVisible,
                    opacity = l.opacity,
                    alphaLock = l.alphaLock,
                    isClipped = l.isClipped,
                    blendMode = l.blendMode,
                    isBackground = l.isBackground,
                    color = l.color,
                    isActive = l.id == activeLayerId,
                    hasMask = l.maskFbo != 0,
                    groupId = l.groupId
                )
            )
        }
        return out
    }

    /** Deletes every layer's GL objects. */
    fun release() {
        for (l in layers) {
            if (l.isBackground) continue
            GLES30.glDeleteFramebuffers(1, intArrayOf(l.fbo), 0)
            GLES30.glDeleteTextures(1, intArrayOf(l.texture), 0)
        }
        layers.clear()
    }
}
