package com.probrush.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Manga panel layout: a list of panel polygons (starting with the page frame) that can
 * be split by the knife an unlimited number of times. Every cut carves a 16 px white
 * gutter (±8 px around the cut line) so `+` and `T` intersections merge cleanly with
 * no overlapping black cross-lines; the borders are re-rendered from the polygons.
 */
class MangaPanelTool(private val w: Int, private val h: Int) {

    companion object {
        const val GUTTER = 16f
        private const val MIN_AREA = 900f
        private const val SNAP_DEGREES = 8f
    }

    val panels: MutableList<MutableList<PointF>> = ArrayList()

    init {
        resetPageBorder()
    }

    private fun pageFrame(): MutableList<PointF> {
        val m = 32f
        return mutableListOf(
            PointF(m, m), PointF(w - m, m), PointF(w - m, h - m), PointF(m, h - m)
        )
    }

    /** Resets the page to a single outer frame panel. */
    fun resetPageBorder() {
        panels.clear()
        panels.add(pageFrame())
    }

    /** Adds the page frame panel again if it is missing (e.g. after clearing). */
    fun ensureFrame() {
        if (panels.isEmpty()) panels.add(pageFrame())
    }

    /**
     * Knife cut from (x1, y1) to (x2, y2). Near-horizontal (< 8°) and near-vertical
     * cuts snap to exact 0° / 90°. Returns true when at least one panel was split.
     */
    fun cut(x1: Float, y1: Float, x2: Float, y2: Float): Boolean {
        var ax = x1
        var ay = y1
        var bx = x2
        var by = y2
        val dx = bx - ax
        val dy = by - ay
        val len = hypot(dx, dy)
        if (len < 12f) return false

        // Snap near-horizontal / near-vertical knife drags to razor-straight cuts.
        val angle = Math.toDegrees(kotlin.math.atan2(dy, dx).toDouble()).toFloat()
        val absAngle = abs(angle)
        if (absAngle <= SNAP_DEGREES || absAngle >= 180f - SNAP_DEGREES) {
            val mid = (ay + by) * 0.5f
            ay = mid
            by = mid
        } else if (abs(absAngle - 90f) <= SNAP_DEGREES) {
            val mid = (ax + bx) * 0.5f
            ax = mid
            bx = mid
        }

        val nx = -(by - ay)
        val ny = (bx - ax)
        val nl = hypot(nx, ny)
        if (nl < 0.001f) return false
        val ux = nx / nl
        val uy = ny / nl
        val half = GUTTER * 0.5f

        var changed = false
        val next = ArrayList<MutableList<PointF>>(panels.size + 4)
        for (poly in panels) {
            // Half A keeps d <= -8, half B keeps d >= +8 (negated normal, same limit).
            val a = clip(poly, ax, ay, ux, uy, -half)
            val b = clip(poly, ax, ay, -ux, -uy, -half)
            if (a.size >= 3 && b.size >= 3 && area(a) > MIN_AREA && area(b) > MIN_AREA) {
                next.add(a)
                next.add(b)
                changed = true
            } else {
                next.add(poly)
            }
        }
        if (changed) {
            panels.clear()
            panels.addAll(next)
        }
        return changed
    }

    /** Sutherland-Hodgman clip against the half-plane signedDistance <= limit. */
    private fun clip(
        poly: List<PointF>, ax: Float, ay: Float, nx: Float, ny: Float, limit: Float
    ): MutableList<PointF> {
        val out = ArrayList<PointF>()
        val n = poly.size
        for (i in 0 until n) {
            val cur = poly[i]
            val nxt = poly[(i + 1) % n]
            val dc = (cur.x - ax) * nx + (cur.y - ay) * ny
            val dn = (nxt.x - ax) * nx + (nxt.y - ay) * ny
            val cin = dc <= limit
            val nin = dn <= limit
            if (cin) out.add(PointF(cur.x, cur.y))
            if (cin != nin) {
                val denom = dn - dc
                if (abs(denom) > 0.0001f) {
                    val t = (limit - dc) / denom
                    out.add(PointF(cur.x + (nxt.x - cur.x) * t, cur.y + (nxt.y - cur.y) * t))
                }
            }
        }
        return out
    }

    private fun area(poly: List<PointF>): Float {
        var sum = 0f
        val n = poly.size
        for (i in 0 until n) {
            val a = poly[i]
            val b = poly[(i + 1) % n]
            sum += a.x * b.y - b.x * a.y
        }
        return abs(sum) * 0.5f
    }

    /** Renders every panel: white fill, crisp 4 px black ink border, gutters stay clear. */
    fun render(): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.BLACK
            strokeWidth = 4f
            strokeJoin = Paint.Join.MITER
        }
        for (poly in panels) {
            if (poly.size < 3) continue
            val path = Path()
            path.moveTo(poly[0].x, poly[0].y)
            for (i in 1 until poly.size) path.lineTo(poly[i].x, poly[i].y)
            path.close()
            // Transparent interior: only the 4 px black ink border is drawn, so the
            // artwork below shows through and the 16 px gutters stay clean.
            c.drawPath(path, ink)
        }
        return bmp
    }
}
