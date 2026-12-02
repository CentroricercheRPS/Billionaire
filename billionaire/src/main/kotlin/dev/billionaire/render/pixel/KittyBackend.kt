package dev.billionaire.render.pixel

import dev.billionaire.core.CellSizeReply
import dev.billionaire.core.InBandResizeReply
import dev.billionaire.core.Rect
import dev.billionaire.core.TerminalReply
import dev.billionaire.core.Theme
import dev.billionaire.core.WindowPixelsReply
import dev.billionaire.render.Painter
import dev.billionaire.render.RenderBackend
import dev.billionaire.terminal.TerminalOutput
import java.awt.image.DataBufferInt
import java.util.Arrays
import kotlin.random.Random

/**
 * Renders the UI as pixels and shows it through the kitty graphics protocol.
 *
 * The whole screen is painted into a frame buffer; the buffer is split into tiles of [tileCols]×[tileRows]
 * cells and only the tiles whose pixels changed since the previous frame are re-transmitted. Each tile is
 * an image with a stable id, so re-sending it replaces the old one in place. Frames are wrapped in
 * synchronized-update mode (2026) so the terminal never shows a half-updated screen.
 */
class KittyBackend(
    private val out: TerminalOutput,
    cols: Int,
    rows: Int,
    cellWidth: Int,
    cellHeight: Int,
    private val synchronizedOutput: Boolean = true,
    private val tileCols: Int = 16,
    private val tileRows: Int = 4,
) : RenderBackend {
    override val name: String = "kitty"
    override val graphical: Boolean = true

    override var cols: Int = cols
        private set
    override var rows: Int = rows
        private set
    var cellWidth: Int = cellWidth.coerceAtLeast(2)
        private set
    var cellHeight: Int = cellHeight.coerceAtLeast(4)
        private set

    override val description: String
        get() = "kitty graphics · ${cellWidth}×${cellHeight}px cells"

    /** Statistics of the last frame (useful for debugging / the demo status bar). */
    var lastTilesSent: Int = 0
        private set
    var lastBytesSent: Int = 0
        private set

    private val surface = PixelSurface()
    private val encoder = KittyGraphics()
    private var previous: IntArray? = null
    private var liveTiles = 0
    private val idBase = 0x10000000 + Random.nextInt(0x0800) * 0x10000

    /** The current frame buffer (after [endFrame]); mainly for tests and snapshots. */
    val frameBuffer get() = surface.image

    override fun resize(cols: Int, rows: Int) {
        if (cols == this.cols && rows == this.rows) return
        this.cols = cols.coerceAtLeast(1)
        this.rows = rows.coerceAtLeast(1)
        previous = null
    }

    override fun handleReply(reply: TerminalReply): Boolean = when (reply) {
        is CellSizeReply -> setCellSize(reply.widthPx, reply.heightPx)
        is WindowPixelsReply -> setCellSize(reply.widthPx / cols, reply.heightPx / rows)
        is InBandResizeReply -> {
            resize(reply.cols, reply.rows)
            setCellSize(reply.widthPx / reply.cols.coerceAtLeast(1), reply.heightPx / reply.rows.coerceAtLeast(1))
            true
        }
        else -> false
    }

    private fun setCellSize(w: Int, h: Int): Boolean {
        if (w < 2 || h < 4 || (w == cellWidth && h == cellHeight)) return false
        cellWidth = w
        cellHeight = h
        previous = null
        return true
    }

    private var frameDamage: Rect? = null
    override val lastDamage: Rect? get() = frameDamage

    override fun beginFrame(theme: Theme, caretVisible: Boolean, damage: Rect?): Painter {
        val usable = damage?.takeIf { previous != null }?.intersect(Rect(0, 0, cols, rows))
        val (painter, applied) = surface.begin(cols, rows, cellWidth, cellHeight, theme, caretVisible, usable)
        frameDamage = applied
        return painter
    }

    override fun endFrame() {
        surface.end()
        val img = surface.image ?: return
        val pixels = (img.raster.dataBuffer as DataBufferInt).data
        val stride = img.width
        val prev = previous?.takeIf { it.size == pixels.size }
        val damage = if (prev == null) null else frameDamage
        val sb = StringBuilder(1 shl 16)
        if (synchronizedOutput) sb.append("\u001b[?2026h")
        val tilesX = (cols + tileCols - 1) / tileCols
        val tilesY = (rows + tileRows - 1) / tileRows
        var sent = 0
        for (ty in 0 until tilesY) {
            for (tx in 0 until tilesX) {
                val col = tx * tileCols
                val row = ty * tileRows
                val nc = minOf(tileCols, cols - col)
                val nr = minOf(tileRows, rows - row)
                if (damage != null && !damage.intersects(Rect(col, row, nc, nr))) continue
                val px0 = col * cellWidth
                val py0 = row * cellHeight
                val pw = nc * cellWidth
                val ph = nr * cellHeight
                if (prev != null && !changed(pixels, prev, stride, px0, py0, pw, ph)) continue
                encoder.placeRegion(sb, idBase + ty * tilesX + tx, col, row, nc, nr, pixels, stride, px0, py0, pw, ph)
                sent++
            }
        }
        val total = tilesX * tilesY
        for (k in total until liveTiles) sb.append(KittyGraphics.delete(idBase + k))
        liveTiles = total
        if (synchronizedOutput) sb.append("\u001b[?2026l")
        lastTilesSent = sent
        lastBytesSent = sb.length
        if (sent > 0) {
            out.write(sb)
            out.flush()
        }
        when {
            prev == null -> previous = pixels.copyOf()
            damage == null -> System.arraycopy(pixels, 0, prev, 0, pixels.size)
            else -> {
                val x0 = damage.x * cellWidth
                val w = damage.width * cellWidth
                for (y in damage.y * cellHeight until damage.bottom * cellHeight) {
                    System.arraycopy(pixels, y * stride + x0, prev, y * stride + x0, w)
                }
            }
        }
    }

    private fun changed(a: IntArray, b: IntArray, stride: Int, x0: Int, y0: Int, w: Int, h: Int): Boolean {
        for (y in y0 until y0 + h) {
            val off = y * stride + x0
            if (Arrays.equals(a, off, off + w, b, off, off + w)) continue
            // Java2D leaves the unused top byte of TYPE_INT_RGB pixels in varying states: only RGB matters
            for (i in off until off + w) if ((a[i] xor b[i]) and 0xFFFFFF != 0) return true
        }
        return false
    }

    override fun invalidate() {
        previous = null
    }

    override fun shutdown() {
        if (liveTiles == 0) return
        val sb = StringBuilder()
        for (k in 0 until liveTiles) sb.append(KittyGraphics.delete(idBase + k))
        liveTiles = 0
        out.write(sb)
        out.flush()
    }
}
