package dev.billionaire.render.text

import dev.billionaire.core.Align
import dev.billionaire.core.Color
import dev.billionaire.core.Rect
import dev.billionaire.core.Style
import dev.billionaire.core.TextUtil
import dev.billionaire.core.Theme
import dev.billionaire.render.ButtonVariant
import dev.billionaire.render.ControlState
import dev.billionaire.render.FieldGeometry
import dev.billionaire.render.FontRole
import dev.billionaire.render.ImageCache
import dev.billionaire.render.KeyHintGeometry
import dev.billionaire.render.Light
import dev.billionaire.render.LightMath
import dev.billionaire.render.ShadowShape
import dev.billionaire.render.Painter
import dev.billionaire.render.ScrollMetrics
import dev.billionaire.render.SliderGeometry
import java.awt.image.BufferedImage
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Character-cell implementation of [Painter]: box drawing, block elements and colors. */
class CellPainter(
    private val buf: CellBuffer,
    override val theme: Theme,
    private val images: ImageCache,
    initialClip: Rect? = null,
) : Painter {
    override val graphical: Boolean get() = false
    override var light: Light? = null
    override val cols: Int get() = buf.cols
    override val rows: Int get() = buf.rows

    private val screen = Rect(0, 0, buf.cols, buf.rows)
    private val clips = ArrayDeque<Rect>()
    private var clip = initialClip?.intersect(screen) ?: screen

    /** Caret requested during this frame (shown with the terminal's own cursor), or -1. */
    var caretX = -1
        private set
    var caretY = -1
        private set

    override fun pushClip(r: Rect) {
        clips.addLast(clip)
        clip = clip.intersect(r)
    }

    override fun popClip() {
        clip = clips.removeLastOrNull() ?: clip
    }

    private fun put(x: Int, y: Int, s: String, fg: Color, bg: Color?, attrs: Int = 0, w: Int = 1) {
        if (!clip.contains(x, y)) return
        if (w == 2 && !clip.contains(x + 1, y)) {
            buf.put(x, y, " ", 1, fg.argb, bg?.argb, attrs)
            return
        }
        buf.put(x, y, s, w, fg.argb, bg?.argb, attrs)
    }

    private fun setBg(x: Int, y: Int, color: Color) {
        if (clip.contains(x, y)) buf.bg[buf.index(x, y)] = color.argb
    }

    // ------------------------------------------------------------------ primitives

    override fun fill(r: Rect, color: Color) {
        val c = r.intersect(clip)
        for (y in c.y until c.bottom) for (x in c.x until c.right) buf.put(x, y, " ", 1, theme.text.argb, color.argb, 0)
    }

    override fun highlight(r: Rect, color: Color) {
        val c = r.intersect(clip)
        for (y in c.y until c.bottom) for (x in c.x until c.right) buf.bg[buf.index(x, y)] = color.argb
    }

    override fun text(x: Int, y: Int, text: String, style: Style) {
        if (y < clip.y || y >= clip.bottom) return
        val fg = style.fg ?: theme.text
        val attrs = style.attrs
        var cx = x
        var i = 0
        while (i < text.length && cx < clip.right) {
            val cp = text.codePointAt(i)
            val n = Character.charCount(cp)
            val w = TextUtil.cpWidth(cp)
            if (w == 0) {
                if (cp >= 0x20 && cx - 1 >= clip.x) buf.appendCombining(cx - 1, y, text.substring(i, i + n))
                i += n
                continue
            }
            if (cx >= clip.x) put(cx, y, text.substring(i, i + n), fg, style.bg, attrs, w)
            else if (w == 2 && cx + 1 >= clip.x) put(cx + 1, y, " ", fg, style.bg, attrs)
            cx += w
            i += n
        }
    }

    override fun textLine(r: Rect, text: String, style: Style, align: Align, font: FontRole, mnemonicIndex: Int) {
        if (r.isEmpty) return
        style.bg?.let { fill(r, it) }
        val t = TextUtil.truncate(text, r.width)
        val tw = TextUtil.width(t)
        val x = when (align) {
            Align.Start -> r.x
            Align.Center -> r.x + (r.width - tw) / 2
            Align.End -> r.right - tw
        }
        val y = r.y + (r.height - 1) / 2
        pushClip(r)
        val s = style.copy(bg = null)
        text(x, y, t, s)
        if (mnemonicIndex >= 0 && mnemonicIndex < t.length && t == text) {
            val cp = t.codePointAt(mnemonicIndex)
            val mx = x + TextUtil.width(t, 0, mnemonicIndex)
            put(mx, y, String(Character.toChars(cp)), s.fg ?: theme.text, null, s.attrs or Style.UNDERLINE, TextUtil.cpWidth(cp))
        }
        popClip()
    }

    override fun caret(x: Int, y: Int) {
        if (y in clip.y until clip.bottom && x >= clip.x && x <= clip.right && x < buf.cols) {
            caretX = x
            caretY = y
        }
    }

    override fun separator(r: Rect, vertical: Boolean) {
        val fg = theme.border
        if (vertical) for (y in r.y until r.bottom) put(r.x, y, "│", fg, null)
        else for (x in r.x until r.right) put(x, r.y, "─", fg, null)
    }

    override fun dim(r: Rect, amount: Double) {
        val c = r.intersect(clip)
        for (y in c.y until c.bottom) for (x in c.x until c.right) buf.shade(x, y, amount)
    }

    /** Shades the cells covered by the element's outline moved away from the light (whole cells). */
    override fun castShadow(r: Rect, elevation: Double, shape: ShadowShape) {
        val l = light ?: return
        val lighting = l.lighting ?: return
        val outline = if (shape == ShadowShape.Button) {
            if (r.height >= 3) Rect(r.x, r.y + (r.height - 3) / 2, r.width, 3) else Rect(r.x, r.y + (r.height - 1) / 2, r.width, 1)
        } else {
            r
        }
        val (ox, oy) = LightMath.shadowOffset(l, outline.x + outline.width / 2.0, outline.y + outline.height / 2.0, elevation, ASPECT)
        val dx = Math.round(ox).toInt()
        val dy = Math.round(oy).toInt()
        if (dx == 0 && dy == 0) return
        val s = outline.translate(dx, dy).intersect(clip)
        val amount = (lighting.strength * 0.65).coerceIn(0.0, 1.0)
        for (y in s.y until s.bottom) for (x in s.x until s.right) if (!outline.contains(x, y)) buf.shade(x, y, amount)
    }

    override fun shadow(r: Rect) {
        if (light?.lighting != null) return castShadow(r, 1.3, ShadowShape.Panel)
        for (y in r.y + 1..r.bottom) for (x in r.right until r.right + 2) if (clip.contains(x, y)) buf.shade(x, y, 0.6)
        for (x in r.x + 2 until r.right) if (clip.contains(x, r.bottom)) buf.shade(x, r.bottom, 0.6)
    }

    override fun image(r: Rect, image: BufferedImage) {
        if (r.isEmpty || image.width <= 0 || image.height <= 0) return
        val gw = r.width
        val gh = r.height * 2 // two "pixels" per cell, using the upper-half block
        val scale = min(gw / image.width.toDouble(), gh / image.height.toDouble())
        val w = max(1, (image.width * scale).toInt())
        val h = max(1, (image.height * scale).toInt())
        val bgColor = Color(buf.bg[buf.index(r.x.coerceIn(0, buf.cols - 1), r.y.coerceIn(0, buf.rows - 1))])
        val scaled = images.scaled(image, w, h, bgColor.rgb)
        val ox = (gw - w) / 2
        val oy = (gh - h) / 2
        for (row in 0 until r.height) {
            for (col in 0 until r.width) {
                val ix = col - ox
                if (ix !in 0 until w) continue
                val top = 2 * row - oy
                val bottom = top + 1
                val hasTop = top in 0 until h
                val hasBottom = bottom in 0 until h
                if (!hasTop && !hasBottom) continue
                val x = r.x + col
                val y = r.y + row
                if (!clip.contains(x, y)) continue
                val existing = Color(buf.bg[buf.index(x, y)])
                val t = if (hasTop) Color.rgb(scaled.getRGB(ix, top)) else existing
                val b = if (hasBottom) Color.rgb(scaled.getRGB(ix, bottom)) else existing
                buf.put(x, y, "▀", 1, t.argb, b.argb, 0)
            }
        }
    }

    // ------------------------------------------------------------------ semantic elements

    private fun border(r: Rect, color: Color, bg: Color? = null, bold: Boolean = false) =
        border(r, Sides(color, color, color, color), bg, bold)

    /** Colors of the four sides of a box (top, right, bottom, left). */
    private data class Sides(val top: Color, val right: Color, val bottom: Color, val left: Color)

    /**
     * Side colors for 3D relief: on a raised box the sides facing the light are lit and the others
     * shaded; a sunken box is the opposite.
     */
    private fun reliefSides(r: Rect, base: Color, raised: Boolean): Sides {
        val (ux, uy, _) = LightMath.towardLight(light, r.x + r.width / 2.0, r.y + r.height / 2.0, ASPECT)
        val lit = base.lighten(0.35)
        val dark = base.darken(0.35)
        fun side(facing: Boolean) = if (facing == raised) lit else dark
        return Sides(top = side(uy < -0.2), right = side(ux > 0.2), bottom = side(uy > 0.2), left = side(ux < -0.2))
    }

    private fun border(r: Rect, s: Sides, bg: Color? = null, bold: Boolean = false) {
        if (r.width < 2 || r.height < 2) return
        val x0 = r.x
        val x1 = r.right - 1
        val y0 = r.y
        val y1 = r.bottom - 1
        val a = if (bold) Style.BOLD else 0
        put(x0, y0, "╭", s.top, bg, a)
        put(x1, y0, "╮", s.top, bg, a)
        put(x0, y1, "╰", s.bottom, bg, a)
        put(x1, y1, "╯", s.bottom, bg, a)
        for (x in x0 + 1 until x1) {
            put(x, y0, "─", s.top, bg, a)
            put(x, y1, "─", s.bottom, bg, a)
        }
        for (y in y0 + 1 until y1) {
            put(x0, y, "│", s.left, bg, a)
            put(x1, y, "│", s.right, bg, a)
        }
    }

    private fun borderTitle(r: Rect, title: String, style: Style) {
        if (r.width < 6) return
        val t = TextUtil.truncate(title, r.width - 6)
        text(r.x + 2, r.y, " $t ", style)
    }

    private fun stateColor(state: ControlState) = when {
        state.focused -> theme.accent
        state.hovered -> theme.border.mix(theme.text, 0.35)
        else -> theme.border
    }

    override fun panel(r: Rect, title: String?, focused: Boolean) {
        if (r.width < 2 || r.height < 2) return
        fill(r.inset(1), theme.surface)
        if (theme.bevel && !focused) border(r, reliefSides(r, theme.border, raised = true))
        else border(r, if (focused) theme.accent else theme.border)
        if (!title.isNullOrEmpty()) borderTitle(r, title, Style(fg = if (focused) theme.accent else theme.text, bold = true))
    }

    override fun frame(r: Rect, title: String?, state: ControlState) {
        if (r.width < 2 || r.height < 2) return
        fill(r.inset(1), theme.surfaceAlt)
        if (theme.bevel && !state.focused && !state.hovered) border(r, reliefSides(r, theme.border, raised = false))
        else border(r, stateColor(state))
        if (!title.isNullOrEmpty()) {
            borderTitle(r, title, Style(fg = if (state.focused) theme.accent else theme.textMuted, bold = true))
        }
    }

    override fun button(r: Rect, label: String, mnemonicIndex: Int, state: ControlState, variant: ButtonVariant) {
        var body = when (variant) {
            ButtonVariant.Primary -> theme.accent
            ButtonVariant.Danger -> theme.error
            ButtonVariant.Default -> theme.button
        }
        if (!state.enabled) body = body.mix(theme.surface, 0.55)
        else if (state.pressed) body = body.darken(0.18)
        else if (state.hovered) body = if (variant == ButtonVariant.Default) theme.buttonHover else body.lighten(0.15)
        val textColor = when {
            !state.enabled -> theme.textMuted
            variant == ButtonVariant.Default -> theme.text
            else -> theme.onAccent
        }
        val labelStyle = Style(fg = textColor, bold = true)
        if (r.height >= 3 && r.width >= 3) {
            val ring = if (state.focused) (if (variant == ButtonVariant.Default) theme.accent else theme.text) else body
            val top = r.y + (r.height - 3) / 2
            val x0 = r.x
            val x1 = r.right - 1
            // with 3D relief the ring sides facing the light are lit (shaded when the button is pressed)
            val s = if (theme.bevel && !state.focused) reliefSides(Rect(x0, top, r.width, 3), body, raised = !state.pressed)
            else Sides(ring, ring, ring, ring)
            put(x0, top, "▗", s.top, null)
            put(x1, top, "▖", s.top, null)
            put(x0, top + 2, "▝", s.bottom, null)
            put(x1, top + 2, "▘", s.bottom, null)
            for (x in x0 + 1 until x1) {
                put(x, top, "▄", s.top, null)
                put(x, top + 2, "▀", s.bottom, null)
                put(x, top + 1, " ", textColor, body)
            }
            put(x0, top + 1, "▐", s.left, null)
            put(x1, top + 1, "▌", s.right, null)
            textLine(Rect(x0 + 1, top + 1, r.width - 2, 1), label, labelStyle, Align.Center, FontRole.Ui, mnemonicIndex)
        } else {
            if (state.focused) body = if (variant == ButtonVariant.Default) theme.accent else body.lighten(0.25)
            val fg = if (state.focused && variant == ButtonVariant.Default) theme.onAccent else textColor
            val row = Rect(r.x, r.y + (r.height - 1) / 2, r.width, 1)
            fill(row, body)
            textLine(row, label, labelStyle.copy(fg = fg), Align.Center, FontRole.Ui, mnemonicIndex)
        }
    }

    override fun field(r: Rect, state: ControlState): Rect {
        val bg = if (state.enabled) theme.surfaceAlt else theme.surface
        if (r.height >= 3) {
            fill(r.inset(1), bg)
            if (theme.bevel && !state.focused && !state.hovered) border(r, reliefSides(r, theme.border, raised = false))
            else border(r, stateColor(state))
        } else {
            val row = Rect(r.x, r.y, r.width, 1)
            fill(row, if (state.focused) bg.mix(theme.accent, 0.12) else bg)
        }
        return FieldGeometry.textRect(r)
    }

    override fun checkbox(r: Rect, checked: Boolean, label: String, mnemonicIndex: Int, state: ControlState) {
        val y = r.y
        val bracket = when {
            state.focused -> theme.accent
            state.hovered -> theme.text
            else -> theme.textMuted
        }
        put(r.x, y, "[", bracket, null, if (state.focused) Style.BOLD else 0)
        put(r.x + 1, y, if (checked) "x" else " ", theme.accent, null, Style.BOLD)
        put(r.x + 2, y, "]", bracket, null, if (state.focused) Style.BOLD else 0)
        val fg = if (state.enabled) theme.text else theme.textMuted
        textLine(Rect(r.x + 4, y, max(0, r.width - 4), 1), label, Style(fg = fg, bold = state.focused), Align.Start, FontRole.Ui, mnemonicIndex)
    }

    override fun radio(r: Rect, selected: Boolean, label: String, state: ControlState) {
        val y = r.y
        val bracket = when {
            state.focused -> theme.accent
            state.hovered -> theme.text
            else -> theme.textMuted
        }
        put(r.x, y, "(", bracket, null)
        put(r.x + 1, y, if (selected) "•" else " ", theme.accent, null, Style.BOLD)
        put(r.x + 2, y, ")", bracket, null)
        val fg = if (state.enabled) theme.text else theme.textMuted
        textLine(Rect(r.x + 4, y, max(0, r.width - 4), 1), label, Style(fg = fg, bold = state.focused))
    }

    override fun scrollbar(track: Rect, vertical: Boolean, metrics: ScrollMetrics, state: ControlState) {
        if (!metrics.scrollable || track.isEmpty) return
        val trackColor = theme.scrollTrack
        val thumbColor = if (state.hovered || state.pressed) theme.scrollThumbHover else theme.scrollThumb
        val len = if (vertical) track.height else track.width
        val (s, l) = metrics.thumb(len.toDouble())
        val start8 = (s * 8).roundToInt()
        val end8 = ((s + l) * 8).roundToInt()
        for (i in 0 until len) {
            val x = if (vertical) track.x else track.x + i
            val y = if (vertical) track.y + i else track.y
            val c0 = i * 8
            val c1 = c0 + 8
            val a = max(start8, c0)
            val b = min(end8, c1)
            when {
                b <= a -> put(x, y, " ", trackColor, trackColor)
                a == c0 && b == c1 -> put(x, y, " ", thumbColor, thumbColor)
                vertical && a == c0 -> put(x, y, LOWER[8 - (b - c0)], trackColor, thumbColor) // thumb covers the top part
                vertical -> put(x, y, LOWER[c1 - a], thumbColor, trackColor) // thumb covers the bottom part
                a == c0 -> put(x, y, LEFT[b - c0], thumbColor, trackColor) // thumb covers the left part
                else -> put(x, y, LEFT[8 - (c1 - a)], trackColor, thumbColor) // thumb covers the right part
            }
        }
    }

    override fun progress(r: Rect, fraction: Double) {
        if (r.isEmpty) return
        val track = theme.surfaceAlt.mix(theme.border, 0.35)
        val f = fraction.coerceIn(0.0, 1.0)
        val eighths = (f * r.width * 8).roundToInt()
        val y = r.y
        for (i in 0 until r.width) {
            val filled = (eighths - i * 8).coerceIn(0, 8)
            when (filled) {
                8 -> put(r.x + i, y, "█", theme.accent, track)
                0 -> put(r.x + i, y, " ", theme.accent, track)
                else -> put(r.x + i, y, LEFT[filled], theme.accent, track)
            }
        }
    }

    override fun slider(r: Rect, fraction: Double, state: ControlState) {
        if (r.isEmpty) return
        val knob = floor(SliderGeometry.knobX(r, fraction)).toInt().coerceIn(r.x, r.right - 1)
        val filledColor = if (state.enabled) theme.accent else theme.textMuted
        for (x in r.x until r.right) {
            when {
                x < knob -> put(x, r.y, "━", filledColor, null)
                x > knob -> put(x, r.y, "─", theme.border, null)
            }
        }
        val knobColor = when {
            state.focused || state.pressed -> theme.accent
            state.hovered -> theme.text
            else -> theme.text.mix(theme.textMuted, 0.3)
        }
        put(knob, r.y, "●", knobColor, null, Style.BOLD)
    }

    override fun tab(r: Rect, title: String, selected: Boolean, state: ControlState) {
        val style = when {
            selected -> Style(fg = theme.onAccent, bg = theme.accent, bold = true, underline = state.focused)
            state.hovered -> Style(fg = theme.text, bg = theme.hover)
            else -> Style(fg = theme.textMuted)
        }
        textLine(r, title, style, Align.Center)
    }

    override fun bar(r: Rect) = fill(r, theme.surface)

    override fun chevron(r: Rect, down: Boolean, state: ControlState) {
        if (r.isEmpty) return
        val color = when {
            !state.enabled -> theme.textMuted
            state.focused || state.hovered -> theme.accent
            else -> theme.textMuted
        }
        put(r.x + (r.width - 1) / 2, r.y + (r.height - 1) / 2, if (down) "▼" else "▲", color, null)
    }

    override fun keyHint(r: Rect, key: String, label: String, state: ControlState) {
        val capBg = if (state.hovered) theme.accent else theme.button
        val capFg = if (state.hovered) theme.onAccent else theme.text
        textLine(KeyHintGeometry.keyRect(r, key), key, Style(fg = capFg, bg = capBg, bold = true), Align.Center)
        textLine(KeyHintGeometry.labelRect(r, key), label, Style(fg = if (state.hovered) theme.text else theme.textMuted))
    }

    private companion object {
        // terminal cells are about twice as tall as they are wide
        const val ASPECT = 2.0

        /** Lower blocks indexed by eighths filled from the bottom. */
        val LOWER = arrayOf(" ", "▁", "▂", "▃", "▄", "▅", "▆", "▇", "█")

        /** Left blocks indexed by eighths filled from the left. */
        val LEFT = arrayOf(" ", "▏", "▎", "▍", "▌", "▋", "▊", "▉", "█")
    }
}
