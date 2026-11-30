package dev.billionaire.widgets

import dev.billionaire.core.Key
import dev.billionaire.core.KeyEvent
import dev.billionaire.core.MouseAction
import dev.billionaire.core.MouseButton
import dev.billionaire.core.MouseEvent
import dev.billionaire.core.Rect
import dev.billionaire.core.Size
import dev.billionaire.core.Style
import dev.billionaire.core.TextUtil
import dev.billionaire.render.ControlState
import dev.billionaire.render.Painter
import dev.billionaire.render.ScrollMetrics
import kotlin.math.floor
import kotlin.math.max

/**
 * Multi-line, scrollable text editor (or viewer when [editable] is false): selection with keyboard and mouse,
 * clipboard, undo/redo, auto-indent, optional line numbers, mouse wheel and a draggable scrollbar.
 */
class TextArea(text: String = "") : Widget() {
    private val lines = arrayListOf(StringBuilder())

    var editable: Boolean = true
    var lineNumbers: Boolean = false
        set(value) {
            field = value
            repaint()
        }
    var title: String? = null
        set(value) {
            field = value
            repaint()
        }

    /** When true, Tab inserts spaces instead of moving the focus. */
    var tabInserts: Boolean = false
    var tabSize: Int = 4

    /** Keep the last line visible when text is appended (log views). */
    var followTail: Boolean = false

    /** Oldest lines are dropped beyond this limit (useful for logs). */
    var maxLines: Int = Int.MAX_VALUE

    var onChange: ((TextArea) -> Unit)? = null
    var onCursorMove: ((line: Int, column: Int) -> Unit)? = null

    var cursorLine: Int = 0
        private set
    var cursorCol: Int = 0
        private set
    private var anchorLine = -1
    private var anchorCol = 0
    private var preferredX = -1
    var scrollX: Int = 0
        private set
    var scrollY: Int = 0
        private set

    private data class Snapshot(val text: String, val line: Int, val col: Int)
    private enum class EditKind { None, Typing, Deleting, Other }

    private val undoStack = ArrayDeque<Snapshot>()
    private val redoStack = ArrayDeque<Snapshot>()
    private var lastEdit = EditKind.None

    private var draggingThumb = false
    private var thumbGrab = 0.0
    private var selecting = false
    private var scrollbarHover = false

    init {
        width = Dim.Fill()
        height = Dim.Fill()
        setLines(text)
    }

    override val focusable: Boolean get() = true
    override val wantsCaret: Boolean get() = true

    var text: String
        get() = lines.joinToString("\n")
        set(value) {
            setLines(value)
            cursorLine = 0
            cursorCol = 0
            anchorLine = -1
            scrollX = 0
            scrollY = 0
            undoStack.clear()
            redoStack.clear()
            lastEdit = EditKind.None
            if (followTail) scrollToEnd()
            repaint()
        }

    val lineCount: Int get() = lines.size

    fun line(i: Int): String = lines[i].toString()

    private fun setLines(value: String) {
        lines.clear()
        for (l in TextUtil.sanitize(value, tabSize).split('\n')) lines += StringBuilder(l)
    }

    /** Appends text at the end (without moving the cursor); handy for logs. */
    fun append(s: String) {
        val atEnd = scrollY >= maxScrollY()
        val parts = TextUtil.sanitize(s, tabSize).split('\n')
        lines.last().append(parts[0])
        for (k in 1 until parts.size) lines += StringBuilder(parts[k])
        if (lines.size > maxLines) {
            val drop = lines.size - maxLines
            repeat(drop) { lines.removeAt(0) }
            cursorLine = (cursorLine - drop).coerceAtLeast(0)
            if (anchorLine >= 0) anchorLine = (anchorLine - drop).coerceAtLeast(0)
            scrollY = (scrollY - drop).coerceAtLeast(0)
            clampCursor()
        }
        if (followTail || atEnd) scrollToEnd()
        repaint()
    }

    fun appendLine(s: String) {
        if (lines.size == 1 && lines[0].isEmpty()) append(s) else append("\n" + s)
    }

    fun scrollToEnd() {
        scrollY = maxScrollY()
    }

    private fun clampCursor() {
        cursorLine = cursorLine.coerceIn(0, lines.size - 1)
        cursorCol = cursorCol.coerceIn(0, lines[cursorLine].length)
    }

    // ------------------------------------------------------------------ geometry

    private val inner: Rect get() = bounds.inset(1)
    private val gutterWidth: Int get() = if (lineNumbers) max(3, lines.size.toString().length) + 1 else 0
    private val textRect: Rect
        get() {
            val r = inner
            return Rect(r.x + gutterWidth, r.y, max(0, r.width - gutterWidth), r.height)
        }
    private val vTrack: Rect get() = Rect(bounds.right - 1, bounds.y + 1, 1, max(0, bounds.height - 2))

    private fun viewHeight() = max(1, textRect.height)
    private fun maxScrollY() = max(0, lines.size - viewHeight())
    private fun vMetrics() = ScrollMetrics(lines.size, textRect.height, scrollY)

    private fun colOf(line: CharSequence, index: Int) = TextUtil.width(line, 0, index.coerceAtMost(line.length))

    override fun measure(maxWidth: Int, maxHeight: Int) = Size(20, 5)

    // ------------------------------------------------------------------ painting

    override fun paint(p: Painter) {
        p.frame(bounds, title, controlState())
        val tr = textRect
        if (tr.isEmpty) return
        scrollY = scrollY.coerceIn(0, maxScrollY())
        val theme = p.theme
        val sel = selection()
        if (lineNumbers) {
            for (row in 0 until tr.height) {
                val ln = scrollY + row
                if (ln >= lines.size) break
                val num = (ln + 1).toString().padStart(gutterWidth - 1)
                val current = ln == cursorLine && isFocused
                p.text(inner.x, tr.y + row, num, Style(fg = if (current) theme.text else theme.textMuted.mix(theme.surfaceAlt, 0.25)))
            }
        }
        if (isFocused && sel == null && editable) {
            val cy = cursorLine - scrollY
            if (cy in 0 until tr.height) p.highlight(Rect(tr.x, tr.y + cy, tr.width, 1), theme.hover)
        }
        for (row in 0 until tr.height) {
            val ln = scrollY + row
            if (ln >= lines.size) break
            val line = lines[ln]
            if (sel != null && ln >= sel.l0 && ln <= sel.l1) {
                val start = if (ln == sel.l0) colOf(line, sel.c0) else 0
                val end = if (ln == sel.l1) colOf(line, sel.c1) else TextUtil.width(line) + 1
                val x0 = (start - scrollX).coerceAtLeast(0)
                val x1 = (end - scrollX).coerceAtMost(tr.width)
                if (x1 > x0) p.highlight(Rect(tr.x + x0, tr.y + row, x1 - x0, 1), if (isFocused) theme.selection else theme.selectionInactive)
            }
            val visible = TextUtil.slice(line, scrollX, tr.width)
            if (visible.isNotEmpty()) p.text(tr.x, tr.y + row, visible, Style(fg = theme.text))
        }
        if (isFocused) {
            val cy = cursorLine - scrollY
            val cx = colOf(lines[cursorLine], cursorCol) - scrollX
            if (cy in 0 until tr.height && cx in 0..tr.width) p.caret(tr.x + cx, tr.y + cy)
        }
        p.scrollbar(vTrack, true, vMetrics(), ControlState(hovered = scrollbarHover, pressed = draggingThumb))
    }

    // ------------------------------------------------------------------ selection & cursor

    private data class Sel(val l0: Int, val c0: Int, val l1: Int, val c1: Int)

    private fun selection(): Sel? {
        if (anchorLine < 0) return null
        if (anchorLine == cursorLine && anchorCol == cursorCol) return null
        return if (anchorLine < cursorLine || (anchorLine == cursorLine && anchorCol < cursorCol)) {
            Sel(anchorLine, anchorCol, cursorLine, cursorCol)
        } else {
            Sel(cursorLine, cursorCol, anchorLine, anchorCol)
        }
    }

    val selectedText: String?
        get() {
            val s = selection() ?: return null
            if (s.l0 == s.l1) return lines[s.l0].substring(s.c0, s.c1)
            val sb = StringBuilder(lines[s.l0].substring(s.c0))
            for (l in s.l0 + 1 until s.l1) sb.append('\n').append(lines[l])
            sb.append('\n').append(lines[s.l1], 0, s.c1)
            return sb.toString()
        }

    fun selectAll() {
        anchorLine = 0
        anchorCol = 0
        cursorLine = lines.size - 1
        cursorCol = lines[cursorLine].length
        ensureCursorVisible()
        repaint()
    }

    /** Moves the cursor; with [select] the selection is extended from the current anchor. */
    fun moveTo(line: Int, col: Int, select: Boolean = false, keepPreferredX: Boolean = false) {
        if (select) {
            if (anchorLine < 0) {
                anchorLine = cursorLine
                anchorCol = cursorCol
            }
        } else {
            anchorLine = -1
        }
        cursorLine = line.coerceIn(0, lines.size - 1)
        cursorCol = col.coerceIn(0, lines[cursorLine].length)
        if (!keepPreferredX) preferredX = -1
        lastEdit = EditKind.None
        ensureCursorVisible()
        repaint()
        onCursorMove?.invoke(cursorLine, cursorCol)
    }

    private fun moveVertical(delta: Int, select: Boolean) {
        val px = if (preferredX >= 0) preferredX else colOf(lines[cursorLine], cursorCol)
        val target = cursorLine + delta
        if (target < 0) return moveTo(0, 0, select)
        if (target >= lines.size) return moveTo(lines.size - 1, lines.last().length, select)
        moveTo(target, TextUtil.indexAtColumn(lines[target], px.toDouble(), round = false), select, keepPreferredX = true)
        preferredX = px
    }

    private fun ensureCursorVisible() {
        val tr = textRect
        if (tr.height <= 0 || tr.width <= 0) return
        if (cursorLine < scrollY) scrollY = cursorLine
        if (cursorLine >= scrollY + tr.height) scrollY = cursorLine - tr.height + 1
        val cx = colOf(lines[cursorLine], cursorCol)
        if (cx < scrollX) scrollX = max(0, cx - 4)
        if (cx >= scrollX + tr.width) scrollX = cx - tr.width + 1
    }

    private fun scrollBy(dy: Int) {
        scrollY = (scrollY + dy).coerceIn(0, maxScrollY())
        repaint()
    }

    // ------------------------------------------------------------------ editing

    private fun recordUndo(kind: EditKind) {
        if (kind == lastEdit && kind != EditKind.Other) return
        undoStack.addLast(Snapshot(text, cursorLine, cursorCol))
        if (undoStack.size > 300) undoStack.removeFirst()
        redoStack.clear()
        lastEdit = kind
    }

    private fun restore(s: Snapshot) {
        setLines(s.text)
        cursorLine = s.line
        cursorCol = s.col
        clampCursor()
        anchorLine = -1
        lastEdit = EditKind.None
        afterEdit()
    }

    fun undo() {
        val s = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(Snapshot(text, cursorLine, cursorCol))
        restore(s)
    }

    fun redo() {
        val s = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(Snapshot(text, cursorLine, cursorCol))
        restore(s)
    }

    private fun afterEdit() {
        anchorLine = -1
        preferredX = -1
        ensureCursorVisible()
        repaint()
        onChange?.invoke(this)
        onCursorMove?.invoke(cursorLine, cursorCol)
    }

    private fun deleteSelectionRaw(): Boolean {
        val s = selection() ?: return false
        val first = lines[s.l0]
        val tail = lines[s.l1].substring(s.c1)
        first.setLength(s.c0)
        first.append(tail)
        for (k in s.l1 downTo s.l0 + 1) lines.removeAt(k)
        cursorLine = s.l0
        cursorCol = s.c0
        anchorLine = -1
        return true
    }

    /** Inserts text at the cursor, replacing the selection. */
    fun insert(s: String) {
        if (!editable) return
        recordUndo(if (s.length == 1 && s != "\n" && s != " ") EditKind.Typing else EditKind.Other)
        deleteSelectionRaw()
        val parts = TextUtil.sanitize(s, tabSize).split('\n')
        val line = lines[cursorLine]
        val tail = line.substring(cursorCol)
        line.setLength(cursorCol)
        line.append(parts[0])
        if (parts.size == 1) {
            cursorCol = line.length
            line.append(tail)
        } else {
            var idx = cursorLine
            for (k in 1 until parts.size) {
                idx++
                lines.add(idx, StringBuilder(parts[k]))
            }
            cursorLine = idx
            cursorCol = lines[idx].length
            lines[idx].append(tail)
        }
        afterEdit()
    }

    private fun newline() {
        val indent = lines[cursorLine].takeWhile { it == ' ' }
        insert("\n" + indent)
    }

    private fun backspace(word: Boolean) {
        recordUndo(EditKind.Deleting)
        if (!deleteSelectionRaw()) {
            val line = lines[cursorLine]
            if (cursorCol > 0) {
                val from = if (word) TextUtil.wordStart(line, cursorCol) else TextUtil.prevIndex(line, cursorCol)
                line.delete(from, cursorCol)
                cursorCol = from
            } else if (cursorLine > 0) {
                val prev = lines[cursorLine - 1]
                val c = prev.length
                prev.append(line)
                lines.removeAt(cursorLine)
                cursorLine--
                cursorCol = c
            }
        }
        afterEdit()
    }

    private fun deleteForward(word: Boolean) {
        recordUndo(EditKind.Deleting)
        if (!deleteSelectionRaw()) {
            val line = lines[cursorLine]
            if (cursorCol < line.length) {
                val to = if (word) TextUtil.wordEnd(line, cursorCol) else TextUtil.nextIndex(line, cursorCol)
                line.delete(cursorCol, to)
            } else if (cursorLine < lines.size - 1) {
                line.append(lines.removeAt(cursorLine + 1))
            }
        }
        afterEdit()
    }

    fun copy(): Boolean {
        val s = selectedText ?: return false
        attachedApp?.clipboard?.copy(s)
        return true
    }

    fun cut() {
        if (!copy() || !editable) return
        recordUndo(EditKind.Other)
        deleteSelectionRaw()
        afterEdit()
    }

    fun paste() {
        attachedApp?.clipboard?.text?.let { insert(it) }
    }

    // ------------------------------------------------------------------ input

    override fun onKey(e: KeyEvent): Boolean {
        val sel = e.shift
        val line = lines[cursorLine]
        when (e.key) {
            Key.Up -> moveVertical(-1, sel)
            Key.Down -> moveVertical(1, sel)
            Key.PageUp -> moveVertical(-viewHeight(), sel)
            Key.PageDown -> moveVertical(viewHeight(), sel)
            Key.Left -> when {
                e.ctrl -> moveTo(cursorLine, TextUtil.wordStart(line, cursorCol), sel)
                selection() != null && !sel -> selection()!!.let { moveTo(it.l0, it.c0) }
                cursorCol > 0 -> moveTo(cursorLine, TextUtil.prevIndex(line, cursorCol), sel)
                cursorLine > 0 -> moveTo(cursorLine - 1, lines[cursorLine - 1].length, sel)
            }
            Key.Right -> when {
                e.ctrl -> moveTo(cursorLine, TextUtil.wordEnd(line, cursorCol), sel)
                selection() != null && !sel -> selection()!!.let { moveTo(it.l1, it.c1) }
                cursorCol < line.length -> moveTo(cursorLine, TextUtil.nextIndex(line, cursorCol), sel)
                cursorLine < lines.size - 1 -> moveTo(cursorLine + 1, 0, sel)
            }
            Key.Home -> if (e.ctrl) moveTo(0, 0, sel) else {
                val indent = line.indexOfFirst { it != ' ' }.let { if (it < 0) line.length else it }
                moveTo(cursorLine, if (cursorCol == indent) 0 else indent, sel)
            }
            Key.End -> if (e.ctrl) moveTo(lines.size - 1, lines.last().length, sel) else moveTo(cursorLine, line.length, sel)
            Key.Enter -> if (editable) newline() else return false
            Key.Backspace -> if (editable) backspace(e.ctrl || e.alt) else return false
            Key.Delete -> if (editable) deleteForward(e.ctrl) else return false
            Key.Tab -> {
                if (!tabInserts || !editable || e.shift || e.ctrl) return false
                val col = colOf(line, cursorCol)
                insert(" ".repeat(tabSize - col % tabSize))
            }
            Key.Character -> when {
                e.ctrl && !e.alt -> when (e.codepoint) {
                    'a'.code -> selectAll()
                    'c'.code -> if (!copy() && !editable) return false
                    'x'.code -> cut()
                    'v'.code -> paste()
                    'z'.code -> if (e.shift) redo() else undo()
                    'y'.code -> redo()
                    else -> return false
                }
                e.isPrintable && editable -> insert(e.text)
                else -> return false
            }
            else -> return false
        }
        return true
    }

    override fun onPaste(text: String): Boolean {
        if (!editable) return false
        insert(text)
        return true
    }

    private fun posAt(x: Double, y: Double): Pair<Int, Int> {
        val tr = textRect
        val row = floor(y - tr.y).toInt()
        val l = (scrollY + row).coerceIn(0, lines.size - 1)
        val c = TextUtil.indexAtColumn(lines[l], x - tr.x + scrollX, round = true)
        return l to c
    }

    override fun onMouse(e: MouseEvent): Boolean {
        when (e.action) {
            MouseAction.Move -> {
                val h = vTrack.contains(e.x, e.y) && vMetrics().scrollable
                if (h != scrollbarHover) {
                    scrollbarHover = h
                    repaint()
                }
                return false
            }
            MouseAction.WheelUp -> scrollBy(-3)
            MouseAction.WheelDown -> scrollBy(3)
            MouseAction.WheelLeft -> {
                scrollX = (scrollX - 4).coerceAtLeast(0)
                repaint()
            }
            MouseAction.WheelRight -> {
                scrollX += 4
                repaint()
            }
            MouseAction.Press -> {
                if (e.button != MouseButton.Left) return false
                val m = vMetrics()
                if (vTrack.contains(e.x, e.y) && m.scrollable) {
                    val (s, l) = m.thumb(vTrack.height.toDouble())
                    val pos = e.y - vTrack.y
                    if (pos >= s && pos < s + l) {
                        draggingThumb = true
                        thumbGrab = pos - s
                    } else {
                        scrollBy(if (pos < s) -viewHeight() else viewHeight())
                    }
                    repaint()
                    return true
                }
                val (l, c) = posAt(e.x, e.y)
                when {
                    e.clickCount == 2 -> {
                        val ln = lines[l]
                        // the click position rounds to the nearest boundary: look at the character under the pointer
                        val under = TextUtil.indexAtColumn(ln, e.x - textRect.x + scrollX, round = false)
                        val (start, end) = TextUtil.wordAt(ln, under)
                        anchorLine = l
                        anchorCol = start
                        cursorLine = l
                        cursorCol = end
                        ensureCursorVisible()
                    }
                    e.clickCount >= 3 -> {
                        anchorLine = l
                        anchorCol = 0
                        if (l < lines.size - 1) {
                            cursorLine = l + 1
                            cursorCol = 0
                        } else {
                            cursorLine = l
                            cursorCol = lines[l].length
                        }
                    }
                    e.shift -> moveTo(l, c, select = true)
                    else -> {
                        moveTo(l, c)
                        anchorLine = l
                        anchorCol = c
                    }
                }
                selecting = true
                lastEdit = EditKind.None
                repaint()
            }
            MouseAction.Drag -> {
                if (draggingThumb) {
                    val start = e.y - vTrack.y - thumbGrab
                    scrollY = vMetrics().offsetForThumbStart(start, vTrack.height.toDouble())
                    repaint()
                } else if (selecting) {
                    val (l, c) = posAt(e.x, e.y)
                    if (anchorLine < 0) {
                        anchorLine = cursorLine
                        anchorCol = cursorCol
                    }
                    cursorLine = l
                    cursorCol = c
                    ensureCursorVisible()
                    repaint()
                }
            }
            MouseAction.Release -> {
                draggingThumb = false
                selecting = false
                if (anchorLine == cursorLine && anchorCol == cursorCol) anchorLine = -1
                repaint()
                onCursorMove?.invoke(cursorLine, cursorCol)
            }
        }
        return true
    }

    override fun onHoverChanged(hovered: Boolean) {
        if (!hovered) scrollbarHover = false
        repaint()
    }
}
