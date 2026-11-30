package dev.billionaire.core

import org.jline.utils.WCWidth

/** Cell-width aware string helpers (wide CJK characters take two cells, combining marks zero). */
object TextUtil {
    fun cpWidth(cp: Int): Int = when {
        cp < 0x20 || cp == 0x7F -> 0
        cp < 0x7F -> 1
        else -> WCWidth.wcwidth(cp).let { if (it < 0) 1 else it }
    }

    fun width(s: CharSequence): Int = width(s, 0, s.length)

    fun width(s: CharSequence, start: Int, end: Int): Int {
        var w = 0
        var i = start
        while (i < end) {
            val cp = Character.codePointAt(s, i)
            w += cpWidth(cp)
            i += Character.charCount(cp)
        }
        return w
    }

    /** Index of the next grapheme boundary after [i] (code point plus any following combining marks). */
    fun nextIndex(s: CharSequence, i: Int): Int {
        if (i >= s.length) return s.length
        var j = i + Character.charCount(Character.codePointAt(s, i))
        while (j < s.length) {
            val cp = Character.codePointAt(s, j)
            if (cpWidth(cp) != 0 || cp < 0x20) break
            j += Character.charCount(cp)
        }
        return j
    }

    /** Index of the previous grapheme boundary before [i]. */
    fun prevIndex(s: CharSequence, i: Int): Int {
        if (i <= 0) return 0
        var j = i
        while (j > 0) {
            val cp = Character.codePointBefore(s, j)
            j -= Character.charCount(cp)
            if (cpWidth(cp) != 0 || cp < 0x20) break
        }
        return j
    }

    /**
     * The string index whose display column is closest to [col] (rounding to the nearest boundary when
     * [round] is true, otherwise the boundary at or before [col]).
     */
    fun indexAtColumn(s: CharSequence, col: Double, round: Boolean = true): Int {
        if (col <= 0) return 0
        var i = 0
        var w = 0
        while (i < s.length) {
            val next = nextIndex(s, i)
            val cw = width(s, i, next)
            val boundary = if (round) w + cw / 2.0 else (w + cw).toDouble()
            if (col < boundary) return i
            w += cw
            i = next
        }
        return s.length
    }

    /** Truncates [s] to at most [maxWidth] cells, adding an ellipsis when something was cut. */
    fun truncate(s: String, maxWidth: Int, ellipsis: String = "…"): String {
        if (maxWidth <= 0) return ""
        if (width(s) <= maxWidth) return s
        val ew = width(ellipsis)
        val sb = StringBuilder()
        var w = 0
        var i = 0
        while (i < s.length) {
            val next = nextIndex(s, i)
            val cw = width(s, i, next)
            if (w + cw > maxWidth - ew) break
            sb.append(s, i, next)
            w += cw
            i = next
        }
        return sb.append(ellipsis).toString()
    }

    /** Takes the substring that is visible between display columns [from] and `from + maxWidth`. */
    fun slice(s: CharSequence, from: Int, maxWidth: Int): String {
        val sb = StringBuilder()
        var w = 0
        var i = 0
        while (i < s.length) {
            val next = nextIndex(s, i)
            val cw = width(s, i, next)
            if (w >= from && w + cw <= from + maxWidth) sb.append(s, i, next)
            else if (w < from && w + cw > from) sb.append(" ".repeat(w + cw - from)) // half of a wide char
            w += cw
            if (w >= from + maxWidth) break
            i = next
        }
        return sb.toString()
    }

    /** Word-wraps [text] (which may contain newlines) to [width] cells. */
    fun wrap(text: String, width: Int): List<String> {
        if (width <= 0) return text.split('\n')
        val out = ArrayList<String>()
        for (para in text.split('\n')) {
            if (para.isEmpty()) {
                out += ""
                continue
            }
            var line = StringBuilder()
            var lineW = 0
            for (word in para.split(' ')) {
                val ww = width(word)
                if (lineW > 0 && lineW + 1 + ww > width) {
                    out += line.toString()
                    line = StringBuilder()
                    lineW = 0
                }
                if (ww > width) {
                    // hard-break very long words
                    var i = 0
                    while (i < word.length) {
                        val next = nextIndex(word, i)
                        val cw = width(word, i, next)
                        if (lineW + cw > width) {
                            out += line.toString()
                            line = StringBuilder()
                            lineW = 0
                        }
                        line.append(word, i, next)
                        lineW += cw
                        i = next
                    }
                    continue
                }
                if (lineW > 0) {
                    line.append(' ')
                    lineW++
                }
                line.append(word)
                lineW += ww
            }
            out += line.toString()
        }
        return out
    }

    fun isWordChar(cp: Int): Boolean = Character.isLetterOrDigit(cp) || cp == '_'.code

    /** Start of the word at or before [i] (used for Ctrl+Left and double-click selection). */
    fun wordStart(s: CharSequence, i: Int): Int {
        var j = i
        while (j > 0 && !isWordChar(Character.codePointBefore(s, j))) j = prevIndex(s, j)
        while (j > 0 && isWordChar(Character.codePointBefore(s, j))) j = prevIndex(s, j)
        return j
    }

    /** End of the word at or after [i] (used for Ctrl+Right and double-click selection). */
    fun wordEnd(s: CharSequence, i: Int): Int {
        var j = i
        while (j < s.length && !isWordChar(Character.codePointAt(s, j))) j = nextIndex(s, j)
        while (j < s.length && isWordChar(Character.codePointAt(s, j))) j = nextIndex(s, j)
        return j
    }

    /** Range of the word containing index [i] (or of the single grapheme there when it is not a word char). */
    fun wordAt(s: CharSequence, i: Int): Pair<Int, Int> {
        if (i >= s.length) return s.length to s.length
        if (!isWordChar(Character.codePointAt(s, i))) return i to nextIndex(s, i)
        var start = i
        while (start > 0 && isWordChar(Character.codePointBefore(s, start))) start = prevIndex(s, start)
        var end = i
        while (end < s.length && isWordChar(Character.codePointAt(s, end))) end = nextIndex(s, end)
        return start to end
    }

    /** Replaces tabs with spaces and drops other control characters (except newlines). */
    fun sanitize(s: String, tabWidth: Int = 4): String {
        if (s.none { it < ' ' || it == '\u007f' }) return s
        val sb = StringBuilder(s.length)
        for (c in s) {
            when {
                c == '\t' -> sb.append(" ".repeat(tabWidth))
                c == '\n' -> sb.append(c)
                c == '\r' -> {}
                c < ' ' || c == '\u007f' -> {}
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }
}
