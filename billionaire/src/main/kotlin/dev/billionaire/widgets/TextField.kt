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
import dev.billionaire.render.FieldGeometry
import dev.billionaire.render.Painter
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Single-line text input with selection, clipboard, password mode and horizontal scrolling. */
class TextField(text: String = "", var placeholder: String = "") : Widget() {
    private val buf = StringBuilder(clean(text))
    private var anchor = -1
    private var scroll = 0

    var cursor: Int = buf.length
        private set

    var text: String
        get() = buf.toString()
        set(value) {
            buf.setLength(0)
            buf.append(clean(value))
            cursor = buf.length
            anchor = -1
            changed()
        }

    var password: Boolean = false
    var readOnly: Boolean = false
    var maxLength: Int = Int.MAX_VALUE

    /** One row tall (no border) instead of three. */
    var compact: Boolean = false
        set(value) {
            field = value
            requestLayout()
        }

    var onChange: ((String) -> Unit)? = null
    var onSubmit: ((String) -> Unit)? = null

    init {
        width = Dim.Fill()
    }

    override val focusable: Boolean get() = true
    override val wantsCaret: Boolean get() = true

    private fun clean(s: String) = TextUtil.sanitize(s).replace('\n', ' ')

    override fun measure(maxWidth: Int, maxHeight: Int) =
        Size(max(12, TextUtil.width(placeholder) + 6), if (compact) 1 else 3)

    private fun textRect(): Rect = FieldGeometry.textRect(bounds)

    private fun colOf(index: Int): Int =
        if (password) buf.codePointCount(0, index) else TextUtil.width(buf, 0, index)

    private fun indexAtCol(col: Double): Int =
        if (password) {
            val n = col.roundToInt().coerceIn(0, buf.codePointCount(0, buf.length))
            buf.offsetByCodePoints(0, n)
        } else {
            TextUtil.indexAtColumn(buf, col, round = true)
        }

    private fun hasSelection() = anchor >= 0 && anchor != cursor
    private fun selStart() = min(anchor, cursor)
    private fun selEnd() = max(anchor, cursor)

    val selectedText: String? get() = if (hasSelection()) buf.substring(selStart(), selEnd()) else null

    fun selectAll() {
        anchor = 0
        cursor = buf.length
        ensureVisible()
        repaint()
    }

    private fun ensureVisible() {
        val w = textRect().width
        if (w <= 0) return
        val c = colOf(cursor)
        if (c < scroll) scroll = c
        if (c > scroll + w - 1) scroll = c - w + 1
        val total = colOf(buf.length)
        if (scroll > 0 && total - scroll < w - 1) scroll = max(0, total - w + 1)
    }

    private fun changed() {
        ensureVisible()
        repaint()
        onChange?.invoke(text)
    }

    private fun move(to: Int, select: Boolean) {
        if (select) {
            if (anchor < 0) anchor = cursor
        } else {
            anchor = -1
        }
        cursor = to.coerceIn(0, buf.length)
        ensureVisible()
        repaint()
    }

    private fun deleteSelection(): Boolean {
        if (!hasSelection()) return false
        val s = selStart()
        buf.delete(s, selEnd())
        cursor = s
        anchor = -1
        return true
    }

    fun insert(s: String) {
        if (readOnly) return
        deleteSelection()
        var t = clean(s)
        val room = maxLength - buf.codePointCount(0, buf.length)
        if (room <= 0) return
        if (t.codePointCount(0, t.length) > room) t = t.substring(0, t.offsetByCodePoints(0, room))
        buf.insert(cursor, t)
        cursor += t.length
        anchor = -1
        changed()
    }

    override fun paint(p: Painter) {
        val tr = p.field(bounds, controlState())
        if (tr.isEmpty) return
        ensureVisible()
        val theme = p.theme
        if (buf.isEmpty()) {
            if (placeholder.isNotEmpty()) p.text(tr.x, tr.y, TextUtil.truncate(placeholder, tr.width), Style(fg = theme.textMuted, italic = true))
        } else {
            if (hasSelection()) {
                val c0 = (colOf(selStart()) - scroll).coerceAtLeast(0)
                val c1 = (colOf(selEnd()) - scroll).coerceAtMost(tr.width)
                if (c1 > c0) p.highlight(Rect(tr.x + c0, tr.y, c1 - c0, 1), if (isFocused) theme.selection else theme.selectionInactive)
            }
            val display = if (password) "•".repeat(buf.codePointCount(0, buf.length)) else buf.toString()
            p.text(tr.x, tr.y, TextUtil.slice(display, scroll, tr.width), Style(fg = if (isEnabledInTree) theme.text else theme.textMuted))
        }
        if (isFocused) p.caret(tr.x + colOf(cursor) - scroll, tr.y)
    }

    override fun onKey(e: KeyEvent): Boolean {
        val sel = e.shift
        when {
            e.isPrintable -> insert(e.text)
            e.key == Key.Left -> move(
                when {
                    e.ctrl -> TextUtil.wordStart(buf, cursor)
                    hasSelection() && !sel -> selStart()
                    else -> TextUtil.prevIndex(buf, cursor)
                },
                sel,
            )
            e.key == Key.Right -> move(
                when {
                    e.ctrl -> TextUtil.wordEnd(buf, cursor)
                    hasSelection() && !sel -> selEnd()
                    else -> TextUtil.nextIndex(buf, cursor)
                },
                sel,
            )
            e.key == Key.Home -> move(0, sel)
            e.key == Key.End -> move(buf.length, sel)
            e.key == Key.Backspace -> if (!readOnly) {
                if (!deleteSelection() && cursor > 0) {
                    val from = if (e.ctrl || e.alt) TextUtil.wordStart(buf, cursor) else TextUtil.prevIndex(buf, cursor)
                    buf.delete(from, cursor)
                    cursor = from
                }
                changed()
            }
            e.key == Key.Delete -> if (!readOnly) {
                if (!deleteSelection() && cursor < buf.length) {
                    val to = if (e.ctrl) TextUtil.wordEnd(buf, cursor) else TextUtil.nextIndex(buf, cursor)
                    buf.delete(cursor, to)
                }
                changed()
            }
            e.key == Key.Enter -> {
                val submit = onSubmit ?: return false
                submit(text)
            }
            e.key == Key.Character && e.ctrl && !e.alt -> when (e.codepoint) {
                'a'.code -> selectAll()
                'c'.code -> {
                    val s = selectedText ?: return false
                    if (!password) attachedApp?.clipboard?.copy(s)
                }
                'x'.code -> {
                    val s = selectedText ?: return true
                    if (!password) attachedApp?.clipboard?.copy(s)
                    if (!readOnly) {
                        deleteSelection()
                        changed()
                    }
                }
                'v'.code -> attachedApp?.clipboard?.text?.let { insert(it) }
                'u'.code -> if (!readOnly) {
                    buf.delete(0, cursor)
                    cursor = 0
                    anchor = -1
                    changed()
                }
                'k'.code -> if (!readOnly) {
                    buf.setLength(cursor)
                    anchor = -1
                    changed()
                }
                'w'.code -> if (!readOnly) {
                    val from = TextUtil.wordStart(buf, cursor)
                    buf.delete(from, cursor)
                    cursor = from
                    anchor = -1
                    changed()
                }
                else -> return false
            }
            else -> return false
        }
        return true
    }

    override fun onPaste(text: String): Boolean {
        insert(text)
        return true
    }

    override fun onMouse(e: MouseEvent): Boolean {
        val tr = textRect()
        val col = e.x - tr.x + scroll
        when (e.action) {
            MouseAction.Press -> {
                if (e.button != MouseButton.Left) return false
                val idx = indexAtCol(col)
                when {
                    e.clickCount >= 3 -> selectAll()
                    e.clickCount == 2 && !password -> {
                        val (s, end) = TextUtil.wordAt(buf, TextUtil.indexAtColumn(buf, col, round = false))
                        anchor = s
                        cursor = end
                        ensureVisible()
                    }
                    e.shift -> move(idx, true)
                    else -> {
                        cursor = idx
                        anchor = idx
                        ensureVisible()
                    }
                }
                repaint()
            }
            MouseAction.Drag -> {
                if (anchor < 0) anchor = cursor
                cursor = indexAtCol(col)
                ensureVisible()
                repaint()
            }
            MouseAction.Release -> {}
            else -> return false
        }
        return true
    }
}
