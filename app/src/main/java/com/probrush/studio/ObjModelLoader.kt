package com.probrush.studio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Indexed triangle mesh ready for OpenGL (positions, normals, uvs, indices). */
class ObjMesh(
    val positions: FloatArray,
    val normals: FloatArray,
    val uvs: FloatArray,
    val indices: ShortArray
) {
    val vertexCount: Int get() = positions.size / 3
    val indexCount: Int get() = indices.size
}

/**
 * Minimal Wavefront .obj parser (v / vt / vn / f) plus a procedural high-poly sample
 * mesh, so 3D PBR painting works without any external asset or library.
 */
object ObjModelLoader {

    /** Parses an .obj file. Missing normals / UVs are generated automatically. */
    fun parse(text: String): ObjMesh? {
        val vList = ArrayList<Float>()
        val vtList = ArrayList<Float>()
        val vnList = ArrayList<Float>()
        // Unique (v, vt, vn) combinations -> index.
        val map = HashMap<String, Int>()
        val positions = ArrayList<Float>()
        val uvs = ArrayList<Float>()
        val normals = ArrayList<Float>()
        val indices = ArrayList<Short>()

        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val parts = line.split(Regex("\\s+"))
            when (parts[0]) {
                "v" -> if (parts.size >= 4) {
                    vList.add(parts[1].toFloatOrNull() ?: 0f)
                    vList.add(parts[2].toFloatOrNull() ?: 0f)
                    vList.add(parts[3].toFloatOrNull() ?: 0f)
                }
                "vt" -> if (parts.size >= 3) {
                    vtList.add(parts[1].toFloatOrNull() ?: 0f)
                    vtList.add(parts[2].toFloatOrNull() ?: 0f)
                }
                "vn" -> if (parts.size >= 4) {
                    vnList.add(parts[1].toFloatOrNull() ?: 0f)
                    vnList.add(parts[2].toFloatOrNull() ?: 0f)
                    vnList.add(parts[3].toFloatOrNull() ?: 0f)
                }
                "f" -> {
                    if (parts.size < 4) continue
                    val face = ArrayList<Int>()
                    for (i in 1 until parts.size) {
                        val comps = parts[i].split("/")
                        val vi = (comps[0].toIntOrNull() ?: continue) - 1
                        if (vi < 0 || vi * 3 + 2 >= vList.size) continue
                        val ti = if (comps.size > 1 && comps[1].isNotEmpty()) {
                            (comps[1].toIntOrNull() ?: 0) - 1
                        } else -1
                        val ni = if (comps.size > 2 && comps[2].isNotEmpty()) {
                            (comps[2].toIntOrNull() ?: 0) - 1
                        } else -1
                        val key = "$vi/$ti/$ni"
                        val existing = map[key]
                        val idx = if (existing != null) {
                            existing
                        } else {
                            val newIdx = positions.size / 3
                            map[key] = newIdx
                            positions.add(vList[vi * 3])
                            positions.add(vList[vi * 3 + 1])
                            positions.add(vList[vi * 3 + 2])
                            if (ti >= 0 && ti * 2 + 1 < vtList.size) {
                                uvs.add(vtList[ti * 2])
                                uvs.add(vtList[ti * 2 + 1])
                            } else {
                                // Spherical fallback UV from the vertex position.
                                val x = vList[vi * 3]
                                val y = vList[vi * 3 + 1]
                                val z = vList[vi * 3 + 2]
                                val len = sqrt(x * x + y * y + z * z).coerceAtLeast(0.0001f)
                                uvs.add(0.5f + kotlin.math.atan2(z, x) / (2f * PI.toFloat()))
                                uvs.add(0.5f - kotlin.math.asin((y / len).coerceIn(-1f, 1f)) / PI.toFloat())
                            }
                            if (ni >= 0 && ni * 3 + 2 < vnList.size) {
                                normals.add(vnList[ni * 3])
                                normals.add(vnList[ni * 3 + 1])
                                normals.add(vnList[ni * 3 + 2])
                            } else {
                                normals.add(0f)
                                normals.add(1f)
                                normals.add(0f)
                            }
                            newIdx
                        }
                        face.add(idx)
                    }
                    if (face.size >= 3) {
                        for (i in 1 until face.size - 1) {
                            indices.add(face[0].toShort())
                            indices.add(face[i].toShort())
                            indices.add(face[i + 1].toShort())
                        }
                    }
                }
            }
        }
        if (indices.isEmpty()) return null
        val mesh = ObjMesh(
            positions.toFloatArray(), normals.toFloatArray(), uvs.toFloatArray(),
            indices.toShortArray()
        )
        return normalize(mesh)
    }

    /** Centres the mesh and scales it to fit a unit sphere, recomputing smooth normals. */
    fun normalize(mesh: ObjMesh): ObjMesh {
        val n = mesh.vertexCount
        var cx = 0f
        var cy = 0f
        var cz = 0f
        for (i in 0 until n) {
            cx += mesh.positions[i * 3]
            cy += mesh.positions[i * 3 + 1]
            cz += mesh.positions[i * 3 + 2]
        }
        cx /= n
        cy /= n
        cz /= n
        var maxR = 0.0001f
        for (i in 0 until n) {
            val dx = mesh.positions[i * 3] - cx
            val dy = mesh.positions[i * 3 + 1] - cy
            val dz = mesh.positions[i * 3 + 2] - cz
            val r = sqrt(dx * dx + dy * dy + dz * dz)
            if (r > maxR) maxR = r
        }
        val scale = 1f / maxR
        val pos = FloatArray(n * 3)
        for (i in 0 until n) {
            pos[i * 3] = (mesh.positions[i * 3] - cx) * scale
            pos[i * 3 + 1] = (mesh.positions[i * 3 + 1] - cy) * scale
            pos[i * 3 + 2] = (mesh.positions[i * 3 + 2] - cz) * scale
        }
        // Smooth vertex normals from the triangles.
        val nrm = FloatArray(n * 3)
        val idx = mesh.indices
        var t = 0
        while (t + 2 < idx.size) {
            val a = idx[t].toInt()
            val b = idx[t + 1].toInt()
            val c = idx[t + 2].toInt()
            val ax = pos[a * 3]; val ay = pos[a * 3 + 1]; val az = pos[a * 3 + 2]
            val bx = pos[b * 3]; val by = pos[b * 3 + 1]; val bz = pos[b * 3 + 2]
            val cx2 = pos[c * 3]; val cy2 = pos[c * 3 + 1]; val cz2 = pos[c * 3 + 2]
            val e1x = bx - ax; val e1y = by - ay; val e1z = bz - az
            val e2x = cx2 - ax; val e2y = cy2 - ay; val e2z = cz2 - az
            val nx = e1y * e2z - e1z * e2y
            val ny = e1z * e2x - e1x * e2z
            val nz = e1x * e2y - e1y * e2x
            for (v in intArrayOf(a, b, c)) {
                nrm[v * 3] += nx
                nrm[v * 3 + 1] += ny
                nrm[v * 3 + 2] += nz
            }
            t += 3
        }
        for (i in 0 until n) {
            val len = sqrt(
                nrm[i * 3] * nrm[i * 3] + nrm[i * 3 + 1] * nrm[i * 3 + 1] +
                    nrm[i * 3 + 2] * nrm[i * 3 + 2]
            ).coerceAtLeast(0.0001f)
            nrm[i * 3] /= len
            nrm[i * 3 + 1] /= len
            nrm[i * 3 + 2] /= len
        }
        return ObjMesh(pos, nrm, mesh.uvs, mesh.indices)
    }

    /** Built-in high-poly studio sphere used when no .obj file is loaded. */
    fun buildSampleSphere(segments: Int = 48, rings: Int = 32): ObjMesh {
        val pos = FloatArray((segments + 1) * (rings + 1) * 3)
        val nrm = FloatArray((segments + 1) * (rings + 1) * 3)
        val uv = FloatArray((segments + 1) * (rings + 1) * 2)
        var p = 0
        var u = 0
        for (r in 0..rings) {
            val v = r / rings.toFloat()
            val phi = v * PI.toFloat()
            for (s in 0..segments) {
                val uu = s / segments.toFloat()
                val theta = uu * 2f * PI.toFloat()
                val x = sin(phi) * cos(theta)
                val y = cos(phi)
                val z = sin(phi) * sin(theta)
                pos[p] = x; pos[p + 1] = y; pos[p + 2] = z
                nrm[p] = x; nrm[p + 1] = y; nrm[p + 2] = z
                p += 3
                uv[u] = uu; uv[u + 1] = 1f - v
                u += 2
            }
        }
        val indices = ArrayList<Short>()
        for (r in 0 until rings) {
            for (s in 0 until segments) {
                val a = (r * (segments + 1) + s).toShort()
                val b = ((r + 1) * (segments + 1) + s).toShort()
                val c = ((r + 1) * (segments + 1) + s + 1).toShort()
                val d = (r * (segments + 1) + s + 1).toShort()
                indices.add(a); indices.add(b); indices.add(d)
                indices.add(d); indices.add(b); indices.add(c)
            }
        }
        return ObjMesh(pos, nrm, uv, indices.toShortArray())
    }
}
