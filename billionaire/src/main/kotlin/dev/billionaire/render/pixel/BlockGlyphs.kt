package dev.billionaire.render.pixel

import java.awt.BasicStroke
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Arc2D
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Draws block elements and box-drawing characters procedurally so that they join seamlessly across cells,
 * exactly like a terminal emulator does (fonts rarely line up perfectly once scaled to the cell size).
 * Straight lines and blocks are pixel-snapped and drawn without anti-aliasing so they stay crisp.
 */
internal object BlockGlyphs {
    private const val UP = 0
    private const val RIGHT = 1
    private const val DOWN = 2
    private const val LEFT = 3

    /** Line weights (up, right, down, left): 0 = none, 1 = light, 2 = heavy. */
    private val BOX: Map<Int, IntArray> = mapOf(
        0x2500 to intArrayOf(0, 1, 0, 1), 0x2501 to intArrayOf(0, 2, 0, 2),
        0x2502 to intArrayOf(1, 0, 1, 0), 0x2503 to intArrayOf(2, 0, 2, 0),
        0x250C to intArrayOf(0, 1, 1, 0), 0x250F to intArrayOf(0, 2, 2, 0),
        0x2510 to intArrayOf(0, 0, 1, 1), 0x2513 to intArrayOf(0, 0, 2, 2),
        0x2514 to intArrayOf(1, 1, 0, 0), 0x2517 to intArrayOf(2, 2, 0, 0),
        0x2518 to intArrayOf(1, 0, 0, 1), 0x251B to intArrayOf(2, 0, 0, 2),
        0x251C to intArrayOf(1, 1, 1, 0), 0x2523 to intArrayOf(2, 2, 2, 0),
        0x2524 to intArrayOf(1, 0, 1, 1), 0x252B to intArrayOf(2, 0, 2, 2),
        0x252C to intArrayOf(0, 1, 1, 1), 0x2533 to intArrayOf(0, 2, 2, 2),
        0x2534 to intArrayOf(1, 1, 0, 1), 0x253B to intArrayOf(2, 2, 0, 2),
        0x253C to intArrayOf(1, 1, 1, 1), 0x254B to intArrayOf(2, 2, 2, 2),
        0x2574 to intArrayOf(0, 0, 0, 1), 0x2575 to intArrayOf(1, 0, 0, 0),
        0x2576 to intArrayOf(0, 1, 0, 0), 0x2577 to intArrayOf(0, 0, 1, 0),
        0x2578 to intArrayOf(0, 0, 0, 2), 0x2579 to intArrayOf(2, 0, 0, 0),
        0x257A to intArrayOf(0, 2, 0, 0), 0x257B to intArrayOf(0, 0, 2, 0),
    )

    fun draw(g: Graphics2D, c: Char, x: Int, y: Int, w: Int, h: Int): Boolean {
        val code = c.code
        val weights = BOX[code]
        if (weights == null && code !in 0x2580..0x259F && code !in 0x256D..0x2570) return false
        val aa = g.getRenderingHint(RenderingHints.KEY_ANTIALIASING)
        try {
            when {
                code in 0x2580..0x259F -> {
                    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF)
                    block(g, code, x, y, w, h)
                }
                code in 0x256D..0x2570 -> arc(g, code, x, y, w, h)
                else -> {
                    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF)
                    lines(g, weights!!, x, y, w, h)
                }
            }
        } finally {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, aa)
        }
        return true
    }

    private fun thickness(weight: Int, w: Int) = when (weight) {
        2 -> max(2, (w / 4.5).roundToInt())
        else -> max(1, (w / 9.0).roundToInt())
    }

    private fun lines(g: Graphics2D, wt: IntArray, x: Int, y: Int, w: Int, h: Int) {
        val cx = x + w / 2
        val cy = y + h / 2
        val maxT = thickness(wt.max(), w)
        if (wt[UP] > 0) {
            val t = thickness(wt[UP], w)
            g.fillRect(cx - t / 2, y, t, cy - y + (maxT + 1) / 2)
        }
        if (wt[DOWN] > 0) {
            val t = thickness(wt[DOWN], w)
            val top = cy - maxT / 2
            g.fillRect(cx - t / 2, top, t, y + h - top)
        }
        if (wt[LEFT] > 0) {
            val t = thickness(wt[LEFT], w)
            g.fillRect(x, cy - t / 2, cx - x + (maxT + 1) / 2, t)
        }
        if (wt[RIGHT] > 0) {
            val t = thickness(wt[RIGHT], w)
            val left = cx - maxT / 2
            g.fillRect(left, cy - t / 2, x + w - left, t)
        }
    }

    private fun arc(g: Graphics2D, code: Int, x: Int, y: Int, w: Int, h: Int) {
        val t = thickness(1, w)
        val cx = x + w / 2
        val cy = y + h / 2
        // centers of the line pixels, so that the arc meets the straight (pixel-snapped) neighbours exactly
        val lx = cx - t / 2 + t / 2.0
        val ly = cy - t / 2 + t / 2.0
        val oldStroke = g.stroke
        g.stroke = BasicStroke(t.toFloat(), BasicStroke.CAP_BUTT, BasicStroke.JOIN_ROUND)
        when (code) {
            0x256D -> { // ╭ right + down
                val r = x + w - lx
                g.draw(Arc2D.Double(lx, ly, 2 * r, 2 * r, 90.0, 90.0, Arc2D.OPEN))
                stub(g, cx - t / 2, (ly + r).toInt(), t, y + h)
            }
            0x256E -> { // ╮ left + down
                val r = lx - x
                g.draw(Arc2D.Double(lx - 2 * r, ly, 2 * r, 2 * r, 0.0, 90.0, Arc2D.OPEN))
                stub(g, cx - t / 2, (ly + r).toInt(), t, y + h)
            }
            0x256F -> { // ╯ up + left
                val r = lx - x
                g.draw(Arc2D.Double(lx - 2 * r, ly - 2 * r, 2 * r, 2 * r, 270.0, 90.0, Arc2D.OPEN))
                stub(g, cx - t / 2, y, t, (ly - r).toInt() + 1)
            }
            else -> { // ╰ up + right
                val r = x + w - lx
                g.draw(Arc2D.Double(lx, ly - 2 * r, 2 * r, 2 * r, 180.0, 90.0, Arc2D.OPEN))
                stub(g, cx - t / 2, y, t, (ly - r).toInt() + 1)
            }
        }
        g.stroke = oldStroke
    }

    /** Vertical line segment from [y0] to [y1] (exclusive), pixel snapped. */
    private fun stub(g: Graphics2D, x: Int, y0: Int, t: Int, y1: Int) {
        if (y1 <= y0) return
        val aa = g.getRenderingHint(RenderingHints.KEY_ANTIALIASING)
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF)
        g.fillRect(x, y0, t, y1 - y0)
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, aa)
    }

    private fun block(g: Graphics2D, code: Int, x: Int, y: Int, w: Int, h: Int) {
        fun rect(fx: Double, fy: Double, fw: Double, fh: Double) {
            val x0 = x + (fx * w).roundToInt()
            val y0 = y + (fy * h).roundToInt()
            val x1 = x + ((fx + fw) * w).roundToInt()
            val y1 = y + ((fy + fh) * h).roundToInt()
            if (x1 > x0 && y1 > y0) g.fillRect(x0, y0, x1 - x0, y1 - y0)
        }
        when (code) {
            0x2580 -> rect(0.0, 0.0, 1.0, 0.5)
            in 0x2581..0x2588 -> {
                val f = (code - 0x2580) / 8.0
                rect(0.0, 1.0 - f, 1.0, f)
            }
            in 0x2589..0x258F -> {
                val f = (0x2590 - code) / 8.0
                rect(0.0, 0.0, f, 1.0)
            }
            0x2590 -> rect(0.5, 0.0, 0.5, 1.0)
            0x2591, 0x2592, 0x2593 -> {
                val old = g.color
                val alpha = when (code) {
                    0x2591 -> 64
                    0x2592 -> 128
                    else -> 192
                }
                g.color = java.awt.Color(old.red, old.green, old.blue, alpha)
                rect(0.0, 0.0, 1.0, 1.0)
                g.color = old
            }
            0x2594 -> rect(0.0, 0.0, 1.0, 1.0 / 8)
            0x2595 -> rect(7.0 / 8, 0.0, 1.0 / 8, 1.0)
            else -> {
                val bits = when (code) {
                    0x2596 -> 4
                    0x2597 -> 8
                    0x2598 -> 1
                    0x2599 -> 13
                    0x259A -> 9
                    0x259B -> 7
                    0x259C -> 11
                    0x259D -> 2
                    0x259E -> 6
                    else -> 14
                }
                if (bits and 1 != 0) rect(0.0, 0.0, 0.5, 0.5)
                if (bits and 2 != 0) rect(0.5, 0.0, 0.5, 0.5)
                if (bits and 4 != 0) rect(0.0, 0.5, 0.5, 0.5)
                if (bits and 8 != 0) rect(0.5, 0.5, 0.5, 0.5)
            }
        }
    }
}
