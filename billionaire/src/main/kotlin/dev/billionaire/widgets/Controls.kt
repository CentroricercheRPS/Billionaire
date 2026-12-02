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
import dev.billionaire.core.Theme
import dev.billionaire.render.ButtonVariant
import dev.billionaire.render.ControlState
import dev.billionaire.render.FontRole
import dev.billionaire.render.Painter
import dev.billionaire.render.ShadowShape
import dev.billionaire.render.SliderGeometry
import kotlin.math.max
import kotlin.math.roundToInt

/** Widgets that can be activated with Alt+letter (the letter is marked with `&` in their text). */
interface MnemonicTarget {
    val mnemonic: Char?
    fun activateMnemonic()
}

/** Splits `"&Save"` into `("Save", 0)`; `&&` is a literal ampersand. */
fun parseMnemonic(s: String): Pair<String, Int> {
    val sb = StringBuilder()
    var idx = -1
    var i = 0
    while (i < s.length) {
        val c = s[i]
        if (c == '&' && i + 1 < s.length) {
            if (s[i + 1] == '&') {
                sb.append('&')
            } else {
                if (idx < 0) idx = sb.length
                sb.append(s[i + 1])
            }
            i += 2
            continue
        }
        sb.append(c)
        i++
    }
    return sb.toString() to idx
}

private fun isSpace(e: KeyEvent) = e.key == Key.Character && e.codepoint == ' '.code && !e.ctrl && !e.alt

enum class LabelStyle { Normal, Title, Muted, Accent, Success, Warning, Error }

/** Static text (multi-line, optionally word-wrapped). */
class Label(text: String = "", var variant: LabelStyle = LabelStyle.Normal) : Widget() {
    var text: String = text
        set(value) {
            if (field == value) return
            val relayout = TextUtil.width(field) != TextUtil.width(value) || field.count { it == '\n' } != value.count { it == '\n' }
            field = value
            if (relayout || wrap) requestLayout()
            repaint()
        }
    var align: Align = Align.Start
    var wrap: Boolean = false
    var mono: Boolean = false

    /** Overrides the colors derived from [variant]. */
    var style: Style? = null

    private fun lines(width: Int): List<String> =
        if (wrap && width > 0) TextUtil.wrap(text, width) else text.split('\n')

    override fun measure(maxWidth: Int, maxHeight: Int): Size {
        val ls = lines(maxWidth)
        return Size(ls.maxOfOrNull { TextUtil.width(it) } ?: 0, ls.size)
    }

    override fun paint(p: Painter) {
        val st = style ?: styleFor(p.theme)
        for ((i, line) in lines(bounds.width).withIndex()) {
            if (i >= bounds.height) break
            p.textLine(Rect(bounds.x, bounds.y + i, bounds.width, 1), line, st, align, if (mono) FontRole.Mono else FontRole.Ui)
        }
    }

    private fun styleFor(t: Theme) = when (variant) {
        LabelStyle.Normal -> Style(fg = t.text)
        LabelStyle.Title -> Style(fg = t.text, bold = true)
        LabelStyle.Muted -> Style(fg = t.textMuted)
        LabelStyle.Accent -> Style(fg = t.accent, bold = true)
        LabelStyle.Success -> Style(fg = t.success)
        LabelStyle.Warning -> Style(fg = t.warning)
        LabelStyle.Error -> Style(fg = t.error, bold = true)
    }
}

/** A push button. Use `&` before a letter for an Alt+letter shortcut, e.g. `"&Save"`. */
class Button(
    text: String,
    var variant: ButtonVariant = ButtonVariant.Default,
    var onClick: (() -> Unit)? = null,
) : Widget(), MnemonicTarget {
    var label: String = ""
        private set
    var mnemonicIndex: Int = -1
        private set
    var text: String = ""
        set(value) {
            field = value
            val (l, i) = parseMnemonic(value)
            label = l
            mnemonicIndex = i
            requestLayout()
            repaint()
        }

    /** One row tall instead of three. */
    var compact: Boolean = false
        set(value) {
            field = value
            requestLayout()
        }

    private var pressed = false

    init {
        this.text = text
    }

    override val focusable: Boolean get() = true
    override val mnemonic: Char? get() = if (mnemonicIndex >= 0) label[mnemonicIndex].lowercaseChar() else null

    /** Buttons lift when hovered and sink when pressed. */
    override val elevation: Double
        get() = when {
            !isEnabledInTree -> 0.08
            pressed -> 0.05
            hovered -> 0.55
            else -> 0.35
        }
    override val shadowShape: ShadowShape get() = ShadowShape.Button

    override fun measure(maxWidth: Int, maxHeight: Int): Size {
        val w = TextUtil.width(label)
        return if (compact) Size(w + 4, 1) else Size(max(10, w + 6), 3)
    }

    override fun paint(p: Painter) = p.button(bounds, label, mnemonicIndex, controlState(pressed), variant)

    /** Activates the button as if clicked (with a short pressed animation). */
    fun click() {
        if (!isEnabledInTree) return
        pressed = true
        repaint()
        attachedApp?.schedule(110) {
            pressed = false
            repaint()
        }
        onClick?.invoke()
    }

    override fun activateMnemonic() {
        requestFocus()
        click()
    }

    override fun onKey(e: KeyEvent): Boolean {
        if (e.key == Key.Enter || isSpace(e)) {
            click()
            return true
        }
        return false
    }

    override fun onMouse(e: MouseEvent): Boolean {
        if (!isEnabledInTree || e.button == MouseButton.Right) return false
        when (e.action) {
            MouseAction.Press -> {
                pressed = true
                repaint()
            }
            MouseAction.Drag -> {
                val inside = bounds.contains(e.x, e.y)
                if (inside != pressed) {
                    pressed = inside
                    repaint()
                }
            }
            MouseAction.Release -> {
                val fire = pressed && bounds.contains(e.x, e.y)
                pressed = false
                repaint()
                if (fire) onClick?.invoke()
            }
            else -> return false
        }
        return true
    }
}

/** A labelled check box. */
class CheckBox(text: String, checked: Boolean = false, var onChange: ((Boolean) -> Unit)? = null) : Widget(), MnemonicTarget {
    var label: String = ""
        private set
    private var mnemonicIndex = -1
    var text: String = ""
        set(value) {
            field = value
            val (l, i) = parseMnemonic(value)
            label = l
            mnemonicIndex = i
            requestLayout()
        }
    var checked: Boolean = checked
        set(value) {
            if (field == value) return
            field = value
            repaint()
            onChange?.invoke(value)
        }

    init {
        this.text = text
    }

    override val focusable: Boolean get() = true
    override val mnemonic: Char? get() = if (mnemonicIndex >= 0) label[mnemonicIndex].lowercaseChar() else null

    fun toggle() {
        if (isEnabledInTree) checked = !checked
    }

    override fun activateMnemonic() {
        requestFocus()
        toggle()
    }

    override fun measure(maxWidth: Int, maxHeight: Int) = Size(4 + TextUtil.width(label), 1)

    override fun paint(p: Painter) = p.checkbox(bounds, checked, label, mnemonicIndex, controlState())

    override fun onKey(e: KeyEvent): Boolean {
        if (isSpace(e) || e.key == Key.Enter) {
            toggle()
            return true
        }
        return false
    }

    override fun onMouse(e: MouseEvent): Boolean = when (e.action) {
        MouseAction.Press -> true
        MouseAction.Release -> {
            if (bounds.contains(e.x, e.y)) toggle()
            true
        }
        else -> false
    }
}

/** A group of mutually exclusive options. */
class RadioGroup(
    options: List<String>,
    selected: Int = 0,
    var onChange: ((Int) -> Unit)? = null,
) : Widget() {
    var options: List<String> = options
        set(value) {
            field = value
            selected = selected.coerceIn(0, (value.size - 1).coerceAtLeast(0))
            requestLayout()
        }
    var selected: Int = selected
        set(value) {
            val v = value.coerceIn(0, (options.size - 1).coerceAtLeast(0))
            if (field == v) return
            field = v
            repaint()
            onChange?.invoke(v)
        }
    var horizontal: Boolean = false
        set(value) {
            field = value
            requestLayout()
        }
    private var hoverIndex = -1

    override val focusable: Boolean get() = true

    private fun itemWidth(i: Int) = 4 + TextUtil.width(options[i])

    override fun measure(maxWidth: Int, maxHeight: Int): Size =
        if (horizontal) Size(options.indices.sumOf { itemWidth(it) + 2 }.coerceAtLeast(2) - 2, 1)
        else Size(options.indices.maxOfOrNull { itemWidth(it) } ?: 0, options.size)

    private fun itemRect(i: Int): Rect {
        if (!horizontal) return Rect(bounds.x, bounds.y + i, bounds.width, 1)
        var x = bounds.x
        for (k in 0 until i) x += itemWidth(k) + 2
        return Rect(x, bounds.y, itemWidth(i), 1)
    }

    private fun indexAt(x: Double, y: Double) = options.indices.firstOrNull { itemRect(it).contains(x, y) } ?: -1

    override fun paint(p: Painter) {
        for (i in options.indices) {
            val st = ControlState(focused = isFocused && i == selected, hovered = i == hoverIndex, enabled = isEnabledInTree)
            p.radio(itemRect(i), i == selected, options[i], st)
        }
    }

    override fun onKey(e: KeyEvent): Boolean {
        when (e.key) {
            Key.Up, Key.Left -> selected = (selected - 1 + options.size) % options.size
            Key.Down, Key.Right -> selected = (selected + 1) % options.size
            else -> return false
        }
        return true
    }

    override fun onMouse(e: MouseEvent): Boolean {
        val i = indexAt(e.x, e.y)
        when (e.action) {
            MouseAction.Move -> if (i != hoverIndex) {
                hoverIndex = i
                repaint()
            }
            MouseAction.Press -> if (i >= 0) selected = i
            else -> return false
        }
        return true
    }

    override fun onHoverChanged(hovered: Boolean) {
        if (!hovered) hoverIndex = -1
        repaint()
    }
}

/** Shows the progress of a task, with a percentage (or a custom [label]) on the right. */
class ProgressBar(value: Double = 0.0) : Widget() {
    var value: Double = value.coerceIn(0.0, 1.0)
        set(v) {
            val c = v.coerceIn(0.0, 1.0)
            if (field != c) {
                field = c
                repaint()
            }
        }
    var showPercent: Boolean = true
    var label: String? = null
        set(value) {
            field = value
            repaint()
        }

    init {
        width = Dim.Fill()
    }

    override fun measure(maxWidth: Int, maxHeight: Int) = Size(12, 1)

    override fun paint(p: Painter) {
        val text = label ?: if (showPercent) "${(value * 100).roundToInt()}%" else null
        val tw = if (text != null) max(5, TextUtil.width(text) + 1) else 0
        p.progress(Rect(bounds.x, bounds.y, max(0, bounds.width - tw), 1), value)
        if (text != null) {
            p.textLine(Rect(bounds.right - tw + 1, bounds.y, tw - 1, 1), text, Style(fg = p.theme.textMuted), Align.End)
        }
    }
}

/** A horizontal slider between [min] and [max]. */
class Slider(
    value: Double = 0.0,
    val min: Double = 0.0,
    val max: Double = 1.0,
    var step: Double = (max - min) / 100.0,
    var onChange: ((Double) -> Unit)? = null,
) : Widget() {
    var value: Double = value.coerceIn(min, max)
        set(v) {
            val c = v.coerceIn(min, max)
            if (field == c) return
            field = c
            repaint()
            onChange?.invoke(c)
        }
    private var dragging = false

    val fraction: Double get() = if (max == min) 0.0 else (value - min) / (max - min)

    init {
        width = Dim.Fill()
    }

    override val focusable: Boolean get() = true

    override fun measure(maxWidth: Int, maxHeight: Int) = Size(12, 1)

    override fun paint(p: Painter) = p.slider(bounds, fraction, controlState(dragging))

    private fun snap(v: Double) = if (step > 0) min + ((v - min) / step).roundToInt() * step else v

    override fun onKey(e: KeyEvent): Boolean {
        value = when (e.key) {
            Key.Left, Key.Down -> value - step
            Key.Right, Key.Up -> value + step
            Key.PageDown -> value - step * 10
            Key.PageUp -> value + step * 10
            Key.Home -> min
            Key.End -> max
            else -> return false
        }
        return true
    }

    override fun onMouse(e: MouseEvent): Boolean {
        when (e.action) {
            MouseAction.Press, MouseAction.Drag -> {
                dragging = true
                value = snap(min + SliderGeometry.fractionAt(bounds, e.x) * (max - min))
                repaint()
            }
            MouseAction.Release -> {
                dragging = false
                repaint()
            }
            MouseAction.WheelUp, MouseAction.WheelRight -> value += step
            MouseAction.WheelDown, MouseAction.WheelLeft -> value -= step
            else -> return false
        }
        return true
    }
}
