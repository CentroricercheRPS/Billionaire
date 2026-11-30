package dev.billionaire.testing

import com.github.ajalt.mordant.rendering.AnsiLevel
import dev.billionaire.App
import dev.billionaire.core.Color
import dev.billionaire.core.Style
import dev.billionaire.core.TextUtil
import dev.billionaire.core.Theme
import dev.billionaire.render.RenderBackend
import dev.billionaire.render.pixel.BlockGlyphRenderer
import dev.billionaire.render.pixel.FontSet
import dev.billionaire.render.pixel.KittyBackend
import dev.billionaire.render.pixel.PixelPainter
import dev.billionaire.render.text.CellBuffer
import dev.billionaire.render.text.TextBackend
import dev.billionaire.terminal.TerminalOutput
import dev.billionaire.widgets.Widget
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/** A [TerminalOutput] that keeps everything written to it in memory. */
class CapturingOutput : TerminalOutput {
    val buffer = StringBuilder()
    override fun write(s: CharSequence) {
        buffer.append(s)
    }

    override fun flush() {}

    fun take(): String = buffer.toString().also { buffer.setLength(0) }
}

/** Helpers to render a UI without a terminal: for tests, documentation and screenshots. */
object Offscreen {
    fun kittyBackend(cols: Int, rows: Int, cellWidth: Int = 10, cellHeight: Int = 20, out: TerminalOutput = CapturingOutput()) =
        KittyBackend(out, cols, rows, cellWidth, cellHeight)

    fun textBackend(cols: Int, rows: Int, level: AnsiLevel = AnsiLevel.TRUECOLOR, out: TerminalOutput = CapturingOutput()) =
        TextBackend(out, cols, rows, level)

    /** Lays out and paints [root] (or the app's current root) once into [backend]. */
    fun render(app: App, backend: RenderBackend, root: Widget? = null) = app.renderOffscreen(backend, root)

    /**
     * Draws a text-mode frame as an image, the way a terminal would show it (handy to look at the fallback
     * renderer without a terminal).
     */
    fun cellsToImage(buf: CellBuffer, theme: Theme, cellWidth: Int = 10, cellHeight: Int = 20): BufferedImage {
        val img = BufferedImage(buf.cols * cellWidth, buf.rows * cellHeight, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        PixelPainter.applyHints(g)
        val fonts = FontSet(cellWidth, cellHeight, theme.uiFonts, theme.monoFonts)
        for (y in 0 until buf.rows) {
            for (x in 0 until buf.cols) {
                val i = buf.index(x, y)
                val bg = Color(buf.bg[i]).let { if (it.alpha == 0) theme.background else it }
                g.color = java.awt.Color(bg.argb)
                g.fillRect(x * cellWidth, y * cellHeight, cellWidth, cellHeight)
            }
        }
        for (y in 0 until buf.rows) {
            for (x in 0 until buf.cols) {
                val i = buf.index(x, y)
                val s = buf.text[i]
                if (s.isEmpty() || s == " ") continue
                val attr = buf.attr[i]
                var fg = Color(buf.fg[i]).let { if (it.alpha == 0) theme.text else it }
                if (attr and Style.DIM != 0) fg = fg.mix(Color(buf.bg[i]), 0.45)
                g.color = java.awt.Color(fg.argb)
                val px = x * cellWidth
                val py = y * cellHeight
                if (s.length == 1 && BlockGlyphRenderer.draw(g, s[0], px, py, cellWidth, cellHeight)) continue
                val bold = attr and Style.BOLD != 0
                val italic = attr and Style.ITALIC != 0
                val f = fonts.mono(bold, italic).let { if (it.canDisplayUpTo(s) == -1) it else fonts.monoFallback(bold, italic) }
                g.font = f
                val w = TextUtil.width(s).coerceAtLeast(1)
                val adv = f.getStringBounds(s, fonts.frc).width
                g.drawString(s, (px + (w * cellWidth - adv) / 2).toFloat(), (py + fonts.monoBaseline).toFloat())
                if (attr and Style.UNDERLINE != 0) g.fillRect(px, py + fonts.monoBaseline + 2, w * cellWidth, 1)
            }
        }
        g.dispose()
        return img
    }

    fun savePng(image: BufferedImage, file: File) {
        file.parentFile?.mkdirs()
        ImageIO.write(image, "png", file)
    }
}
