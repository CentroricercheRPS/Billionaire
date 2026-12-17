package dev.billionaire.render

import dev.billionaire.core.Align
import dev.billionaire.core.Color
import dev.billionaire.core.Rect
import dev.billionaire.core.Style
import dev.billionaire.core.Theme
import java.awt.image.BufferedImage
import kotlin.math.max
import kotlin.math.min

enum class FontRole {
    /** Proportional UI font in graphics mode. */
    Ui,

    /** Grid-aligned monospaced font (one glyph per cell) in graphics mode. */
    Mono,
}

enum class ButtonVariant { Default, Primary, Danger }

/** The visible outline of an element casting a shadow (painters know each element's exact geometry). */
enum class ShadowShape { Box, Button, Panel }

/**
 * Where the light is for the current frame, in fractional cells (it may lie outside the screen).
 * [lighting] is null for themes with 3D relief but no cast shadows.
 */
data class Light(val x: Double, val y: Double, val lighting: dev.billionaire.core.Lighting?)

/** Interaction state of a control, used by painters to pick colors. */
data class ControlState(
    val focused: Boolean = false,
    val hovered: Boolean = false,
    val pressed: Boolean = false,
    val enabled: Boolean = true,
)

/**
 * Describes a scroll position. Shared by widgets (for hit testing) and painters (for drawing) so that the
 * thumb you see is exactly the thumb you can grab.
 */
data class ScrollMetrics(val total: Int, val visible: Int, val offset: Int) {
    val scrollable: Boolean get() = total > visible && visible > 0
    val maxOffset: Int get() = max(0, total - visible)

    /** Thumb (start, length) along a track of [length] cells; the thumb is at least one cell long. */
    fun thumb(length: Double): Pair<Double, Double> {
        if (!scrollable || length <= 0) return 0.0 to length
        val len = (length * visible / total).coerceIn(min(1.0, length), length)
        val start = if (maxOffset == 0) 0.0 else (length - len) * offset.coerceIn(0, maxOffset) / maxOffset
        return start to len
    }

    /** Scroll offset corresponding to a thumb starting at [start] on a track of [length] cells. */
    fun offsetForThumbStart(start: Double, length: Double): Int {
        val (_, len) = thumb(length)
        val free = length - len
        if (free <= 0) return 0
        return (start / free * maxOffset).let { Math.round(it).toInt() }.coerceIn(0, maxOffset)
    }
}

/**
 * Drawing API used by widgets. Coordinates are terminal cells. There are two implementations:
 * the pixel painter (Java2D, shown through the kitty graphics protocol) and the cell painter (characters
 * and colors, flushed through Mordant + JLine). Semantic operations (button, panel, scrollbar ...) let each
 * renderer use the most natural look for its medium.
 */
interface Painter {
    val theme: Theme
    val graphical: Boolean
    val cols: Int
    val rows: Int

    /** The light of this frame (set by the app); null for flat themes. */
    var light: Light?

    /** Restricts drawing to [r] (intersected with the current clip) until the matching [popClip]. */
    fun pushClip(r: Rect)
    fun popClip()

    // ------------------------------------------------------------------ primitives

    fun fill(r: Rect, color: Color)

    /** Grid text at cell ([x], [y]). Monospaced in graphics mode so it lines up with the cells. */
    fun text(x: Int, y: Int, text: String, style: Style)

    /** One line of text inside [r] with horizontal alignment, vertically centered. */
    fun textLine(
        r: Rect,
        text: String,
        style: Style,
        align: Align = Align.Start,
        font: FontRole = FontRole.Ui,
        mnemonicIndex: Int = -1,
    )

    /** Text insertion caret just before cell ([x], [y]). */
    fun caret(x: Int, y: Int)

    fun separator(r: Rect, vertical: Boolean = false)

    /** Darkens the area (modal backdrop). */
    fun dim(r: Rect, amount: Double)

    /** Drop shadow for a floating rectangle (dialogs); follows the light when there is one. */
    fun shadow(r: Rect)

    /**
     * Shadow cast by an element raised [elevation] cell heights above the surface, away from [light].
     * Does nothing without a light with [dev.billionaire.core.Lighting].
     */
    fun castShadow(r: Rect, elevation: Double, shape: ShadowShape)

    /** Draws an image scaled to fit [r], preserving its aspect ratio. */
    fun image(r: Rect, image: BufferedImage)

    // ------------------------------------------------------------------ semantic elements

    /** Container with a border and optional title; children are laid out in `r.inset(1)`. */
    fun panel(r: Rect, title: String?, focused: Boolean)

    /** Box for content widgets (text area, list); content goes in `r.inset(1)`. */
    fun frame(r: Rect, title: String?, state: ControlState)

    fun button(r: Rect, label: String, mnemonicIndex: Int, state: ControlState, variant: ButtonVariant)

    /** Input box; returns the one-row rectangle where the text goes. */
    fun field(r: Rect, state: ControlState): Rect

    fun checkbox(r: Rect, checked: Boolean, label: String, mnemonicIndex: Int, state: ControlState)
    fun radio(r: Rect, selected: Boolean, label: String, state: ControlState)
    fun scrollbar(track: Rect, vertical: Boolean, metrics: ScrollMetrics, state: ControlState)
    fun progress(r: Rect, fraction: Double)
    fun slider(r: Rect, fraction: Double, state: ControlState)
    fun tab(r: Rect, title: String, selected: Boolean, state: ControlState)
    fun bar(r: Rect)

    /** A small arrow (e.g. a dropdown's) centered in [r]: pointing down, or up when [down] is false. */
    fun chevron(r: Rect, down: Boolean, state: ControlState)
    fun keyHint(r: Rect, key: String, label: String, state: ControlState)

    /** Highlight for a selected list row / text selection. */
    fun highlight(r: Rect, color: Color)
}

/**
 * Geometry of the light, shared by both painters. Positions are fractional cells; [aspect] is the cell
 * height / width ratio, so that distances are measured in cell heights in both directions.
 */
object LightMath {
    private const val DEFAULT_UX = -0.45
    private const val DEFAULT_UY = -0.89

    /**
     * Offset (columns, rows) of the shadow of an element centered at ([cx], [cy]) and raised [elevation]
     * above the surface: the projection from a point light at height `lighting.height`.
     */
    fun shadowOffset(light: Light, cx: Double, cy: Double, elevation: Double, aspect: Double): Pair<Double, Double> {
        val lighting = light.lighting ?: return 0.0 to 0.0
        val dx = (cx - light.x) / aspect
        val dy = cy - light.y
        val k = elevation / max(lighting.height - elevation, 0.5)
        var ox = dx * k
        var oy = dy * k
        val len = kotlin.math.hypot(ox, oy)
        if (len > lighting.maxOffset) {
            ox *= lighting.maxOffset / len
            oy *= lighting.maxOffset / len
        }
        return ox * aspect to oy
    }

    /**
     * Direction towards the light from ([cx], [cy]) as a unit vector in screen space, plus how oblique the
     * light is (0 = straight above, 1 = grazing), which scales the strength of the 3D shading.
     */
    fun towardLight(light: Light?, cx: Double, cy: Double, aspect: Double): Triple<Double, Double, Double> {
        if (light == null) return Triple(DEFAULT_UX, DEFAULT_UY, 0.7)
        val height = light.lighting?.height ?: 10.0
        val dx = (light.x - cx) / aspect
        val dy = light.y - cy
        val d = kotlin.math.hypot(dx, dy)
        if (d < 1e-6) return Triple(DEFAULT_UX, DEFAULT_UY, 0.0)
        return Triple(dx / d, dy / d, d / kotlin.math.sqrt(d * d + height * height))
    }
}

/** Where the text of an input field goes (shared by both painters and the widgets' hit testing). */
object FieldGeometry {
    fun textRect(r: Rect): Rect =
        if (r.height >= 3) Rect(r.x + 2, r.y + r.height / 2, max(0, r.width - 4), 1)
        else Rect(r.x + 1, r.y, max(0, r.width - 2), 1)
}

/** Layout of a key hint ("keycap" followed by a label). */
object KeyHintGeometry {
    fun keyWidth(key: String) = dev.billionaire.core.TextUtil.width(key) + 2
    fun width(key: String, label: String) = keyWidth(key) + 1 + dev.billionaire.core.TextUtil.width(label)
    fun keyRect(r: Rect, key: String) = Rect(r.x, r.y, keyWidth(key), 1)
    fun labelRect(r: Rect, key: String) = Rect(r.x + keyWidth(key) + 1, r.y, max(0, r.width - keyWidth(key) - 1), 1)
}

/** Shared geometry for sliders so painting and mouse handling agree. */
object SliderGeometry {
    /** Fractional cell x of the knob center for value fraction [f] on a slider occupying [r]. */
    fun knobX(r: Rect, f: Double): Double = r.x + 0.5 + f.coerceIn(0.0, 1.0) * (r.width - 1)

    /** Value fraction for a pointer at fractional cell x [px]. */
    fun fractionAt(r: Rect, px: Double): Double =
        if (r.width <= 1) 0.0 else ((px - r.x - 0.5) / (r.width - 1)).coerceIn(0.0, 1.0)
}
