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
import dev.billionaire.render.FontRole
import dev.billionaire.render.KeyHintGeometry
import dev.billionaire.render.Painter
import dev.billionaire.render.ScrollMetrics
import java.awt.image.BufferedImage
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** A scrollable, selectable list. */
class ListView<T>(
    items: List<T> = emptyList(),
    private val render: (T) -> String = { it.toString() },
) : Widget() {
    var items: List<T> = items
        set(value) {
            field = value
            selectedIndex = if (value.isEmpty()) -1 else selectedIndex.coerceIn(0, value.size - 1)
            scrollY = scrollY.coerceIn(0, maxScroll())
            repaint()
        }

    var selectedIndex: Int = if (items.isEmpty()) -1 else 0
        set(value) {
            val v = if (items.isEmpty()) -1 else value.coerceIn(0, items.size - 1)
            if (field == v) return
            field = v
            ensureVisible()
            repaint()
            if (v >= 0) onSelect?.invoke(v, items[v])
        }

    val selectedItem: T? get() = items.getOrNull(selectedIndex)

    /**
     * Replaces the items, selects [selected] (without calling [onSelect]) and scrolls it into view —
     * even when the list has not been laid out yet.
     */
    fun reset(items: List<T>, selected: Int = 0) {
        val callback = onSelect
        onSelect = null
        try {
            this.items = items
            selectedIndex = selected
        } finally {
            onSelect = callback
        }
        scrollY = 0
        revealPending = true
        repaint()
    }

    private var revealPending = false

    var title: String? = null

    /** Draw the items with the grid-aligned monospaced font (for column-aligned text). */
    var mono: Boolean = false
    var onSelect: ((Int, T) -> Unit)? = null
    var onActivate: ((Int, T) -> Unit)? = null

    /** When true a single click (press and release on the same item) activates it, as in popup lists. */
    var activateOnClick: Boolean = false

    private var scrollY = 0
    private var hoverIndex = -1
    private var draggingThumb = false
    private var thumbGrab = 0.0
    private var scrollbarHover = false

    init {
        width = Dim.Fill()
        height = Dim.Fill()
    }

    override val focusable: Boolean get() = true

    private val inner: Rect get() = bounds.inset(1)
    private val vTrack: Rect get() = Rect(bounds.right - 1, bounds.y + 1, 1, max(0, bounds.height - 2))
    private fun viewHeight() = max(1, inner.height)
    private fun maxScroll() = max(0, items.size - viewHeight())
    private fun metrics() = ScrollMetrics(items.size, inner.height, scrollY)

    private fun ensureVisible() {
        if (selectedIndex < 0 || inner.height <= 0) return
        if (selectedIndex < scrollY) scrollY = selectedIndex
        if (selectedIndex >= scrollY + inner.height) scrollY = selectedIndex - inner.height + 1
    }

    override fun measure(maxWidth: Int, maxHeight: Int): Size {
        val w = items.take(200).maxOfOrNull { TextUtil.width(render(it)) } ?: 10
        return Size(w + 4, min(items.size, 10) + 2)
    }

    override fun paint(p: Painter) {
        p.frame(bounds, title, controlState())
        val r = inner
        if (r.isEmpty) return
        if (revealPending) {
            revealPending = false
            ensureVisible()
        }
        scrollY = scrollY.coerceIn(0, maxScroll())
        val theme = p.theme
        for (row in 0 until r.height) {
            val i = scrollY + row
            if (i >= items.size) break
            val rowRect = Rect(r.x, r.y + row, r.width, 1)
            val selected = i == selectedIndex
            when {
                selected -> p.highlight(rowRect, if (isFocused) theme.selection else theme.selectionInactive)
                i == hoverIndex -> p.highlight(rowRect, theme.hover)
            }
            val fg = if (selected) theme.text else theme.text.mix(theme.textMuted, 0.2)
            p.textLine(
                Rect(r.x + 1, r.y + row, max(0, r.width - 2), 1), render(items[i]), Style(fg = fg, bold = selected),
                font = if (mono) FontRole.Mono else FontRole.Ui,
            )
        }
        p.scrollbar(vTrack, true, metrics(), ControlState(hovered = scrollbarHover, pressed = draggingThumb))
    }

    override fun onKey(e: KeyEvent): Boolean {
        if (items.isEmpty()) return false
        when (e.key) {
            Key.Up -> selectedIndex = max(0, selectedIndex - 1)
            Key.Down -> selectedIndex = selectedIndex + 1
            Key.PageUp -> selectedIndex = max(0, selectedIndex - viewHeight())
            Key.PageDown -> selectedIndex = selectedIndex + viewHeight()
            Key.Home -> selectedIndex = 0
            Key.End -> selectedIndex = items.size - 1
            Key.Enter -> selectedItem?.let { onActivate?.invoke(selectedIndex, it) } ?: return false
            Key.Character -> {
                if (!e.isPrintable || e.codepoint == ' '.code) return false
                // type-ahead: jump to the next item starting with the typed character
                val prefix = e.text.lowercase()
                val n = items.size
                for (k in 1..n) {
                    val i = (selectedIndex + k) % n
                    if (render(items[i]).trimStart().lowercase().startsWith(prefix)) {
                        selectedIndex = i
                        break
                    }
                }
            }
            else -> return false
        }
        return true
    }

    private fun indexAt(y: Double): Int {
        val row = floor(y - inner.y).toInt()
        val i = scrollY + row
        return if (row >= 0 && row < inner.height && i < items.size) i else -1
    }

    override fun onMouse(e: MouseEvent): Boolean {
        when (e.action) {
            MouseAction.Move -> {
                val h = vTrack.contains(e.x, e.y) && metrics().scrollable
                val i = if (inner.contains(e.x, e.y)) indexAt(e.y) else -1
                if (h != scrollbarHover || i != hoverIndex) {
                    scrollbarHover = h
                    hoverIndex = i
                    repaint()
                }
                return false
            }
            MouseAction.WheelUp -> scroll(-3)
            MouseAction.WheelDown -> scroll(3)
            MouseAction.Press -> {
                if (e.button != MouseButton.Left) return false
                val m = metrics()
                if (vTrack.contains(e.x, e.y) && m.scrollable) {
                    val (s, l) = m.thumb(vTrack.height.toDouble())
                    val pos = e.y - vTrack.y
                    if (pos >= s && pos < s + l) {
                        draggingThumb = true
                        thumbGrab = pos - s
                    } else {
                        scroll(if (pos < s) -viewHeight() else viewHeight())
                    }
                    repaint()
                    return true
                }
                val i = indexAt(e.y)
                if (i >= 0) {
                    selectedIndex = i
                    if (e.clickCount >= 2) onActivate?.invoke(i, items[i])
                }
            }
            MouseAction.Drag -> if (draggingThumb) {
                scrollY = metrics().offsetForThumbStart(e.y - vTrack.y - thumbGrab, vTrack.height.toDouble())
                repaint()
            } else {
                val i = indexAt(e.y.coerceIn(inner.y.toDouble(), inner.bottom - 0.01))
                if (i >= 0) selectedIndex = i
            }
            MouseAction.Release -> {
                val wasDraggingThumb = draggingThumb
                draggingThumb = false
                repaint()
                if (activateOnClick && !wasDraggingThumb && inner.contains(e.x, e.y)) {
                    val i = indexAt(e.y)
                    if (i >= 0 && i == selectedIndex) onActivate?.invoke(i, items[i])
                }
            }
            else -> return false
        }
        return true
    }

    private fun scroll(dy: Int) {
        scrollY = (scrollY + dy).coerceIn(0, maxScroll())
        repaint()
    }

    override fun onHoverChanged(hovered: Boolean) {
        if (!hovered) {
            hoverIndex = -1
            scrollbarHover = false
        }
        repaint()
    }
}

/** Tabs with a clickable header; only the selected page is part of the widget tree. */
class TabView : Widget() {
    class Tab(val title: String, val content: Widget)

    private val tabs = ArrayList<Tab>()
    private var hoverTab = -1

    var onChange: ((Int) -> Unit)? = null

    var selectedIndex: Int = 0
        set(value) {
            if (tabs.isEmpty()) return
            val v = value.coerceIn(0, tabs.size - 1)
            if (field == v) return
            field = v
            requestLayout()
            repaint()
            onChange?.invoke(v)
        }

    val tabCount: Int get() = tabs.size

    init {
        width = Dim.Fill()
        height = Dim.Fill()
    }

    override val focusable: Boolean get() = true
    override val children: List<Widget> get() = tabs.getOrNull(selectedIndex)?.let { listOf(it.content) } ?: emptyList()

    fun addTab(title: String, content: Widget): Tab {
        val t = Tab(title, content)
        tabs += t
        content.parent = this
        requestLayout()
        return t
    }

    private fun tabRects(): List<Rect> {
        var x = bounds.x + 1
        return tabs.map {
            val w = TextUtil.width(it.title) + 4
            Rect(x, bounds.y, w, 1).also { x += w + 1 }
        }
    }

    override fun measure(maxWidth: Int, maxHeight: Int): Size {
        val content = tabs.getOrNull(selectedIndex)?.content?.preferredSize(maxWidth, max(0, maxHeight - 1)) ?: Size.ZERO
        return Size(max(content.width, tabs.sumOf { TextUtil.width(it.title) + 5 }), content.height + 1)
    }

    override fun layout(r: Rect) {
        super.layout(r)
        tabs.getOrNull(selectedIndex)?.content?.layout(Rect(r.x, r.y + 1, r.width, max(0, r.height - 1)))
    }

    override fun paint(p: Painter) {
        val rects = tabRects()
        for ((i, t) in tabs.withIndex()) {
            val selected = i == selectedIndex
            p.tab(rects[i], t.title, selected, ControlState(focused = isFocused && selected, hovered = i == hoverTab))
        }
        val content = tabs.getOrNull(selectedIndex)?.content ?: return
        if (content.visible && !content.bounds.isEmpty) {
            p.pushClip(content.bounds)
            content.paint(p)
            p.popClip()
        }
    }

    override fun onKey(e: KeyEvent): Boolean {
        // Alt+1..9 and Ctrl+PgUp/PgDn work from anywhere inside the tab view (keys bubble up here)
        if (e.alt && !e.ctrl && e.key == Key.Character && e.codepoint in '1'.code..'9'.code) {
            val i = e.codepoint - '1'.code
            if (i < tabs.size) {
                selectedIndex = i
                return true
            }
        }
        if (e.ctrl && e.key == Key.PageUp) return select(selectedIndex - 1)
        if (e.ctrl && e.key == Key.PageDown) return select(selectedIndex + 1)
        if (!isFocused) return false
        return when (e.key) {
            Key.Left -> select(selectedIndex - 1)
            Key.Right -> select(selectedIndex + 1)
            Key.Home -> select(0)
            Key.End -> select(tabs.size - 1)
            else -> false
        }
    }

    private fun select(i: Int): Boolean {
        if (tabs.isEmpty()) return false
        selectedIndex = (i + tabs.size) % tabs.size
        return true
    }

    override fun onMouse(e: MouseEvent): Boolean {
        val i = tabRects().indexOfFirst { it.contains(e.x, e.y) }
        when (e.action) {
            MouseAction.Move -> if (i != hoverTab) {
                hoverTab = i
                repaint()
            }
            MouseAction.Press -> if (i >= 0) selectedIndex = i else return false
            MouseAction.WheelUp -> if (e.y < bounds.y + 1) select(selectedIndex - 1) else return false
            MouseAction.WheelDown -> if (e.y < bounds.y + 1) select(selectedIndex + 1) else return false
            else -> return false
        }
        return true
    }

    override fun onHoverChanged(hovered: Boolean) {
        if (!hovered) hoverTab = -1
        repaint()
    }
}

/** Bottom bar with clickable key hints on the left and a message on the right. */
class StatusBar : Widget() {
    class Item(val key: String, val label: String, val action: (() -> Unit)?)

    val items = ArrayList<Item>()
    private var hoverIndex = -1

    var message: String = ""
        set(value) {
            field = value
            repaint()
        }
    var messageStyle: LabelStyle = LabelStyle.Muted
        set(value) {
            field = value
            repaint()
        }

    init {
        width = Dim.Fill()
        height = Dim.Fixed(1)
    }

    fun item(key: String, label: String, action: (() -> Unit)? = null): Item = Item(key, label, action).also {
        items += it
        repaint()
    }

    override fun measure(maxWidth: Int, maxHeight: Int) = Size(maxWidth, 1)

    private fun itemRects(): List<Rect> {
        var x = bounds.x + 1
        return items.map {
            val w = KeyHintGeometry.width(it.key, it.label)
            Rect(x, bounds.y, w, 1).also { x += w + 2 }
        }
    }

    override fun paint(p: Painter) {
        p.bar(bounds)
        val rects = itemRects()
        var end = bounds.x
        for ((i, item) in items.withIndex()) {
            val r = rects[i]
            if (r.right > bounds.right) break
            p.keyHint(r, item.key, item.label, ControlState(hovered = i == hoverIndex && item.action != null))
            end = r.right
        }
        if (message.isNotEmpty()) {
            val theme = p.theme
            val fg = when (messageStyle) {
                LabelStyle.Accent -> theme.accent
                LabelStyle.Success -> theme.success
                LabelStyle.Warning -> theme.warning
                LabelStyle.Error -> theme.error
                LabelStyle.Muted -> theme.textMuted
                else -> theme.text
            }
            val r = Rect(end + 2, bounds.y, max(0, bounds.right - end - 3), 1)
            p.textLine(r, message, Style(fg = fg, bold = messageStyle == LabelStyle.Accent), Align.End)
        }
    }

    override fun onMouse(e: MouseEvent): Boolean {
        val i = itemRects().indexOfFirst { it.contains(e.x, e.y) }
        when (e.action) {
            MouseAction.Move -> if (i != hoverIndex) {
                hoverIndex = i
                repaint()
            }
            MouseAction.Press -> {
                val action = items.getOrNull(i)?.action ?: return false
                action()
            }
            MouseAction.Release -> {}
            else -> return false
        }
        return true
    }

    override fun onHoverChanged(hovered: Boolean) {
        if (!hovered) hoverIndex = -1
        repaint()
    }
}

/** Displays an image: real pixels with the kitty backend, half-block characters in text mode. */
class ImageView(image: BufferedImage? = null) : Widget() {
    var image: BufferedImage? = image
        set(value) {
            field = value
            repaint()
        }

    init {
        width = Dim.Fill()
        height = Dim.Fill()
    }

    override fun measure(maxWidth: Int, maxHeight: Int): Size {
        val img = image ?: return Size.ZERO
        return Size(min(maxWidth, img.width / 8), min(maxHeight, img.height / 16))
    }

    override fun paint(p: Painter) {
        image?.let { p.image(bounds, it) }
    }
}

/** A modal window. Show it with [dev.billionaire.App.showDialog]; Escape closes it by default. */
open class Dialog(title: String) : Panel(title) {
    var closeOnEscape: Boolean = true
    var onClose: (() -> Unit)? = null

    init {
        width = Dim.Auto
        height = Dim.Auto
        padding = dev.billionaire.core.Insets(1, 2, 0, 2)
        spacing = 1
    }

    fun close() {
        attachedApp?.closeDialog(this)
    }

    override fun onKey(e: KeyEvent): Boolean {
        if (closeOnEscape && e.key == Key.Escape) {
            close()
            return true
        }
        return false
    }
}
