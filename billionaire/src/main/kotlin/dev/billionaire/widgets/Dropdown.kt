package dev.billionaire.widgets

import dev.billionaire.core.Align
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
import dev.billionaire.render.FieldGeometry
import dev.billionaire.render.FontRole
import dev.billionaire.render.Painter
import kotlin.math.max
import kotlin.math.min

/**
 * A dropdown (combo box): shows the selected item and opens a list of choices in a popup.
 *
 * Keyboard: Enter, Space, Alt+Down or F4 open the list; in the list arrows / type-ahead move, Enter picks,
 * Esc or Tab close it. While closed, Up/Down/Home/End and type-ahead change the selection directly.
 * Mouse: click to open, click an item to pick it, click outside to close. The list opens below the field,
 * or above it when there is no room.
 */
class Dropdown<T>(
    items: List<T> = emptyList(),
    selected: Int = if (items.isEmpty()) -1 else 0,
    private val render: (T) -> String = { it.toString() },
    var onChange: ((Int, T) -> Unit)? = null,
) : Widget() {
    var items: List<T> = items
        set(value) {
            field = value
            close()
            selectedIndex = if (value.isEmpty()) -1 else selectedIndex.coerceIn(0, value.size - 1)
            requestLayout()
        }

    var selectedIndex: Int = if (items.isEmpty()) -1 else selected.coerceIn(0, items.size - 1)
        set(value) {
            val v = if (items.isEmpty()) -1 else value.coerceIn(0, items.size - 1)
            if (field == v) return
            field = v
            repaint()
            if (v >= 0) onChange?.invoke(v, items[v])
        }

    val selectedItem: T? get() = items.getOrNull(selectedIndex)

    /** Shown when nothing is selected. */
    var placeholder: String = "Select…"

    /** One row tall (no border) instead of three. */
    var compact: Boolean = false
        set(value) {
            field = value
            requestLayout()
        }

    /** Rows of the open list before it scrolls. */
    var maxVisibleItems: Int = 8

    val isOpen: Boolean get() = popup != null
    private var popup: ListView<T>? = null

    override val focusable: Boolean get() = true

    override fun measure(maxWidth: Int, maxHeight: Int): Size {
        val content = max(TextUtil.width(placeholder), items.take(500).maxOfOrNull { TextUtil.width(render(it)) } ?: 0)
        return if (compact) Size(content + 4, 1) else Size(content + 6, 3)
    }

    private fun state() = ControlState(focused = isFocused || isOpen, hovered = hovered, enabled = isEnabledInTree)

    override fun paint(p: Painter) {
        val tr = p.field(bounds, state())
        if (tr.isEmpty) return
        val item = selectedItem
        val text = if (item != null) render(item) else placeholder
        val style = when {
            !isEnabledInTree -> Style(fg = p.theme.textMuted)
            item == null -> Style(fg = p.theme.textMuted, italic = true)
            else -> Style(fg = p.theme.text)
        }
        p.textLine(Rect(tr.x, tr.y, max(0, tr.width - 2), 1), text, style, Align.Start, FontRole.Ui)
        p.chevron(Rect(tr.right - 1, tr.y, 1, 1), down = !isOpen, state = state())
    }

    /** Opens the list of choices (no-op when already open, empty or not attached). */
    fun open() {
        val app = attachedApp ?: return
        if (isOpen || items.isEmpty() || !isEnabledInTree) return
        val list = ListView(items, render).apply {
            activateOnClick = true
            reset(this@Dropdown.items, this@Dropdown.selectedIndex.coerceAtLeast(0))
            onActivate = { i, _ ->
                this@Dropdown.selectedIndex = i
                this@Dropdown.close()
            }
        }
        popup = list
        app.showPopup(list, popupRect()) {
            popup = null
            repaint()
        }
        repaint()
    }

    fun close() {
        val list = popup ?: return
        attachedApp?.closePopup(list)
    }

    /** Below the field, as wide as the field (or the longest item), flipped above when it does not fit. */
    private fun popupRect(): Rect {
        val app = attachedApp
        val screenRows = if (app != null && app.isBackendReady) app.backend.rows else Int.MAX_VALUE
        val screenCols = if (app != null && app.isBackendReady) app.backend.cols else Int.MAX_VALUE
        val contentWidth = items.take(500).maxOfOrNull { TextUtil.width(render(it)) } ?: 0
        val width = min(max(bounds.width, contentWidth + 4), screenCols)
        var height = min(items.size, maxVisibleItems) + 2
        val below = screenRows - bounds.bottom
        val above = bounds.y
        val y = when {
            height <= below -> bounds.bottom
            height <= above -> bounds.y - height
            below >= above -> {
                height = max(3, below)
                bounds.bottom
            }
            else -> {
                height = max(3, above)
                bounds.y - height
            }
        }
        return Rect(bounds.x, y, width, height)
    }

    override fun onKey(e: KeyEvent): Boolean {
        if (items.isEmpty()) return false
        when {
            e.key == Key.Enter || e.key == Key.F4 -> open()
            e.key == Key.Down && e.alt -> open()
            e.key == Key.Character && e.codepoint == ' '.code && !e.ctrl && !e.alt -> open()
            e.key == Key.Up -> selectedIndex = max(0, selectedIndex - 1)
            e.key == Key.Down -> selectedIndex = selectedIndex + 1
            e.key == Key.Home -> selectedIndex = 0
            e.key == Key.End -> selectedIndex = items.size - 1
            e.isPrintable -> {
                // type-ahead: next item starting with the typed character
                val prefix = e.text.lowercase()
                val n = items.size
                val next = (1..n).map { (selectedIndex + it + n) % n }.firstOrNull { render(items[it]).trimStart().lowercase().startsWith(prefix) }
                    ?: return false
                selectedIndex = next
            }
            else -> return false
        }
        return true
    }

    override fun onMouse(e: MouseEvent): Boolean = when (e.action) {
        MouseAction.Press -> {
            if (e.button == MouseButton.Left) {
                if (isOpen) close() else open()
            }
            true
        }
        MouseAction.Release -> true
        else -> false
    }
}
