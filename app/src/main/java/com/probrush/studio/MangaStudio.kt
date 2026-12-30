package com.probrush.studio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** Manga Studio bitmap generators: page frames, panel slices, speed lines, speech bubbles. */
object MangaStudio {

    const val STYLE_RADIAL = 0
    const val STYLE_PARALLEL = 1
    const val STYLE_FLASH = 2

    const val BUBBLE_OVAL = 0
    const val BUBBLE_THOUGHT = 1
    const val BUBBLE_SHOUT = 2
    const val BUBBLE_NARRATION = 3

    private fun blank(w: Int, h: Int): Bitmap =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)

    private fun inkPaint(stroke: Float): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.BLACK
        strokeWidth = stroke
        strokeJoin = Paint.Join.MITER
        strokeCap = Paint.Cap.ROUND
    }

    private fun fillPaint(color: Int): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        this.color = color
    }

    /** Manga page border: 32 px white margin and a 4 px black frame. */
    fun pageBorder(w: Int, h: Int, margin: Float = 32f, stroke: Float = 4f): Bitmap {
        val bmp = blank(w, h)
        val c = Canvas(bmp)
        val rect = RectF(margin, margin, w - margin, h - margin)
        c.drawRect(rect, fillPaint(Color.WHITE))
        c.drawRect(rect, inkPaint(stroke))
        return bmp
    }

    /**
     * Panel knife: splits the page along the dragged line with a white manga gutter
     * (16 px for a near-horizontal cut, 12 px for a near-vertical one) and black edges.
     */
    fun panelSplit(w: Int, h: Int, x1: Float, y1: Float, x2: Float, y2: Float): Bitmap {
        val bmp = blank(w, h)
        val c = Canvas(bmp)
        val dx = x2 - x1
        val dy = y2 - y1
        val len = hypot(dx, dy)
        if (len < 1f) return bmp
        val nx = -dy / len
        val ny = dx / len
        val horizontal = kotlin.math.abs(dx) >= kotlin.math.abs(dy)
        val gutter = if (horizontal) 16f else 12f
        val half = gutter * 0.5f
        val ext = 4000f
        val ux = dx / len
        val uy = dy / len
        val ax = x1 - ux * ext
        val ay = y1 - uy * ext
        val bx = x2 + ux * ext
        val by = y2 + uy * ext

        val path = Path()
        path.moveTo(ax + nx * half, ay + ny * half)
        path.lineTo(bx + nx * half, by + ny * half)
        path.lineTo(bx - nx * half, by - ny * half)
        path.lineTo(ax - nx * half, ay - ny * half)
        path.close()
        c.drawPath(path, fillPaint(Color.WHITE))

        val edge = inkPaint(4f)
        c.drawLine(ax + nx * half, ay + ny * half, bx + nx * half, by + ny * half, edge)
        c.drawLine(ax - nx * half, ay - ny * half, bx - nx * half, by - ny * half, edge)
        return bmp
    }

    /** Action focus burst / parallel speed lines / dramatic flash. */
    fun speedLines(
        w: Int,
        h: Int,
        style: Int,
        density: Int,
        innerRadius: Float,
        thickness: Float,
        cx: Float,
        cy: Float,
        seed: Int = 7
    ): Bitmap {
        val bmp = blank(w, h)
        val c = Canvas(bmp)
        val rnd = Random(seed)
        val lines = density.coerceIn(20, 200)
        val maxR = hypot(w.toFloat(), h.toFloat())

        if (style == STYLE_PARALLEL) {
            val step = (h.toFloat() / lines).coerceAtLeast(2f)
            var y = 0f
            while (y < h) {
                val len = (w * (0.25f + rnd.nextFloat() * 0.55f))
                val x0 = if (rnd.nextBoolean()) 0f else w - len
                val p = Path()
                val t = thickness.coerceIn(0.5f, 8f)
                p.moveTo(x0, y)
                p.lineTo(x0 + len, y)
                p.lineTo(x0 + len, y + t * (0.4f + rnd.nextFloat()))
                p.lineTo(x0, y + t)
                p.close()
                c.drawPath(p, fillPaint(Color.BLACK))
                y += step * (0.6f + rnd.nextFloat() * 0.8f)
            }
            return bmp
        }

        // Radial / flash: wedges pointing at the focal point.
        val base = if (style == STYLE_FLASH) lines * 2 else lines
        for (i in 0 until base) {
            val a = (i.toFloat() / base) * Math.PI.toFloat() * 2f + rnd.nextFloat() * 0.03f
            val startR = if (style == STYLE_FLASH) {
                innerRadius + rnd.nextFloat() * max(6f, innerRadius * 0.35f)
            } else {
                innerRadius + rnd.nextFloat() * max(8f, innerRadius * 0.5f)
            }
            val endR = maxR * (0.55f + rnd.nextFloat() * 0.6f)
            val t = thickness.coerceIn(0.5f, 10f) * (0.4f + rnd.nextFloat())
            val spread = t / max(startR, 8f)
            val p = Path()
            p.moveTo(cx + cos(a) * startR, cy + sin(a) * startR)
            p.lineTo(cx + cos(a - spread) * endR, cy + sin(a - spread) * endR)
            p.lineTo(cx + cos(a + spread) * endR, cy + sin(a + spread) * endR)
            p.close()
            c.drawPath(p, fillPaint(Color.BLACK))
        }
        if (style == STYLE_FLASH) {
            // Clean white safe zone in the middle of the burst.
            c.drawCircle(cx, cy, innerRadius.coerceAtLeast(4f), fillPaint(Color.WHITE))
        }
        return bmp
    }

    /** Speech bubble with a tail pointer: oval, thought cloud, shout or narration box. */
    fun speechBubble(
        w: Int,
        h: Int,
        style: Int,
        cx: Float,
        cy: Float,
        radius: Float,
        tailX: Float,
        tailY: Float
    ): Bitmap {
        val bmp = blank(w, h)
        val c = Canvas(bmp)
        val white = fillPaint(Color.WHITE)
        val ink = inkPaint(max(3f, radius * 0.035f))
        val r = radius.coerceAtLeast(24f)

        when (style) {
            BUBBLE_NARRATION -> {
                val rect = RectF(cx - r * 1.25f, cy - r * 0.7f, cx + r * 1.25f, cy + r * 0.7f)
                c.drawRect(rect, white)
                c.drawRect(rect, ink)
            }
            BUBBLE_SHOUT -> {
                val path = Path()
                val spikes = 16
                for (i in 0 until spikes * 2) {
                    val a = (i.toFloat() / (spikes * 2)) * Math.PI.toFloat() * 2f
                    val rr = if (i % 2 == 0) r * 1.28f else r * 0.92f
                    val x = cx + cos(a) * rr
                    val y = cy + sin(a) * rr * 0.85f
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
                c.drawPath(path, white)
                c.drawPath(path, ink)
            }
            BUBBLE_THOUGHT -> {
                c.drawCircle(cx, cy, r, white)
                c.drawCircle(cx, cy, r, ink)
                // small thought puffs toward the tail
                var px = cx + (tailX - cx) * 0.62f
                var py = cy + (tailY - cy) * 0.62f
                for (i in 0 until 3) {
                    val pr = r * (0.22f - i * 0.05f)
                    c.drawCircle(px, py, pr, white)
                    c.drawCircle(px, py, pr, ink)
                    px = cx + (tailX - cx) * (0.62f + i * 0.14f)
                    py = cy + (tailY - cy) * (0.62f + i * 0.14f)
                }
            }
            else -> {
                c.drawOval(RectF(cx - r, cy - r * 0.78f, cx + r, cy + r * 0.78f), white)
                c.drawOval(RectF(cx - r, cy - r * 0.78f, cx + r, cy + r * 0.78f), ink)
            }
        }

        // Tail pointer.
        if (style != BUBBLE_NARRATION) {
            val dx = tailX - cx
            val dy = tailY - cy
            val len = hypot(dx, dy).coerceAtLeast(1f)
            val nx = -dy / len
            val ny = dx / len
            val baseHalf = r * 0.22f
            val bx = cx + dx / len * r * 0.75f
            val by = cy + dy / len * r * 0.55f
            val p = Path()
            p.moveTo(bx + nx * baseHalf, by + ny * baseHalf)
            p.lineTo(tailX, tailY)
            p.lineTo(bx - nx * baseHalf, by - ny * baseHalf)
            p.close()
            c.drawPath(p, white)
            c.drawPath(p, ink)
        }
        return bmp
    }

    /** World-space screentone patterns for the Manga brush category. */
    fun screentonePattern(w: Int, h: Int, cell: Int, dotRatio: Float): Bitmap {
        val bmp = blank(w, h)
        val c = Canvas(bmp)
        c.drawColor(Color.BLACK)
        val p = fillPaint(Color.WHITE)
        var y = 0f
        var row = 0
        while (y < h + cell) {
            var x = if (row % 2 == 0) 0f else cell * 0.5f
            while (x < w + cell) {
                c.drawCircle(x, y, cell * 0.5f * dotRatio, p)
                x += cell
            }
            y += cell * 0.866f
            row++
        }
        return bmp
    }

    fun crosshatch(w: Int, h: Int, step: Int): Bitmap {
        val bmp = blank(w, h)
        val c = Canvas(bmp)
        c.drawColor(Color.BLACK)
        val p = inkPaint(1.6f).apply { color = Color.WHITE }
        var x = -h
        while (x < w + h) {
            c.drawLine(x.toFloat(), 0f, x + h.toFloat(), h.toFloat(), p)
            x += step
        }
        var x2 = 0
        while (x2 < w + h) {
            c.drawLine(x2.toFloat(), 0f, x2 - h.toFloat(), h.toFloat(), p)
            x2 += step
        }
        return bmp
    }

    /** Small preview icon for the manga tool bar. */
    fun thumb(bmp: Bitmap, size: Int): Bitmap {
        val out = blank(size, size)
        val c = Canvas(out)
        c.drawBitmap(
            bmp,
            RectF(0f, 0f, bmp.width.toFloat(), bmp.height.toFloat()),
            RectF(0f, 0f, size.toFloat(), size.toFloat()),
            Paint(Paint.FILTER_BITMAP_FLAG)
        )
        return out
    }

    fun clamp(v: Float, lo: Float, hi: Float): Float = min(hi, max(lo, v))
}
