package com.probrush.studio

import android.graphics.Color

/**
 * Three synchronized 2048x2048 PBR material channel FBOs for 3D painting:
 * albedo (colour), roughness (0 glossy .. 1 matte) and metallic (0 dielectric .. 1 metal),
 * plus the brush material settings and the quick material presets.
 */
class PbrLayerManager {

    companion object {
        const val TEX_SIZE = 2048
        val PRESET_NAMES = arrayOf("Glossy Gold", "Brushed Steel", "Matte Clay", "Satin Plastic", "Chrome")
    }

    var albedoTex = 0
    var albedoFbo = 0
    var roughnessTex = 0
    var roughnessFbo = 0
    var metallicTex = 0
    var metallicFbo = 0

    /** Which channels the brush writes into. */
    var paintAlbedo = true
    var paintRoughness = false
    var paintMetallic = false

    var brushRoughness = 0.35f
    var brushMetallic = 0f
    var brushColor: Int = Color.WHITE

    /** Brush radius in UV units. */
    var brushRadius = 0.06f

    private var ready = false

    /** Creates the three channel targets and fills them with sensible defaults. */
    fun ensure() {
        if (ready) return
        val ids = IntArray(1)
        fun make(color: FloatArray): IntArray {
            android.opengl.GLES30.glGenTextures(1, ids, 0)
            val tex = ids[0]
            android.opengl.GLES30.glBindTexture(android.opengl.GLES30.GL_TEXTURE_2D, tex)
            android.opengl.GLES30.glTexImage2D(
                android.opengl.GLES30.GL_TEXTURE_2D, 0, android.opengl.GLES30.GL_RGBA8,
                TEX_SIZE, TEX_SIZE, 0,
                android.opengl.GLES30.GL_RGBA, android.opengl.GLES30.GL_UNSIGNED_BYTE, null
            )
            android.opengl.GLES30.glTexParameteri(
                android.opengl.GLES30.GL_TEXTURE_2D,
                android.opengl.GLES30.GL_TEXTURE_MIN_FILTER, android.opengl.GLES30.GL_LINEAR
            )
            android.opengl.GLES30.glTexParameteri(
                android.opengl.GLES30.GL_TEXTURE_2D,
                android.opengl.GLES30.GL_TEXTURE_MAG_FILTER, android.opengl.GLES30.GL_LINEAR
            )
            android.opengl.GLES30.glTexParameteri(
                android.opengl.GLES30.GL_TEXTURE_2D,
                android.opengl.GLES30.GL_TEXTURE_WRAP_S, android.opengl.GLES30.GL_CLAMP_TO_EDGE
            )
            android.opengl.GLES30.glTexParameteri(
                android.opengl.GLES30.GL_TEXTURE_2D,
                android.opengl.GLES30.GL_TEXTURE_WRAP_T, android.opengl.GLES30.GL_CLAMP_TO_EDGE
            )
            android.opengl.GLES30.glGenFramebuffers(1, ids, 0)
            val fbo = ids[0]
            android.opengl.GLES30.glBindFramebuffer(android.opengl.GLES30.GL_FRAMEBUFFER, fbo)
            android.opengl.GLES30.glFramebufferTexture2D(
                android.opengl.GLES30.GL_FRAMEBUFFER,
                android.opengl.GLES30.GL_COLOR_ATTACHMENT0,
                android.opengl.GLES30.GL_TEXTURE_2D, tex, 0
            )
            android.opengl.GLES30.glViewport(0, 0, TEX_SIZE, TEX_SIZE)
            android.opengl.GLES30.glDisable(android.opengl.GLES30.GL_SCISSOR_TEST)
            android.opengl.GLES30.glDisable(android.opengl.GLES30.GL_BLEND)
            android.opengl.GLES30.glClearColor(color[0], color[1], color[2], color[3])
            android.opengl.GLES30.glClear(android.opengl.GLES30.GL_COLOR_BUFFER_BIT)
            android.opengl.GLES30.glBindFramebuffer(android.opengl.GLES30.GL_FRAMEBUFFER, 0)
            return intArrayOf(fbo, tex)
        }

        val a = make(floatArrayOf(0.78f, 0.78f, 0.80f, 1f))
        albedoFbo = a[0]
        albedoTex = a[1]
        val r = make(floatArrayOf(0.45f, 0.45f, 0.45f, 1f))
        roughnessFbo = r[0]
        roughnessTex = r[1]
        val m = make(floatArrayOf(0f, 0f, 0f, 1f))
        metallicFbo = m[0]
        metallicTex = m[1]
        ready = true
    }

    fun release() {
        val textures = intArrayOf(albedoTex, roughnessTex, metallicTex)
        val fbos = intArrayOf(albedoFbo, roughnessFbo, metallicFbo)
        android.opengl.GLES30.glDeleteTextures(3, textures, 0)
        android.opengl.GLES30.glDeleteFramebuffers(3, fbos, 0)
        albedoTex = 0
        roughnessTex = 0
        metallicTex = 0
        albedoFbo = 0
        roughnessFbo = 0
        metallicFbo = 0
        ready = false
    }

    /** Applies one of the quick material presets to the brush. */
    fun applyPreset(index: Int) {
        when (index) {
            0 -> { // Glossy Gold
                brushColor = Color.parseColor("#FFD700")
                brushRoughness = 0.15f
                brushMetallic = 1f
                paintAlbedo = true; paintRoughness = true; paintMetallic = true
            }
            1 -> { // Brushed Steel
                brushColor = Color.parseColor("#B8BCC2")
                brushRoughness = 0.35f
                brushMetallic = 1f
                paintAlbedo = true; paintRoughness = true; paintMetallic = true
            }
            2 -> { // Matte Clay
                brushColor = Color.parseColor("#C96B4A")
                brushRoughness = 0.9f
                brushMetallic = 0f
                paintAlbedo = true; paintRoughness = true; paintMetallic = true
            }
            3 -> { // Satin Plastic
                brushColor = Color.parseColor("#2E7BE6")
                brushRoughness = 0.45f
                brushMetallic = 0f
                paintAlbedo = true; paintRoughness = true; paintMetallic = true
            }
            else -> { // Chrome
                brushColor = Color.parseColor("#E8EEF5")
                brushRoughness = 0.05f
                brushMetallic = 1f
                paintAlbedo = true; paintRoughness = true; paintMetallic = true
            }
        }
    }
}
