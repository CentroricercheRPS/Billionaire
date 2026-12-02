package dev.billionaire.widgets

import dev.billionaire.App
import dev.billionaire.core.Align
import dev.billionaire.core.Insets
import dev.billionaire.core.KeyEvent
import dev.billionaire.core.KeyStroke
import dev.billionaire.core.MouseEvent
import dev.billionaire.core.Rect
import dev.billionaire.core.Size
import dev.billionaire.render.ControlState
import dev.billionaire.render.Painter
import dev.billionaire.render.ShadowShape
import kotlin.math.max
import kotlin.math.min

@DslMarker
annotation class BillionaireDsl

/** How a widget is sized along one axis by its parent [Box]. */
sealed class Dim {
    /** Use the widget's preferred size. */
    object Auto : Dim() {
        override fun toString() = "Auto"
    }

    /** Exactly [cells] cells. */
    data class Fixed(val cells: Int) : Dim()

    /** Share the remaining space with other [Fill] siblings, proportionally to [weight]. */
    data class Fill(val weight: Int = 1) : Dim()
}

val Int.cells: Dim get() = Dim.Fixed(this)
fun fill(weight: Int = 1): Dim = Dim.Fill(weight)

/**
 * Base class of all widgets. Coordinates are terminal cells; [bounds] is assigned by the parent's layout.
 * Mouse events carry absolute (fractional) cell coordinates.
 */
@BillionaireDsl
abstract class Widget {
    var parent: Widget? = null
        internal set
    internal var appRef: App? = null

    /** The application this widget is attached to, if any (named so that it does not shadow an `app` variable in DSL code). */
    val attachedApp: App?
        get() {
            var w: Widget? = this
            while (w != null) {
                w.appRef?.let { return it }
                w = w.parent
            }
            return null
        }

    var bounds: Rect = Rect.EMPTY
        private set

    var visible: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                requestLayout()
            }
        }

    var enabled: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                repaint()
            }
        }

    var width: Dim = Dim.Auto
        set(value) {
            field = value
            requestLayout()
        }

    var height: Dim = Dim.Auto
        set(value) {
            field = value
            requestLayout()
        }

    var margin: Insets = Insets.NONE
    var id: String? = null

    /** True while the mouse pointer is over this widget. */
    var hovered: Boolean = false
        internal set

    open val focusable: Boolean get() = false
    open val children: List<Widget> get() = emptyList()

    /** Widgets that show a text caret when focused (enables caret blinking in graphics mode). */
    open val wantsCaret: Boolean get() = false

    /**
     * Height above the surface, in cell heights. With a lighting theme, elevated widgets cast a shadow
     * onto the panel (or screen) they sit on. 0 = flat.
     */
    open val elevation: Double get() = 0.0

    /** The outline used for this widget's shadow. */
    open val shadowShape: ShadowShape get() = ShadowShape.Box

    val isFocused: Boolean get() = attachedApp?.focusedWidget === this

    val hasFocusWithin: Boolean
        get() {
            var w = attachedApp?.focusedWidget
            while (w != null) {
                if (w === this) return true
                w = w.parent
            }
            return false
        }

    val isEnabledInTree: Boolean get() = enabled && (parent?.isEnabledInTree ?: true)
    val isVisibleInTree: Boolean get() = visible && (parent?.isVisibleInTree ?: true)
    val canFocus: Boolean get() = focusable && isVisibleInTree && isEnabledInTree

    private val bindings = ArrayList<Pair<KeyStroke, () -> Unit>>()

    /** Binds a shortcut that is active while the focus is on this widget or one of its descendants. */
    fun bind(stroke: String, action: () -> Unit) {
        bindings += KeyStroke.parse(stroke) to action
    }

    internal fun runBinding(e: KeyEvent): Boolean {
        for ((k, a) in bindings) if (k.matches(e)) {
            a()
            return true
        }
        return false
    }

    /** Preferred content size given the available space (margins excluded). */
    open fun measure(maxWidth: Int, maxHeight: Int): Size = Size.ZERO

    /** Preferred size including margins and honoring [Dim.Fixed] dimensions. */
    fun preferredSize(maxWidth: Int, maxHeight: Int): Size {
        val w = width
        val h = height
        val m = measure(
            if (w is Dim.Fixed) w.cells else max(0, maxWidth - margin.horizontal),
            if (h is Dim.Fixed) h.cells else max(0, maxHeight - margin.vertical),
        )
        return Size(
            (if (w is Dim.Fixed) w.cells else m.width) + margin.horizontal,
            (if (h is Dim.Fixed) h.cells else m.height) + margin.vertical,
        )
    }

    /** Assigns the bounds; containers override this to position their children. */
    open fun layout(r: Rect) {
        bounds = r
    }

    abstract fun paint(p: Painter)

    /** Return true when the key was handled (stops propagation to the parents). */
    open fun onKey(e: KeyEvent): Boolean = false

    /** Return true when the mouse event was handled. */
    open fun onMouse(e: MouseEvent): Boolean = false

    open fun onPaste(text: String): Boolean = false

    open fun onFocusChanged(focused: Boolean) = repaint()

    open fun onHoverChanged(hovered: Boolean) = repaint()

    /** Schedules a repaint of this widget's area (the rest of the screen is left untouched). */
    fun repaint() {
        attachedApp?.requestRender(bounds)
    }

    fun requestLayout() {
        attachedApp?.requestLayout()
    }

    fun requestFocus() {
        attachedApp?.focus(this)
    }

    protected fun controlState(pressed: Boolean = false) = ControlState(isFocused, hovered, pressed, isEnabledInTree)

    /** The deepest visible widget containing the point. */
    open fun hitTest(x: Double, y: Double): Widget? {
        if (!visible || !bounds.contains(x, y)) return null
        for (c in children.asReversed()) c.hitTest(x, y)?.let { return it }
        return this
    }

    /** Depth-first walk over this widget and its descendants. */
    fun walk(action: (Widget) -> Unit) {
        action(this)
        for (c in children) c.walk(action)
    }

    fun findById(id: String): Widget? {
        if (this.id == id) return this
        for (c in children) c.findById(id)?.let { return it }
        return null
    }

    /**
     * Paints the shadows of the elevated widgets lying on this surface, before they are painted
     * themselves (so shadows are not clipped by intermediate containers). Nested panels are surfaces of
     * their own: their shadow is cast here, the shadows of their content inside them.
     */
    fun castShadowsOfDescendants(p: Painter) {
        if (p.light?.lighting == null) return
        fun visit(w: Widget) {
            for (c in w.children) {
                if (!c.visible || c.bounds.isEmpty) continue
                if (c.elevation > 0) p.castShadow(c.bounds, c.elevation, c.shadowShape)
                if (c !is Panel) visit(c)
            }
        }
        visit(this)
    }
}

/** A widget holding other widgets. */
open class Container : Widget() {
    private val items = ArrayList<Widget>()
    override val children: List<Widget> get() = items

    fun <T : Widget> add(w: T): T {
        (w.parent as? Container)?.remove(w)
        items += w
        w.parent = this
        requestLayout()
        return w
    }

    fun remove(w: Widget) {
        if (items.remove(w)) {
            w.parent = null
            requestLayout()
        }
    }

    fun clear() {
        items.forEach { it.parent = null }
        items.clear()
        requestLayout()
    }

    override fun paint(p: Painter) = paintChildren(p)

    protected fun paintChildren(p: Painter) {
        for (c in items) {
            if (!c.visible || c.bounds.isEmpty) continue
            p.pushClip(c.bounds)
            c.paint(p)
            p.popClip()
        }
    }
}

/** Stacks children vertically ([vertical] = true) or horizontally, honoring [Dim] sizes. */
open class Box(var vertical: Boolean) : Container() {
    var spacing: Int = 0
    var padding: Insets = Insets.NONE

    /** Alignment of children across the stacking axis (when they are not [Dim.Fill]). */
    var crossAlign: Align = Align.Start

    /** Alignment along the stacking axis when no child fills the remaining space. */
    var mainAlign: Align = Align.Start

    /** Space taken by decorations such as borders. */
    protected open val chrome: Insets get() = Insets.NONE

    private fun insets(): Insets {
        val c = chrome
        return Insets(c.top + padding.top, c.right + padding.right, c.bottom + padding.bottom, c.left + padding.left)
    }

    override fun measure(maxWidth: Int, maxHeight: Int): Size {
        val ins = insets()
        val innerW = max(0, maxWidth - ins.horizontal)
        val innerH = max(0, maxHeight - ins.vertical)
        var main = 0
        var cross = 0
        var n = 0
        for (c in children) {
            if (!c.visible) continue
            val s = c.preferredSize(innerW, innerH)
            if (vertical) {
                main += s.height
                cross = max(cross, s.width)
            } else {
                main += s.width
                cross = max(cross, s.height)
            }
            n++
        }
        if (n > 1) main += spacing * (n - 1)
        return if (vertical) Size(cross + ins.horizontal, main + ins.vertical)
        else Size(main + ins.horizontal, cross + ins.vertical)
    }

    override fun layout(r: Rect) {
        super.layout(r)
        val inner = r.inset(insets())
        val vis = children.filter { it.visible }
        if (vis.isEmpty()) return
        val n = vis.size
        val mainAvail = (if (vertical) inner.height else inner.width) - spacing * (n - 1)
        val sizes = IntArray(n)
        val prefs = arrayOfNulls<Size>(n)
        var used = 0
        var weights = 0
        for ((i, c) in vis.withIndex()) {
            val d = if (vertical) c.height else c.width
            val marginMain = if (vertical) c.margin.vertical else c.margin.horizontal
            when (d) {
                is Dim.Fixed -> sizes[i] = d.cells + marginMain
                is Dim.Fill -> weights += d.weight
                Dim.Auto -> {
                    val p = c.preferredSize(inner.width, inner.height)
                    prefs[i] = p
                    sizes[i] = if (vertical) p.height else p.width
                }
            }
            used += sizes[i]
        }
        val free = mainAvail - used
        if (weights > 0 && free > 0) {
            var given = 0
            var last = -1
            for ((i, c) in vis.withIndex()) {
                val d = if (vertical) c.height else c.width
                if (d is Dim.Fill) {
                    val share = free * d.weight / weights
                    sizes[i] = share
                    given += share
                    last = i
                }
            }
            if (last >= 0) sizes[last] += free - given
        }
        var pos = if (vertical) inner.y else inner.x
        if (weights == 0 && free > 0) {
            pos += when (mainAlign) {
                Align.Start -> 0
                Align.Center -> free / 2
                Align.End -> free
            }
        }
        val crossAvail = if (vertical) inner.width else inner.height
        val crossStart = if (vertical) inner.x else inner.y
        for ((i, c) in vis.withIndex()) {
            val crossD = if (vertical) c.width else c.height
            val marginCross = if (vertical) c.margin.horizontal else c.margin.vertical
            val crossSize = when (crossD) {
                is Dim.Fill -> crossAvail
                is Dim.Fixed -> min(crossD.cells + marginCross, crossAvail)
                Dim.Auto -> {
                    val p = prefs[i] ?: c.preferredSize(inner.width, inner.height)
                    min(if (vertical) p.width else p.height, crossAvail)
                }
            }
            val crossPos = crossStart + when (crossAlign) {
                Align.Start -> 0
                Align.Center -> (crossAvail - crossSize) / 2
                Align.End -> crossAvail - crossSize
            }
            val size = max(0, sizes[i])
            val outer = if (vertical) Rect(crossPos, pos, crossSize, size) else Rect(pos, crossPos, size, crossSize)
            c.layout(outer.inset(c.margin))
            pos += size + spacing
        }
    }
}

/** Vertical stack. */
open class Column : Box(vertical = true) {
    init {
        width = Dim.Fill()
    }
}

/** Horizontal stack. */
open class Row : Box(vertical = false) {
    init {
        width = Dim.Fill()
    }
}

/** A bordered container with an optional title (children are stacked vertically). */
open class Panel(title: String? = null) : Box(vertical = true) {
    var title: String? = title
        set(value) {
            field = value
            repaint()
        }

    override val chrome: Insets get() = Insets.all(1)

    init {
        width = Dim.Fill()
        height = Dim.Fill()
        padding = Insets(0, 1, 0, 1)
    }

    override val elevation: Double get() = 0.2
    override val shadowShape: ShadowShape get() = ShadowShape.Panel

    override fun paint(p: Painter) {
        p.panel(bounds, title, hasFocusWithin)
        castShadowsOfDescendants(p)
        paintChildren(p)
    }
}

/** Empty space that expands (in both directions) to fill the parent. */
class Spacer(weight: Int = 1) : Widget() {
    init {
        width = Dim.Fill(weight)
        height = Dim.Fill(weight)
    }

    override fun paint(p: Painter) {}
}

/** A thin horizontal (or vertical) line. */
class Separator(val vertical: Boolean = false) : Widget() {
    init {
        if (vertical) {
            width = Dim.Fixed(1)
            height = Dim.Fill()
        } else {
            width = Dim.Fill()
            height = Dim.Fixed(1)
        }
    }

    override fun measure(maxWidth: Int, maxHeight: Int) = Size(1, 1)

    override fun paint(p: Painter) = p.separator(bounds, vertical)
}
