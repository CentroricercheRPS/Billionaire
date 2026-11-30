package dev.billionaire.render.text

import com.github.ajalt.mordant.rendering.AnsiLevel
import com.github.ajalt.mordant.rendering.TextColors
import com.github.ajalt.mordant.rendering.TextStyle
import dev.billionaire.core.Color
import dev.billionaire.core.Rect
import dev.billionaire.core.Style
import dev.billionaire.core.Theme
import dev.billionaire.render.ImageCache
import dev.billionaire.render.Painter
import dev.billionaire.render.RenderBackend
import dev.billionaire.terminal.TerminalOutput

/**
 * Fallback renderer for terminals without the kitty graphics protocol: widgets are drawn as characters into
 * a [CellBuffer], and each frame only the cells that changed are written, styled through Mordant (which
 * downsamples the theme colors to the terminal's [ansiLevel]). Terminal I/O goes through JLine.
 */
class TextBackend(
    private val out: TerminalOutput,
    cols: Int,
    rows: Int,
    val ansiLevel: AnsiLevel,
    private val synchronizedOutput: Boolean = false,
) : RenderBackend {
    override val name: String = "text"
    override val graphical: Boolean = false
    override var cols: Int = cols
        private set
    override var rows: Int = rows
        private set

    override val description: String
        get() = "Mordant + JLine · " + when (ansiLevel) {
            AnsiLevel.TRUECOLOR -> "truecolor"
            AnsiLevel.ANSI256 -> "256 colors"
            AnsiLevel.ANSI16 -> "16 colors"
            AnsiLevel.NONE -> "no colors"
        }

    private var front: CellBuffer? = null
    private var back = CellBuffer(this.cols, this.rows)
    private var painter: CellPainter? = null
    private val images = ImageCache()
    private val styles = HashMap<Style, TextStyle>()

    /** The last composed frame (for tests and snapshots). */
    val buffer: CellBuffer get() = back

    override fun resize(cols: Int, rows: Int) {
        if (cols == this.cols && rows == this.rows) return
        this.cols = cols.coerceAtLeast(1)
        this.rows = rows.coerceAtLeast(1)
        back = CellBuffer(this.cols, this.rows)
        front = null
    }

    private var partialFrame = false
    private var lastCaretX = -1
    private var lastCaretY = -1
    override var lastDamage: Rect? = null
        private set

    override fun beginFrame(theme: Theme, caretVisible: Boolean, damage: Rect?): Painter {
        val f = front
        val area = damage?.intersect(Rect(0, 0, cols, rows))
        partialFrame = area != null && f != null && f.cols == cols && f.rows == rows
        lastDamage = if (partialFrame) area else null
        if (partialFrame && area != null && f != null) {
            back.copyFrom(f)
            for (y in area.y until area.bottom) {
                for (x in area.x until area.right) back.put(x, y, " ", 1, theme.text.argb, theme.background.argb, 0)
            }
        } else {
            back.clear(theme.text.argb, theme.background.argb)
        }
        return CellPainter(back, theme, images, if (partialFrame) area else null).also { painter = it }
    }

    override fun endFrame() {
        val p = painter ?: return
        // a partial frame that did not repaint the focused widget keeps the previous caret
        val caretX = if (p.caretX < 0 && partialFrame) lastCaretX else p.caretX
        val caretY = if (p.caretX < 0 && partialFrame) lastCaretY else p.caretY
        lastCaretX = caretX
        lastCaretY = caretY
        val sb = StringBuilder(8192)
        if (synchronizedOutput) sb.append("\u001b[?2026h")
        sb.append("\u001b[?25l")
        val prev = front
        val run = StringBuilder()
        for (y in 0 until rows) {
            var x = 0
            while (x < cols) {
                val i = y * cols + x
                if ((prev != null && prev.same(back, i)) || back.text[i].isEmpty()) {
                    x++
                    continue
                }
                sb.append("\u001b[").append(y + 1).append(';').append(x + 1).append('H')
                val fg = back.fg[i]
                val bg = back.bg[i]
                val attr = back.attr[i]
                run.setLength(0)
                var j = x
                while (j < cols) {
                    val k = y * cols + j
                    if (back.fg[k] != fg || back.bg[k] != bg || back.attr[k] != attr) break
                    if (j > x && prev != null && prev.same(back, k) && unchangedAhead(prev, y, j)) break
                    val t = back.text[k]
                    if (t.isNotEmpty()) run.append(t)
                    j++
                }
                sb.append(style(fg, bg, attr).invoke(run.toString()))
                x = j
            }
        }
        if (caretX >= 0) {
            sb.append("\u001b[").append(caretY + 1).append(';').append(caretX + 1).append('H')
            sb.append("\u001b[5 q\u001b[?25h") // blinking bar cursor
        }
        if (synchronizedOutput) sb.append("\u001b[?2026l")
        out.write(sb)
        out.flush()
        val f = front
        if (f == null || f.cols != cols || f.rows != rows) front = CellBuffer(cols, rows).also { it.copyFrom(back) }
        else f.copyFrom(back)
    }

    /** True when the next few cells are unchanged too, so ending the run saves output. */
    private fun unchangedAhead(prev: CellBuffer, y: Int, x: Int): Boolean {
        val end = minOf(cols, x + 4)
        for (j in x until end) if (!prev.same(back, y * cols + j)) return false
        return true
    }

    private fun style(fg: Int, bg: Int, attr: Int): TextStyle {
        val key = Style.fromAttrs(
            if (Color(fg).alpha == 0) null else Color(fg),
            if (Color(bg).alpha == 0) null else Color(bg),
            attr,
        )
        return styles.getOrPut(key) { mordantStyle(key, ansiLevel) }
    }

    override fun invalidate() {
        front = null
    }

    companion object {
        /** Converts a Billionaire [Style] to a Mordant [TextStyle] with colors downsampled to [level]. */
        fun mordantStyle(s: Style, level: AnsiLevel): TextStyle = TextStyle(
            color = s.fg?.let { TextColors.rgb(it.hex(), level).color },
            bgColor = s.bg?.let { TextColors.rgb(it.hex(), level).color },
            bold = s.bold.takeIf { it },
            italic = s.italic.takeIf { it },
            underline = s.underline.takeIf { it },
            dim = s.dim.takeIf { it },
            strikethrough = s.strikethrough.takeIf { it },
        )
    }
}
