package dev.billionaire.render.text

import dev.billionaire.core.Color

/**
 * A grid of character cells. Wide characters occupy two cells: the left one holds the text, the right one
 * holds an empty string (continuation marker). Colors are ARGB ints; alpha 0 means "terminal default".
 */
class CellBuffer(val cols: Int, val rows: Int) {
    val size = cols * rows
    val text = Array(size) { " " }
    val fg = IntArray(size)
    val bg = IntArray(size)
    val attr = IntArray(size)

    fun index(x: Int, y: Int) = y * cols + x
    fun inBounds(x: Int, y: Int) = x in 0 until cols && y in 0 until rows

    fun clear(fgColor: Int, bgColor: Int) {
        text.fill(" ")
        fg.fill(fgColor)
        bg.fill(bgColor)
        attr.fill(0)
    }

    /** Writes a grapheme of display width [w] (1 or 2). A null [bgColor] keeps the current background. */
    fun put(x: Int, y: Int, s: String, w: Int, fgColor: Int, bgColor: Int?, attrs: Int) {
        if (!inBounds(x, y)) return
        val i = index(x, y)
        if (text[i].isEmpty() && x > 0) text[i - 1] = " " // overwriting the right half of a wide char
        if (x + 1 < cols && text[i + 1].isEmpty()) text[i + 1] = " " // overwriting the left half
        if (w == 2 && x + 1 >= cols) {
            text[i] = " "
            fg[i] = fgColor
            if (bgColor != null) bg[i] = bgColor
            attr[i] = attrs
            return
        }
        text[i] = s
        fg[i] = fgColor
        if (bgColor != null) bg[i] = bgColor
        attr[i] = attrs
        if (w == 2) {
            val j = i + 1
            if (x + 2 < cols && text[j + 1].isEmpty()) text[j + 1] = " "
            text[j] = ""
            fg[j] = fgColor
            if (bgColor != null) bg[j] = bgColor
            attr[j] = attrs
        }
    }

    /** Appends a zero-width combining mark to the cell at ([x], [y]). */
    fun appendCombining(x: Int, y: Int, s: String) {
        if (!inBounds(x, y)) return
        val i = index(x, y)
        if (text[i].isNotEmpty()) text[i] = text[i] + s
    }

    fun shade(x: Int, y: Int, amount: Double) {
        if (!inBounds(x, y)) return
        val i = index(x, y)
        fg[i] = Color(fg[i]).darken(amount).argb
        bg[i] = Color(bg[i]).darken(amount).argb
    }

    fun same(other: CellBuffer, i: Int): Boolean =
        text[i] == other.text[i] && fg[i] == other.fg[i] && bg[i] == other.bg[i] && attr[i] == other.attr[i]

    fun copyFrom(o: CellBuffer) {
        System.arraycopy(o.text, 0, text, 0, size)
        System.arraycopy(o.fg, 0, fg, 0, size)
        System.arraycopy(o.bg, 0, bg, 0, size)
        System.arraycopy(o.attr, 0, attr, 0, size)
    }

    /** The characters only, one line per row (handy for tests and snapshots). */
    fun toPlainText(): String = buildString {
        for (y in 0 until rows) {
            for (x in 0 until cols) append(text[index(x, y)])
            if (y < rows - 1) append('\n')
        }
    }
}
