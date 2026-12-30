package com.probrush.studio

import android.content.Context
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.util.AttributeSet
import android.util.Log
import android.view.MotionEvent
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * 3D PBR painting viewport: renders an .obj (or the built-in sample sphere) with a
 * Cook-Torrance GGX shader sampling three material channels (albedo, roughness,
 * metallic). One finger raycasts the mesh and stamps brush dabs straight into the
 * channel FBOs at the hit UV; two fingers orbit / pinch-zoom the camera.
 */
class Model3DViewer @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : GLSurfaceView(context, attrs) {

    val pbr = PbrLayerManager()

    private val renderer = PbrRenderer()

    /** CPU copy of the mesh used for ray-triangle picking. */
    @Volatile
    private var cpuMesh: ObjMesh? = null

    private var lastX = 0f
    private var lastY = 0f
    private var painting = false
    private var pinchDist = 0f
    private var orbitMode = false

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(8, 8, 8, 8, 24, 0)
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun setMesh(mesh: ObjMesh) {
        cpuMesh = mesh
        queueEvent { renderer.uploadMesh(mesh) }
        requestRender()
    }

    var showTextureSheet: Boolean
        get() = renderer.showSheet
        set(value) {
            queueEvent { renderer.showSheet = value }
            requestRender()
        }

    /** Re-reads the brush material settings from [pbr]. */
    fun refreshMaterial() {
        requestRender()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastX = event.x
                lastY = event.y
                painting = true
                orbitMode = false
                paintAt(event.x, event.y)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                painting = false
                orbitMode = true
                if (event.pointerCount >= 2) {
                    pinchDist = hypot(
                        event.getX(1) - event.getX(0),
                        event.getY(1) - event.getY(0)
                    ).coerceAtLeast(1f)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount >= 2 && orbitMode) {
                    val dx = event.getX(0) - lastX
                    val dy = event.getY(0) - lastY
                    val d = hypot(
                        event.getX(1) - event.getX(0),
                        event.getY(1) - event.getY(0)
                    ).coerceAtLeast(1f)
                    val zoomFactor = pinchDist / d
                    queueEvent {
                        renderer.yaw += dx * 0.4f
                        renderer.pitch = (renderer.pitch + dy * 0.4f).coerceIn(-85f, 85f)
                        renderer.dist = (renderer.dist * zoomFactor).coerceIn(1.6f, 8f)
                    }
                    pinchDist = d
                    lastX = event.getX(0)
                    lastY = event.getY(0)
                    requestRender()
                } else if (painting) {
                    lastX = event.x
                    lastY = event.y
                    paintAt(event.x, event.y)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                painting = false
                orbitMode = false
            }
        }
        return true
    }

    /** Raycasts the mesh under ([x], [y]) and stamps a dab at the hit UV. */
    private fun paintAt(x: Float, y: Float) {
        val mesh = cpuMesh ?: return
        val uv = renderer.pick(mesh, x, y, width.toFloat().coerceAtLeast(1f), height.toFloat().coerceAtLeast(1f))
            ?: return
        queueEvent { renderer.stamp(uv[0], uv[1], pbr) }
        requestRender()
    }

    // =====================================================================
    // Renderer
    // =====================================================================

    private inner class PbrRenderer : GLSurfaceView.Renderer {

        var yaw = 25f
        var pitch = -15f
        var dist = 3.4f
        var showSheet = false

        private var vbo = 0
        private var ibo = 0
        private var indexCount = 0
        private var quadVbo = 0

        private var pbrProgram = 0
        private var paintProgram = 0
        private var sheetProgram = 0

        private var uMvp = -1
        private var uModelView = -1
        private var uAlbedo = -1
        private var uRoughness = -1
        private var uMetallic = -1
        private var uPaintCenter = -1
        private var uPaintRadius = -1
        private var uPaintColor = -1
        private var uSheetTex = -1

        private val proj = FloatArray(16)
        private val view = FloatArray(16)
        private val modelView = FloatArray(16)
        private val mvp = FloatArray(16)

        private val vertexShader = """#version 300 es
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec2 aUv;
uniform mat4 uMvp;
uniform mat4 uModelView;
out vec2 vUv;
out vec3 vNormal;
out vec3 vViewPos;
void main() {
    vUv = aUv;
    vNormal = mat3(uModelView) * aNormal;
    vec4 vp = uModelView * vec4(aPos, 1.0);
    vViewPos = vp.xyz;
    gl_Position = uMvp * vec4(aPos, 1.0);
}
"""

        private val pbrFragment = """#version 300 es
precision highp float;
in vec2 vUv;
in vec3 vNormal;
in vec3 vViewPos;
uniform sampler2D uAlbedo;
uniform sampler2D uRoughness;
uniform sampler2D uMetallic;
out vec4 fragColor;

const float PI = 3.14159265;

vec3 fresnelSchlick(float cosTheta, vec3 F0) {
    return F0 + (1.0 - F0) * pow(clamp(1.0 - cosTheta, 0.0, 1.0), 5.0);
}

float distributionGGX(float NdotH, float roughness) {
    float a = roughness * roughness;
    float a2 = a * a;
    float denom = NdotH * NdotH * (a2 - 1.0) + 1.0;
    return a2 / max(PI * denom * denom, 1e-6);
}

float geometrySmith(float NdotV, float NdotL, float roughness) {
    float r = roughness + 1.0;
    float k = (r * r) / 8.0;
    float gv = NdotV / (NdotV * (1.0 - k) + k);
    float gl = NdotL / (NdotL * (1.0 - k) + k);
    return gv * gl;
}

vec3 light(vec3 N, vec3 V, vec3 L, vec3 radiance, vec3 albedo, vec3 F0, float rough, float metal) {
    vec3 H = normalize(V + L);
    float NdotL = max(dot(N, L), 0.0);
    float NdotV = max(dot(N, V), 1e-4);
    float NdotH = max(dot(N, H), 0.0);
    float HdotV = max(dot(H, V), 0.0);
    float D = distributionGGX(NdotH, rough);
    float G = geometrySmith(NdotV, NdotL, rough);
    vec3 F = fresnelSchlick(HdotV, F0);
    vec3 spec = (D * G * F) / max(4.0 * NdotV * NdotL, 1e-4);
    vec3 kd = (vec3(1.0) - F) * (1.0 - metal);
    return (kd * albedo / PI + spec) * radiance * NdotL;
}

void main() {
    vec3 albedo = texture(uAlbedo, vUv).rgb;
    float rough = clamp(texture(uRoughness, vUv).r, 0.05, 1.0);
    float metal = clamp(texture(uMetallic, vUv).r, 0.0, 1.0);

    vec3 N = normalize(vNormal);
    vec3 V = normalize(-vViewPos);
    vec3 F0 = mix(vec3(0.04), albedo, metal);

    vec3 color = vec3(0.0);
    color += light(N, V, normalize(vec3(0.55, 0.75, 0.65)), vec3(1.0, 0.97, 0.92) * 2.6, albedo, F0, rough, metal);
    color += light(N, V, normalize(vec3(-0.7, 0.25, -0.4)), vec3(0.45, 0.60, 1.0) * 1.4, albedo, F0, rough, metal);

    // Procedural studio environment reflection.
    vec3 R = reflect(-V, N);
    float env = 0.25 + 0.75 * smoothstep(-0.35, 0.85, R.y);
    vec3 envColor = mix(vec3(0.05, 0.06, 0.08), vec3(0.75, 0.82, 0.95), env);
    color += envColor * F0 * (1.0 - rough * 0.6) * (0.6 + 0.8 * metal);
    color += albedo * 0.10 * (1.0 - metal);

    color = color / (color + vec3(1.0));
    color = pow(color, vec3(1.0 / 2.2));
    fragColor = vec4(color, 1.0);
}
"""

        private val paintFragment = """#version 300 es
precision highp float;
in vec2 vUv;
uniform vec2 uCenter;
uniform float uRadius;
uniform vec4 uColor;
out vec4 fragColor;
void main() {
    float d = distance(vUv, uCenter);
    float a = 1.0 - smoothstep(uRadius * 0.55, uRadius, d);
    if (a <= 0.002) discard;
    fragColor = vec4(uColor.rgb, a * uColor.a);
}
"""

        private val sheetVertex = """#version 300 es
layout(location = 0) in vec2 aPos;
out vec2 vUv;
void main() {
    vUv = aPos;
    gl_Position = vec4(aPos * 2.0 - 1.0, 0.0, 1.0);
}
"""

        private val sheetFragment = """#version 300 es
precision highp float;
in vec2 vUv;
uniform sampler2D uSheetTex;
out vec4 fragColor;
void main() {
    fragColor = vec4(texture(uSheetTex, vUv).rgb, 1.0);
}
"""

        override fun onSurfaceCreated(gl: javax.microedition.khronos.opengles.GL10?, config: javax.microedition.khronos.egl.EGLConfig?) {
            pbrProgram = link(vertexShader, pbrFragment)
            paintProgram = link(vertexShader, paintFragment)
            sheetProgram = link(sheetVertex, sheetFragment)

            if (pbrProgram != 0) {
                uMvp = GLES30.glGetUniformLocation(pbrProgram, "uMvp")
                uModelView = GLES30.glGetUniformLocation(pbrProgram, "uModelView")
                uAlbedo = GLES30.glGetUniformLocation(pbrProgram, "uAlbedo")
                uRoughness = GLES30.glGetUniformLocation(pbrProgram, "uRoughness")
                uMetallic = GLES30.glGetUniformLocation(pbrProgram, "uMetallic")
            }
            if (paintProgram != 0) {
                uPaintCenter = GLES30.glGetUniformLocation(paintProgram, "uCenter")
                uPaintRadius = GLES30.glGetUniformLocation(paintProgram, "uRadius")
                uPaintColor = GLES30.glGetUniformLocation(paintProgram, "uColor")
            }
            if (sheetProgram != 0) {
                uSheetTex = GLES30.glGetUniformLocation(sheetProgram, "uSheetTex")
            }

            pbr.ensure()

            val ids = IntArray(1)
            GLES30.glGenBuffers(1, ids, 0)
            quadVbo = ids[0]
            val quad = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 0f, 1f, 1f, 0f, 1f)
            val buf = ByteBuffer.allocateDirect(quad.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
            buf.put(quad)
            buf.flip()
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quadVbo)
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, quad.size * 4, buf, GLES30.GL_STATIC_DRAW)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        }

        override fun onSurfaceChanged(gl: javax.microedition.khronos.opengles.GL10?, w: Int, h: Int) {
            GLES30.glViewport(0, 0, w, h)
        }

        private fun link(vs: String, fs: String): Int {
            val v = compile(GLES30.GL_VERTEX_SHADER, vs)
            val f = compile(GLES30.GL_FRAGMENT_SHADER, fs)
            if (v == 0 || f == 0) return 0
            val p = GLES30.glCreateProgram()
            GLES30.glAttachShader(p, v)
            GLES30.glAttachShader(p, f)
            GLES30.glLinkProgram(p)
            val status = IntArray(1)
            GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, status, 0)
            GLES30.glDeleteShader(v)
            GLES30.glDeleteShader(f)
            if (status[0] == 0) {
                Log.e("Model3DViewer", "link failed: " + GLES30.glGetProgramInfoLog(p))
                GLES30.glDeleteProgram(p)
                return 0
            }
            return p
        }

        private fun compile(type: Int, source: String): Int {
            val s = GLES30.glCreateShader(type)
            GLES30.glShaderSource(s, source)
            GLES30.glCompileShader(s)
            val status = IntArray(1)
            GLES30.glGetShaderiv(s, GLES30.GL_COMPILE_STATUS, status, 0)
            if (status[0] == 0) {
                Log.e("Model3DViewer", "shader failed: " + GLES30.glGetShaderInfoLog(s))
                GLES30.glDeleteShader(s)
                return 0
            }
            return s
        }

        fun uploadMesh(mesh: ObjMesh) {
            val n = mesh.vertexCount
            val data = FloatArray(n * 8)
            for (i in 0 until n) {
                data[i * 8] = mesh.positions[i * 3]
                data[i * 8 + 1] = mesh.positions[i * 3 + 1]
                data[i * 8 + 2] = mesh.positions[i * 3 + 2]
                data[i * 8 + 3] = mesh.normals[i * 3]
                data[i * 8 + 4] = mesh.normals[i * 3 + 1]
                data[i * 8 + 5] = mesh.normals[i * 3 + 2]
                data[i * 8 + 6] = mesh.uvs[i * 2]
                data[i * 8 + 7] = mesh.uvs[i * 2 + 1]
            }
            val ids = IntArray(1)
            if (vbo == 0) {
                GLES30.glGenBuffers(1, ids, 0)
                vbo = ids[0]
            }
            val vb = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
            vb.put(data)
            vb.flip()
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, data.size * 4, vb, GLES30.GL_STATIC_DRAW)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)

            if (ibo == 0) {
                GLES30.glGenBuffers(1, ids, 0)
                ibo = ids[0]
            }
            val ib = ByteBuffer.allocateDirect(mesh.indices.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer()
            ib.put(mesh.indices)
            ib.flip()
            GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ibo)
            GLES30.glBufferData(
                GLES30.GL_ELEMENT_ARRAY_BUFFER, mesh.indices.size * 2, ib, GLES30.GL_STATIC_DRAW
            )
            GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)
            indexCount = mesh.indices.size
        }

        override fun onDrawFrame(gl: javax.microedition.khronos.opengles.GL10?) {
            GLES30.glViewport(0, 0, width, height)
            GLES30.glClearColor(0.07f, 0.07f, 0.08f, 1f)
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)

            if (showSheet) {
                drawSheet()
                return
            }
            if (indexCount == 0 || pbrProgram == 0 || vbo == 0) return

            val aspect = width.toFloat().coerceAtLeast(1f) / height.toFloat().coerceAtLeast(1f)
            Matrix.perspectiveM(proj, 0, 40f, aspect, 0.1f, 100f)
            Matrix.setIdentityM(view, 0)
            Matrix.translateM(view, 0, 0f, 0f, -dist)
            Matrix.rotateM(view, 0, pitch, 1f, 0f, 0f)
            Matrix.rotateM(view, 0, yaw, 0f, 1f, 0f)
            System.arraycopy(view, 0, modelView, 0, 16)
            Matrix.multiplyMM(mvp, 0, proj, 0, view, 0)

            GLES30.glEnable(GLES30.GL_DEPTH_TEST)
            GLES30.glDisable(GLES30.GL_BLEND)
            GLES30.glUseProgram(pbrProgram)
            GLES30.glUniformMatrix4fv(uMvp, 1, false, mvp, 0)
            GLES30.glUniformMatrix4fv(uModelView, 1, false, modelView, 0)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, pbr.albedoTex)
            GLES30.glUniform1i(uAlbedo, 0)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, pbr.roughnessTex)
            GLES30.glUniform1i(uRoughness, 1)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE2)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, pbr.metallicTex)
            GLES30.glUniform1i(uMetallic, 2)

            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
            GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ibo)
            val stride = 8 * 4
            GLES30.glEnableVertexAttribArray(0)
            GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, stride, 0)
            GLES30.glEnableVertexAttribArray(1)
            GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, stride, 12)
            GLES30.glEnableVertexAttribArray(2)
            GLES30.glVertexAttribPointer(2, 2, GLES30.GL_FLOAT, false, stride, 24)
            GLES30.glDrawElements(GLES30.GL_TRIANGLES, indexCount, GLES30.GL_UNSIGNED_SHORT, 0)
            GLES30.glDisableVertexAttribArray(0)
            GLES30.glDisableVertexAttribArray(1)
            GLES30.glDisableVertexAttribArray(2)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
            GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)
            GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        }

        /** Flat 2D texture sheet view of the albedo channel. */
        private fun drawSheet() {
            if (sheetProgram == 0 || quadVbo == 0) return
            GLES30.glDisable(GLES30.GL_DEPTH_TEST)
            GLES30.glDisable(GLES30.GL_BLEND)
            GLES30.glUseProgram(sheetProgram)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, pbr.albedoTex)
            GLES30.glUniform1i(uSheetTex, 0)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quadVbo)
            GLES30.glEnableVertexAttribArray(0)
            GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, 0)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 6)
            GLES30.glDisableVertexAttribArray(0)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        }

        /** Stamps one brush dab at ([u], [v]) into every enabled material channel. */
        fun stamp(u: Float, v: Float, pbr: PbrLayerManager) {
            if (paintProgram == 0 || quadVbo == 0) return
            val c = pbr.brushColor
            val cr = android.graphics.Color.red(c) / 255f
            val cg = android.graphics.Color.green(c) / 255f
            val cb = android.graphics.Color.blue(c) / 255f

            fun draw(target: Int, r: Float, g: Float, b: Float, a: Float) {
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, target)
                GLES30.glViewport(0, 0, PbrLayerManager.TEX_SIZE, PbrLayerManager.TEX_SIZE)
                GLES30.glDisable(GLES30.GL_SCISSOR_TEST)
                GLES30.glDisable(GLES30.GL_DEPTH_TEST)
                GLES30.glEnable(GLES30.GL_BLEND)
                GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
                GLES30.glUseProgram(paintProgram)
                GLES30.glUniform2f(uPaintCenter, u, v)
                GLES30.glUniform1f(uPaintRadius, pbr.brushRadius)
                GLES30.glUniform4f(uPaintColor, r, g, b, a)
                GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quadVbo)
                GLES30.glEnableVertexAttribArray(0)
                GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 0, 0)
                GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 6)
                GLES30.glDisableVertexAttribArray(0)
                GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
                GLES30.glDisable(GLES30.GL_BLEND)
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
            }

            if (pbr.paintAlbedo) draw(pbr.albedoFbo, cr, cg, cb, 0.9f)
            if (pbr.paintRoughness) draw(pbr.roughnessFbo, pbr.brushRoughness, pbr.brushRoughness, pbr.brushRoughness, 0.9f)
            if (pbr.paintMetallic) draw(pbr.metallicFbo, pbr.brushMetallic, pbr.brushMetallic, pbr.brushMetallic, 0.9f)
        }

        /**
         * CPU ray-triangle picking: returns the hit (u, v) or null.
         * Screen coordinates are converted into a view-space ray through the same
         * projection / view matrices the shader uses.
         */
        fun pick(mesh: ObjMesh, sx: Float, sy: Float, vw: Float, vh: Float): FloatArray? {
            val aspect = vw / vh
            Matrix.perspectiveM(proj, 0, 40f, aspect, 0.1f, 100f)
            Matrix.setIdentityM(view, 0)
            Matrix.translateM(view, 0, 0f, 0f, -dist)
            Matrix.rotateM(view, 0, pitch, 1f, 0f, 0f)
            Matrix.rotateM(view, 0, yaw, 0f, 1f, 0f)

            val invProj = FloatArray(16)
            val invView = FloatArray(16)
            val invMvp = FloatArray(16)
            Matrix.invertM(invProj, 0, proj, 0)
            Matrix.invertM(invView, 0, view, 0)
            Matrix.multiplyMM(invMvp, 0, invProj, 0, invView, 0)

            val ndcX = (sx / vw) * 2f - 1f
            val ndcY = 1f - (sy / vh) * 2f
            val near = floatArrayOf(ndcX, ndcY, -1f, 1f)
            val far = floatArrayOf(ndcX, ndcY, 1f, 1f)
            val o = FloatArray(4)
            val f = FloatArray(4)
            Matrix.multiplyMV(o, 0, invMvp, 0, near, 0)
            Matrix.multiplyMV(f, 0, invMvp, 0, far, 0)
            if (o[3] == 0f || f[3] == 0f) return null
            val ox = o[0] / o[3]
            val oy = o[1] / o[3]
            val oz = o[2] / o[3]
            val fx = f[0] / f[3]
            val fy = f[1] / f[3]
            val fz = f[2] / f[3]
            var dx = fx - ox
            var dy = fy - oy
            var dz = fz - oz
            val dl = kotlin.math.sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(0.0001f)
            dx /= dl
            dy /= dl
            dz /= dl

            val idx = mesh.indices
            val pos = mesh.positions
            var bestT = Float.MAX_VALUE
            var bestU = 0f
            var bestV = 0f
            var bestTri = -1
            var bestB1 = 0f
            var bestB2 = 0f

            var t = 0
            while (t + 2 < idx.size) {
                val a = idx[t].toInt()
                val b = idx[t + 1].toInt()
                val c = idx[t + 2].toInt()
                val ax = pos[a * 3]; val ay = pos[a * 3 + 1]; val az = pos[a * 3 + 2]
                val e1x = pos[b * 3] - ax; val e1y = pos[b * 3 + 1] - ay; val e1z = pos[b * 3 + 2] - az
                val e2x = pos[c * 3] - ax; val e2y = pos[c * 3 + 1] - ay; val e2z = pos[c * 3 + 2] - az
                val px = dy * e2z - dz * e2y
                val py = dz * e2x - dx * e2z
                val pz = dx * e2y - dy * e2x
                val det = e1x * px + e1y * py + e1z * pz
                if (det > -1e-7f && det < 1e-7f) {
                    t += 3
                    continue
                }
                val invDet = 1f / det
                val tx = ox - ax
                val ty = oy - ay
                val tz = oz - az
                val b1 = (tx * px + ty * py + tz * pz) * invDet
                if (b1 < 0f || b1 > 1f) {
                    t += 3
                    continue
                }
                val qx = ty * e1z - tz * e1y
                val qy = tz * e1x - tx * e1z
                val qz = tx * e1y - ty * e1x
                val b2 = (dx * qx + dy * qy + dz * qz) * invDet
                if (b2 < 0f || b1 + b2 > 1f) {
                    t += 3
                    continue
                }
                val hit = (e2x * qx + e2y * qy + e2z * qz) * invDet
                if (hit > 0.001f && hit < bestT) {
                    bestT = hit
                    bestTri = t
                    bestB1 = b1
                    bestB2 = b2
                }
                t += 3
            }
            if (bestTri < 0) return null
            val ia = idx[bestTri].toInt()
            val ib = idx[bestTri + 1].toInt()
            val ic = idx[bestTri + 2].toInt()
            val w0 = 1f - bestB1 - bestB2
            bestU = mesh.uvs[ia * 2] * w0 + mesh.uvs[ib * 2] * bestB1 + mesh.uvs[ic * 2] * bestB2
            bestV = mesh.uvs[ia * 2 + 1] * w0 + mesh.uvs[ib * 2 + 1] * bestB1 +
                mesh.uvs[ic * 2 + 1] * bestB2
            return floatArrayOf(bestU.coerceIn(0f, 1f), bestV.coerceIn(0f, 1f))
        }
    }
}
