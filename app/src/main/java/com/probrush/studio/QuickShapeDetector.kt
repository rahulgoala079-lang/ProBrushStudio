package com.probrush.studio

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

/** Shapes QuickShape can recognise. */
enum class QuickShapeKind(val banner: String) {
    LINE("Line Created"),
    CIRCLE("Circle Created"),
    ELLIPSE("Ellipse Created"),
    RECTANGLE("Rectangle Created"),
    TRIANGLE("Triangle Created")
}

/** A recognised shape: [kind] plus the snapped outline as flat x,y pairs. */
class QuickShapeResult(
    val kind: QuickShapeKind,
    val points: FloatArray,
    val count: Int
)

/**
 * Recognises a held stroke as a straight line, circle, ellipse, rectangle or triangle
 * and returns a clean geometric outline to redraw.
 *
 * Input is the raw stroke polyline in canvas pixels (x,y pairs).
 */
object QuickShapeDetector {

    private const val CIRCLE_SAMPLES = 56
    private const val RESAMPLE = 64
    private const val CORNER_WINDOW = 2
    private const val CORNER_ANGLE = 0.78f   // ~45 degrees

    fun detect(pts: FloatArray, n: Int): QuickShapeResult? {
        if (n < 4) return null

        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var path = 0f

        var px = pts[0]
        var py = pts[1]
        for (i in 0 until n) {
            val x = pts[i * 2]
            val y = pts[i * 2 + 1]
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
            if (i > 0) path += hypot(x - px, y - py)
            px = x
            py = y
        }

        val w = maxX - minX
        val h = maxY - minY
        val diag = hypot(w, h)
        if (diag < 12f) return null

        val x0 = pts[0]
        val y0 = pts[1]
        val x1 = pts[(n - 1) * 2]
        val y1 = pts[(n - 1) * 2 + 1]
        val chord = hypot(x1 - x0, y1 - y0)

        // ---- straight line -----------------------------------------------------
        if (chord > diag * 0.5f && path < chord * 1.25f) {
            var maxDev = 0f
            val dx = x1 - x0
            val dy = y1 - y0
            for (i in 0 until n) {
                val d = abs((pts[i * 2] - x0) * dy - (pts[i * 2 + 1] - y0) * dx) / chord
                if (d > maxDev) maxDev = d
            }
            if (maxDev < max(4f, chord * 0.06f)) {
                return QuickShapeResult(
                    QuickShapeKind.LINE,
                    floatArrayOf(x0, y0, x1, y1),
                    2
                )
            }
        }

        // ---- closed shape ------------------------------------------------------
        if (chord < diag * 0.30f) {
            val corners = findCorners(pts, n)
            if (corners.size == 4) return rectangle(corners)
            if (corners.size == 3) return triangle(corners)

            val cx = (minX + maxX) * 0.5f
            val cy = (minY + maxY) * 0.5f
            val aspect = w / max(h, 1e-3f)
            return if (aspect in 0.85f..1.18f) {
                circle(cx, cy, (w + h) * 0.25f)
            } else {
                ellipse(cx, cy, w * 0.5f, h * 0.5f)
            }
        }

        return null
    }

    // ---------------------------------------------------------------- shapes

    private fun circle(cx: Float, cy: Float, r: Float): QuickShapeResult {
        val pts = FloatArray((CIRCLE_SAMPLES + 1) * 2)
        for (i in 0..CIRCLE_SAMPLES) {
            val a = i.toDouble() / CIRCLE_SAMPLES * Math.PI * 2.0
            pts[i * 2] = cx + cos(a).toFloat() * r
            pts[i * 2 + 1] = cy + sin(a).toFloat() * r
        }
        return QuickShapeResult(QuickShapeKind.CIRCLE, pts, CIRCLE_SAMPLES + 1)
    }

    private fun ellipse(cx: Float, cy: Float, rx: Float, ry: Float): QuickShapeResult {
        val pts = FloatArray((CIRCLE_SAMPLES + 1) * 2)
        for (i in 0..CIRCLE_SAMPLES) {
            val a = i.toDouble() / CIRCLE_SAMPLES * Math.PI * 2.0
            pts[i * 2] = cx + cos(a).toFloat() * rx
            pts[i * 2 + 1] = cy + sin(a).toFloat() * ry
        }
        return QuickShapeResult(QuickShapeKind.ELLIPSE, pts, CIRCLE_SAMPLES + 1)
    }

    private fun rectangle(corners: FloatArray): QuickShapeResult {
        // Order the four corners around their centre so the outline is not a bow-tie.
        val cx = (corners[0] + corners[2] + corners[4] + corners[6]) * 0.25f
        val cy = (corners[1] + corners[3] + corners[5] + corners[7]) * 0.25f
        val order = (0 until 4).sortedBy { i ->
            atan2((corners[i * 2 + 1] - cy).toDouble(), (corners[i * 2] - cx).toDouble())
        }
        val pts = FloatArray(10)
        for (k in 0 until 4) {
            val i = order[k]
            pts[k * 2] = corners[i * 2]
            pts[k * 2 + 1] = corners[i * 2 + 1]
        }
        pts[8] = pts[0]
        pts[9] = pts[1]
        return QuickShapeResult(QuickShapeKind.RECTANGLE, pts, 5)
    }

    private fun triangle(corners: FloatArray): QuickShapeResult {
        val cx = (corners[0] + corners[2] + corners[4]) / 3f
        val cy = (corners[1] + corners[3] + corners[5]) / 3f
        val order = (0 until 3).sortedBy { i ->
            atan2((corners[i * 2 + 1] - cy).toDouble(), (corners[i * 2] - cx).toDouble())
        }
        val pts = FloatArray(8)
        for (k in 0 until 3) {
            val i = order[k]
            pts[k * 2] = corners[i * 2]
            pts[k * 2 + 1] = corners[i * 2 + 1]
        }
        pts[6] = pts[0]
        pts[7] = pts[1]
        return QuickShapeResult(QuickShapeKind.TRIANGLE, pts, 4)
    }

    // ---------------------------------------------------------------- corners

    /** Resamples the stroke and returns the sharp corner vertices (x,y pairs). */
    private fun findCorners(pts: FloatArray, n: Int): FloatArray {
        // Uniform arc-length resampling.
        val rx = FloatArray(RESAMPLE)
        val ry = FloatArray(RESAMPLE)
        var total = 0f
        for (i in 1 until n) {
            total += hypot(pts[i * 2] - pts[(i - 1) * 2], pts[i * 2 + 1] - pts[(i - 1) * 2 + 1])
        }
        if (total <= 0f) return FloatArray(0)

        val step = total / RESAMPLE
        var seg = 1
        var acc = 0f
        for (s in 0 until RESAMPLE) {
            val target = s * step
            while (seg < n - 1) {
                val segLen = hypot(
                    pts[seg * 2] - pts[(seg - 1) * 2],
                    pts[seg * 2 + 1] - pts[(seg - 1) * 2 + 1]
                )
                if (acc + segLen >= target) break
                acc += segLen
                seg++
            }
            val segLen = hypot(
                pts[seg * 2] - pts[(seg - 1) * 2],
                pts[seg * 2 + 1] - pts[(seg - 1) * 2 + 1]
            )
            val t = if (segLen > 0f) ((target - acc) / segLen).coerceIn(0f, 1f) else 0f
            rx[s] = pts[(seg - 1) * 2] + (pts[seg * 2] - pts[(seg - 1) * 2]) * t
            ry[s] = pts[(seg - 1) * 2 + 1] + (pts[seg * 2 + 1] - pts[(seg - 1) * 2 + 1]) * t
        }

        // Turning angle at every sample.
        val turn = FloatArray(RESAMPLE)
        for (i in 0 until RESAMPLE) {
            val a = (i - CORNER_WINDOW + RESAMPLE) % RESAMPLE
            val b = (i + CORNER_WINDOW) % RESAMPLE
            val ax = rx[i] - rx[a]
            val ay = ry[i] - ry[a]
            val bx = rx[b] - rx[i]
            val by = ry[b] - ry[i]
            val la = hypot(ax, ay)
            val lb = hypot(bx, by)
            if (la > 0.0001f && lb > 0.0001f) {
                val c = ((ax * bx + ay * by) / (la * lb)).coerceIn(-1f, 1f)
                turn[i] = kotlin.math.acos(c)
            }
        }

        // Start scanning at the calmest sample so a corner never straddles the wrap.
        var start = 0
        for (i in 1 until RESAMPLE) if (turn[i] < turn[start]) start = i

        val corners = ArrayList<Float>()
        var k = 0
        while (k < RESAMPLE) {
            val i = (start + k) % RESAMPLE
            if (turn[i] > CORNER_ANGLE) {
                var j = k
                var best = k
                while (j + 1 < RESAMPLE) {
                    val next = (start + j + 1) % RESAMPLE
                    if (turn[next] <= CORNER_ANGLE * 0.6f) break
                    j++
                    val cur = (start + j) % RESAMPLE
                    if (turn[cur] > turn[(start + best) % RESAMPLE]) best = j
                }
                val bi = (start + best) % RESAMPLE
                corners.add(rx[bi])
                corners.add(ry[bi])
                k = j + 1
            } else {
                k++
            }
        }

        return corners.toFloatArray()
    }
}
