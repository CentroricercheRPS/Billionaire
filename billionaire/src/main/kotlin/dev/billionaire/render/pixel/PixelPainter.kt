package dev.billionaire.render.pixel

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
import dev.billionaire.render.Painter
import dev.billionaire.render.ScrollMetrics
import dev.billionaire.render.ShadowShape
import dev.billionaire.render.SliderGeometry
import java.awt.geom.AffineTransform
import java.awt.geom.Point2D
import kotlin.math.abs
import kotlin.math.hypot
import java.awt.BasicStroke
import java.awt.Font
import java.awt.GradientPaint
import java.awt.Graphics2D
import java.awt.Rectangle
import java.awt.RenderingHints
import java.awt.Shape
import java.awt.geom.Area
import java.awt.geom.Ellipse2D
import java.awt.geom.Path2D
import java.awt.geom.Rectangle2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import kotlin.math.max
import kotlin.math.min

/** Java2D implementation of [Painter]: anti-aliased shapes, gradients and real fonts. */
class PixelPainter(
    private val g: Graphics2D,
    override val theme: Theme,
    private val fonts: FontSet,
    override val cols: Int,
    override val rows: Int,
    private val caretVisible: Boolean,
    private val images: ImageCache,
) : Painter {
    override val graphical: Boolean get() = true
    override var light: Light? = null

    private val cw = fonts.cellWidth
    private val ch = fonts.cellHeight
    private val aspect = ch.toDouble() / cw
    private val clipStack = ArrayDeque<Shape?>()
    private val radius = min(ch * 0.42, 9.0)
    private val bevel get() = theme.bevel

    // ------------------------------------------------------------------ lighting

    /** Unit vector (screen space) from a pixel position towards the light, and the light's obliqueness. */
    private fun toLight(x: Double, y: Double) = LightMath.towardLight(light, x / cw, y / ch, aspect)

    /** Shape geometry is shared by drawing and shadow casting. */
    private fun buttonShape(r: Rect): RoundRectangle2D.Double {
        val pr = pxRect(r)
        val padY = if (r.height >= 3) ch * 0.5 else 1.5
        val padX = max(1.5, cw * 0.2)
        val h = pr.height - 2 * padY
        return round(pr.x + padX, pr.y + padY, pr.width - 2 * padX, h, min(h / 2, radius + 1))
    }

    private fun panelShape(r: Rect): RoundRectangle2D.Double {
        val pr = pxRect(r)
        return round(pr.x + cw / 2.0, pr.y + ch / 2.0, pr.width - cw.toDouble(), pr.height - ch.toDouble(), radius)
    }

    private fun grown(s: RoundRectangle2D, d: Double, dx: Double, dy: Double) =
        RoundRectangle2D.Double(s.x - d + dx, s.y - d + dy, s.width + 2 * d, s.height + 2 * d, s.arcWidth + 2 * d, s.arcHeight + 2 * d)

    /** Gradient across [shape] along the light direction: [near] faces the light, [far] faces away. */
    private fun lightGradient(shape: Shape, near: java.awt.Color, far: java.awt.Color): GradientPaint {
        val b = shape.bounds2D
        val (ux, uy, _) = toLight(b.centerX, b.centerY)
        val ext = max(1.0, abs(ux) * b.width / 2 + abs(uy) * b.height / 2)
        return GradientPaint(
            (b.centerX + ux * ext).toFloat(), (b.centerY + uy * ext).toFloat(), near,
            (b.centerX - ux * ext).toFloat(), (b.centerY - uy * ext).toFloat(), far,
        )
    }

    /** Raised relief: brighter on the side facing the light, with a lit rim and a shaded one. */
    private fun raised(shape: Shape, base: Color, intensity: Double = 1.0) {
        val b = shape.bounds2D
        val s = 0.35 + 0.65 * toLight(b.centerX, b.centerY).third
        val k = intensity * s
        g.paint = lightGradient(shape, awt(base.lighten(0.08 + 0.22 * k)), awt(base.darken(0.10 + 0.28 * k)))
        g.fill(shape)
        g.stroke = BasicStroke(1.2f)
        g.paint = lightGradient(
            shape,
            java.awt.Color(255, 255, 255, (40 + 120 * k).toInt().coerceIn(0, 255)),
            java.awt.Color(0, 0, 0, (30 + 110 * k).toInt().coerceIn(0, 255)),
        )
        g.draw(shape)
        g.stroke = BasicStroke(1f)
    }

    /** Sunken relief: the rim facing the light casts an inner shadow, the opposite rim catches light. */
    private fun sunken(shape: Shape, base: Color, intensity: Double = 1.0) {
        g.color = awt(base)
        g.fill(shape)
        val b = shape.bounds2D
        val (ux, uy, obl) = toLight(b.centerX, b.centerY)
        val k = intensity * (0.4 + 0.6 * obl)
        val oldClip = g.clip
        g.clip(shape)
        for (step in 1..3) {
            val d = step * max(1.2, ch / 12.0)
            val band = Area(shape)
            band.subtract(Area(AffineTransform.getTranslateInstance(-ux * d, -uy * d).createTransformedShape(shape)))
            g.color = java.awt.Color(0, 0, 0, (22 * k).toInt().coerceIn(1, 255))
            g.fill(band)
        }
        g.clip = oldClip
        g.stroke = BasicStroke(1.2f)
        g.paint = lightGradient(
            shape,
            java.awt.Color(0, 0, 0, (60 + 90 * k).toInt().coerceIn(0, 255)),
            java.awt.Color(255, 255, 255, (25 + 80 * k).toInt().coerceIn(0, 255)),
        )
        g.draw(shape)
        g.stroke = BasicStroke(1f)
    }

    /** A glossy ball lit from the light (radio dots, slider knobs), optionally casting a shadow. */
    private fun sphere(cx: Double, cy: Double, r: Double, base: Color, elevation: Double = 0.0) {
        val (ux, uy, obl) = toLight(cx, cy)
        val l = light
        if (elevation > 0 && l?.lighting != null) {
            val (ox, oy) = LightMath.shadowOffset(l, cx / cw, cy / ch, elevation, aspect)
            val sx = ox * cw
            val sy = oy * ch
            g.color = java.awt.Color(0, 0, 0, (l.lighting.strength * 255 / 4).toInt().coerceIn(1, 255))
            for (i in 4 downTo 1) {
                val rr = r + i * 0.8
                g.fill(Ellipse2D.Double(cx + sx - rr, cy + sy - rr, 2 * rr, 2 * rr))
            }
        }
        val reach = r * (0.25 + 0.35 * obl)
        val paint = java.awt.RadialGradientPaint(
            Point2D.Double(cx, cy), (r * 1.1).toFloat(), Point2D.Double(cx + ux * reach, cy + uy * reach),
            floatArrayOf(0f, 0.55f, 1f),
            arrayOf(awt(base.lighten(0.6)), awt(base), awt(base.darken(0.45))),
            java.awt.MultipleGradientPaint.CycleMethod.NO_CYCLE,
        )
        g.paint = paint
        g.fill(Ellipse2D.Double(cx - r, cy - r, 2 * r, 2 * r))
    }

    /** Soft shadow of [shape] lifted [elevation] cell heights, projected away from the light. */
    private fun dropShadow(shape: RoundRectangle2D, elevation: Double) {
        val l = light ?: return
        val lighting = l.lighting ?: return
        val (ox, oy) = LightMath.shadowOffset(l, shape.centerX / cw, shape.centerY / ch, elevation, aspect)
        val oxPx = ox * cw
        val oyPx = oy * ch
        val blur = 2.0 + elevation * ch * 0.3 + hypot(oxPx, oyPx) * 0.45
        val layers = 7
        val alpha = (lighting.strength * 255 * 1.35 / layers).toInt().coerceIn(1, 255)
        g.color = java.awt.Color(0, 0, 0, alpha)
        for (i in layers downTo 1) g.fill(grown(shape, blur * i / layers - blur * 0.35, oxPx, oyPx))
    }

    override fun castShadow(r: Rect, elevation: Double, shape: ShadowShape) {
        if (light?.lighting == null || r.isEmpty) return
        val s = when (shape) {
            ShadowShape.Button -> buttonShape(r)
            ShadowShape.Panel -> panelShape(r)
            ShadowShape.Box -> pxRect(r).let { round(it.x.toDouble(), it.y.toDouble(), it.width.toDouble(), it.height.toDouble(), radius) }
        }
        dropShadow(s, elevation)
    }

    private fun awt(c: Color) = java.awt.Color(c.argb, true)
    private fun px(x: Int) = x * cw
    private fun py(y: Int) = y * ch
    private fun pxRect(r: Rect) = Rectangle(px(r.x), py(r.y), r.width * cw, r.height * ch)
    private fun round(x: Double, y: Double, w: Double, h: Double, r: Double) =
        RoundRectangle2D.Double(x, y, max(0.0, w), max(0.0, h), r * 2, r * 2)

    private fun fg(style: Style, base: Color = theme.text): Color {
        val c = style.fg ?: base
        return if (style.dim) c.mix(theme.surface, 0.45) else c
    }

    override fun pushClip(r: Rect) {
        clipStack.addLast(g.clip)
        g.clipRect(px(r.x), py(r.y), r.width * cw, r.height * ch)
    }

    override fun popClip() {
        if (clipStack.isNotEmpty()) g.clip = clipStack.removeLast()
    }

    // ------------------------------------------------------------------ primitives

    override fun fill(r: Rect, color: Color) {
        g.color = awt(color)
        g.fillRect(px(r.x), py(r.y), r.width * cw, r.height * ch)
    }

    override fun highlight(r: Rect, color: Color) {
        g.color = awt(color)
        val pr = pxRect(r)
        g.fill(round(pr.x.toDouble(), pr.y + 1.0, pr.width.toDouble(), pr.height - 2.0, min(4.0, ch / 4.0)))
    }

    override fun text(x: Int, y: Int, text: String, style: Style) {
        if (text.isEmpty()) return
        val width = TextUtil.width(text)
        style.bg?.let { fill(Rect(x, y, width, 1), it) }
        g.color = awt(fg(style))
        val font = fonts.mono(style.bold, style.italic)
        val base = (py(y) + fonts.monoBaseline).toFloat()
        val run = StringBuilder()
        var runCol = x
        var col = x
        var i = 0
        fun flush() {
            if (run.isNotEmpty()) {
                g.font = font
                g.drawString(run.toString(), px(runCol).toFloat(), base)
                run.setLength(0)
            }
        }
        while (i < text.length) {
            val next = TextUtil.nextIndex(text, i)
            val w = TextUtil.width(text, i, next)
            val c = text[i]
            if (w == 0) {
                i = next
                continue
            }
            if (next == i + 1 && c.code in 0x21..0x7e) {
                if (run.isEmpty()) runCol = col
                run.append(c)
            } else {
                flush()
                if (c != ' ') glyph(text.substring(i, next), col, y, w, base, style)
            }
            col += w
            i = next
        }
        flush()
        decorate(style, px(x).toDouble(), base.toDouble(), width * cw.toDouble())
    }

    private fun glyph(s: String, col: Int, row: Int, w: Int, base: Float, style: Style) {
        if (s.length == 1 && BlockGlyphs.draw(g, s[0], px(col), py(row), cw, ch)) return
        val primary = fonts.mono(style.bold, style.italic)
        val f = if (primary.canDisplayUpTo(s) == -1) primary else fonts.monoFallback(style.bold, style.italic)
        g.font = f
        val adv = f.getStringBounds(s, fonts.frc).width
        g.drawString(s, (px(col) + (w * cw - adv) / 2).toFloat(), base)
    }

    private fun decorate(style: Style, x: Double, base: Double, w: Double) {
        val t = max(1.0, ch / 18.0)
        if (style.underline) g.fill(Rectangle2D.Double(x, base + max(1.0, ch / 10.0), w, t))
        if (style.strikethrough) g.fill(Rectangle2D.Double(x, base - ch * 0.28, w, t))
    }

    override fun textLine(r: Rect, text: String, style: Style, align: Align, font: FontRole, mnemonicIndex: Int) {
        if (r.isEmpty || text.isEmpty()) return
        if (font == FontRole.Mono) {
            val t = TextUtil.truncate(text, r.width)
            val tw = TextUtil.width(t)
            val x = when (align) {
                Align.Start -> r.x
                Align.Center -> r.x + (r.width - tw) / 2
                Align.End -> r.right - tw
            }
            val y = r.y + (r.height - 1) / 2
            style.bg?.let { fill(r, it) }
            text(x, y, t, style.copy(bg = null))
            if (mnemonicIndex in t.indices) {
                val mx = x + TextUtil.width(t, 0, mnemonicIndex)
                g.fill(Rectangle2D.Double(px(mx).toDouble(), py(y) + fonts.monoBaseline + 2.0, cw.toDouble(), max(1.0, ch / 16.0)))
            }
            return
        }
        style.bg?.let { fill(r, it) }
        val f = fonts.uiFor(text, style.bold, style.italic)
        val pr = pxRect(r)
        val textW = f.getStringBounds(text, fonts.frc).width
        val avail = pr.width.toDouble()
        val scale = if (textW > avail && textW > 0) avail / textW else 1.0
        val drawW = textW * scale
        val x = when (align) {
            Align.Start -> pr.x.toDouble()
            Align.Center -> pr.x + (avail - drawW) / 2
            Align.End -> pr.x + avail - drawW
        }
        val lm = f.getLineMetrics(text, fonts.frc)
        val baseline = pr.y + (pr.height - (lm.ascent + lm.descent)) / 2.0 + lm.ascent
        g.color = awt(fg(style))
        g.font = f
        if (scale < 1.0) {
            val old = g.transform
            g.translate(x, baseline)
            g.scale(scale, 1.0)
            g.drawString(text, 0f, 0f)
            g.transform = old
        } else {
            g.drawString(text, x.toFloat(), baseline.toFloat())
        }
        if (mnemonicIndex in text.indices) {
            val pre = f.getStringBounds(text, 0, mnemonicIndex, fonts.frc).width * scale
            val cwid = f.getStringBounds(text, mnemonicIndex, mnemonicIndex + 1, fonts.frc).width * scale
            g.fill(Rectangle2D.Double(x + pre, baseline + 1.5, cwid, max(1.0, ch / 16.0)))
        }
        decorate(style, x, baseline, drawW)
    }

    override fun caret(x: Int, y: Int) {
        if (!caretVisible) return
        g.color = awt(theme.accent)
        val w = max(2, cw / 5)
        g.fillRect(px(x) - w / 2, py(y) + ch / 8, w, ch - ch / 4)
    }

    override fun separator(r: Rect, vertical: Boolean) {
        g.color = awt(theme.border)
        if (vertical) g.fillRect(px(r.x) + cw / 2, py(r.y) + 2, 1, r.height * ch - 4)
        else g.fillRect(px(r.x) + 2, py(r.y) + ch / 2, r.width * cw - 4, 1)
    }

    override fun dim(r: Rect, amount: Double) {
        g.color = java.awt.Color(0, 0, 0, (amount.coerceIn(0.0, 1.0) * 255).toInt())
        g.fill(pxRect(r))
    }

    override fun shadow(r: Rect) {
        if (light?.lighting != null) {
            dropShadow(panelShape(r), 1.3)
            return
        }
        val pr = pxRect(r)
        val layers = 9
        for (i in layers downTo 1) {
            val grow = i * 1.7
            g.color = java.awt.Color(0, 0, 0, 13)
            g.fill(round(pr.x - grow + 1, pr.y - grow + ch * 0.35, pr.width + 2 * grow - 2, pr.height + 2 * grow - 2, radius + grow))
        }
    }

    override fun image(r: Rect, image: BufferedImage) {
        val pr = pxRect(r)
        if (pr.width <= 0 || pr.height <= 0 || image.width <= 0 || image.height <= 0) return
        val scale = min(pr.width / image.width.toDouble(), pr.height / image.height.toDouble())
        val w = max(1, (image.width * scale).toInt())
        val h = max(1, (image.height * scale).toInt())
        val scaled = images.scaled(image, w, h)
        val x = pr.x + (pr.width - w) / 2
        val y = pr.y + (pr.height - h) / 2
        val oldClip = g.clip
        g.clip(round(x.toDouble(), y.toDouble(), w.toDouble(), h.toDouble(), radius))
        g.drawImage(scaled, x, y, null)
        g.clip = oldClip
    }

    // ------------------------------------------------------------------ semantic elements

    override fun panel(r: Rect, title: String?, focused: Boolean) {
        if (r.width < 2 || r.height < 2) return
        val pr = pxRect(r)
        val shape = panelShape(r)
        if (bevel) {
            raised(shape, theme.surface, 0.35)
            if (!focused) return panelTitle(r, title, focused)
        } else {
            g.color = awt(theme.surface)
            g.fill(shape)
        }
        g.color = awt(if (focused) theme.accent else theme.border)
        g.stroke = BasicStroke(if (focused) 1.6f else 1f)
        if (title.isNullOrEmpty()) {
            g.draw(shape)
        } else {
            val f = fonts.uiFor(title, bold = true, italic = false)
            val tw = f.getStringBounds(title, fonts.frc).width
            val maxW = pr.width - cw * 4.0
            val drawW = min(tw, maxW)
            val tx = pr.x + cw * 2.0
            val gap = Rectangle2D.Double(tx - cw * 0.5, pr.y.toDouble(), drawW + cw.toDouble(), ch.toDouble())
            val oldClip = g.clip
            val area = Area(oldClip ?: Rectangle(0, 0, cols * cw, rows * ch))
            area.subtract(Area(gap))
            g.clip = area
            g.draw(shape)
            g.clip = oldClip
            panelTitle(r, title, focused)
        }
        g.stroke = BasicStroke(1f)
    }

    private fun panelTitle(r: Rect, title: String?, focused: Boolean) {
        if (title.isNullOrEmpty()) return
        val style = Style(fg = if (focused) theme.accent else theme.text, bold = true)
        val tr = Rect(r.x + 2, r.y, max(1, r.width - 4), 1)
        if (bevel) {
            // an engraved plate on the top rim
            val f = fonts.uiFor(title, bold = true, italic = false)
            val tw = min(f.getStringBounds(title, fonts.frc).width, tr.width * cw.toDouble())
            val plate = round(px(tr.x) - cw * 0.6, py(tr.y) + ch * 0.12, tw + cw * 1.2, ch * 0.76, ch * 0.38)
            raised(plate, if (focused) theme.accent.darken(0.45) else theme.surfaceAlt, 0.7)
        }
        textLine(tr, title, style)
    }

    override fun frame(r: Rect, title: String?, state: ControlState) {
        if (r.width < 2 || r.height < 2) return
        val pr = pxRect(r)
        val shape = round(pr.x + 1.5, pr.y + 1.5, pr.width - 3.0, pr.height - 3.0, radius)
        if (bevel) {
            sunken(shape, theme.surfaceAlt, 0.8)
            if (state.focused || state.hovered) borderStroke(shape, state)
        } else {
            g.color = awt(theme.surfaceAlt)
            g.fill(shape)
            borderStroke(shape, state)
        }
        if (!title.isNullOrEmpty()) {
            val style = Style(fg = if (state.focused) theme.accent else theme.textMuted, bold = true)
            textLine(Rect(r.x + 1, r.y, max(1, r.width - 2), 1), title, style)
        }
    }

    private fun borderStroke(shape: Shape, state: ControlState) {
        when {
            state.focused -> {
                g.color = awt(theme.accent.withAlpha(70))
                g.stroke = BasicStroke(4f)
                g.draw(shape)
                g.color = awt(theme.accent)
                g.stroke = BasicStroke(1.5f)
            }
            state.hovered -> {
                g.color = awt(theme.border.mix(theme.text, 0.25))
                g.stroke = BasicStroke(1.2f)
            }
            else -> {
                g.color = awt(theme.border)
                g.stroke = BasicStroke(1f)
            }
        }
        g.draw(shape)
        g.stroke = BasicStroke(1f)
    }

    override fun button(r: Rect, label: String, mnemonicIndex: Int, state: ControlState, variant: ButtonVariant) {
        val shape = buttonShape(r)
        val x = shape.x
        val y = shape.y
        val w = shape.width
        val h = shape.height
        val rad = shape.arcWidth / 2
        var base = when (variant) {
            ButtonVariant.Primary -> theme.accent
            ButtonVariant.Danger -> theme.error
            ButtonVariant.Default -> theme.button
        }
        if (!state.enabled) base = base.mix(theme.surface, 0.55)
        else if (state.pressed) base = base.darken(0.14)
        else if (state.hovered) base = if (variant == ButtonVariant.Default) theme.buttonHover else base.lighten(0.12)
        if (bevel) {
            if (state.pressed) sunken(shape, base) else raised(shape, base, if (state.enabled) 1.0 else 0.4)
        } else {
            if (state.enabled && !state.pressed) {
                g.color = java.awt.Color(0, 0, 0, if (theme.dark) 90 else 40)
                g.fill(round(x, y + 1.5, w, h, rad))
            }
            g.paint = GradientPaint(0f, y.toFloat(), awt(base.lighten(0.07)), 0f, (y + h).toFloat(), awt(base.darken(0.06)))
            g.fill(shape)
            // top highlight
            g.color = java.awt.Color(255, 255, 255, if (state.pressed) 0 else 26)
            g.stroke = BasicStroke(1f)
            g.draw(round(x + 0.5, y + 0.5, w - 1, h - 1, rad))
        }
        if (state.focused) {
            g.color = awt(theme.accent.withAlpha(110))
            g.stroke = BasicStroke(2.5f)
            g.draw(round(x - 2.0, y - 2.0, w + 4, h + 4, rad + 2))
            g.stroke = BasicStroke(1f)
        }
        val textColor = when {
            !state.enabled -> theme.textMuted
            variant == ButtonVariant.Default -> theme.text
            else -> theme.onAccent
        }
        val old = g.transform
        if (state.pressed) g.translate(0.0, 1.0)
        textLine(r, label, Style(fg = textColor, bold = true), Align.Center, FontRole.Ui, mnemonicIndex)
        g.transform = old
    }

    override fun field(r: Rect, state: ControlState): Rect {
        val pr = pxRect(r)
        val shape = if (r.height >= 3) {
            round(pr.x + 1.5, pr.y + ch * 0.32, pr.width - 3.0, pr.height - ch * 0.64, radius)
        } else {
            round(pr.x + 0.5, pr.y + 1.0, pr.width - 1.0, pr.height - 2.0, min(radius, ch / 3.0))
        }
        val base = if (state.enabled) theme.surfaceAlt else theme.surface
        if (bevel) {
            sunken(shape, base)
            if (state.focused || state.hovered) borderStroke(shape, state)
        } else {
            g.color = awt(base)
            g.fill(shape)
            borderStroke(shape, state)
        }
        return FieldGeometry.textRect(r)
    }

    override fun checkbox(r: Rect, checked: Boolean, label: String, mnemonicIndex: Int, state: ControlState) {
        val pr = pxRect(r)
        val size = min(ch - 5.0, cw * 2.0)
        val bx = pr.x + (3 * cw - size) / 2.0
        val by = pr.y + (ch - size) / 2.0
        val box = round(bx, by, size, size, size * 0.22)
        if (bevel) {
            if (checked) raised(box, if (state.hovered) theme.accent.lighten(0.12) else theme.accent, 0.8)
            else sunken(box, theme.surfaceAlt, 0.8)
        }
        if (checked) {
            if (!bevel) {
                g.color = awt(if (state.hovered) theme.accent.lighten(0.12) else theme.accent)
                g.fill(box)
            }
            g.color = awt(theme.onAccent)
            g.stroke = BasicStroke((size / 7).toFloat(), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            val p = Path2D.Double()
            p.moveTo(bx + size * 0.24, by + size * 0.53)
            p.lineTo(bx + size * 0.43, by + size * 0.71)
            p.lineTo(bx + size * 0.77, by + size * 0.31)
            g.draw(p)
        } else if (!bevel || state.hovered) {
            if (!bevel) {
                g.color = awt(theme.surfaceAlt)
                g.fill(box)
            }
            g.color = awt(if (state.hovered) theme.accent else theme.border.mix(theme.text, 0.15))
            g.stroke = BasicStroke(1.3f)
            g.draw(box)
        }
        if (state.focused) {
            g.color = awt(theme.accent.withAlpha(120))
            g.stroke = BasicStroke(2f)
            g.draw(round(bx - 2.5, by - 2.5, size + 5, size + 5, size * 0.3))
        }
        g.stroke = BasicStroke(1f)
        val fgc = if (state.enabled) theme.text else theme.textMuted
        textLine(Rect(r.x + 4, r.y, max(0, r.width - 4), 1), label, Style(fg = fgc), Align.Start, FontRole.Ui, mnemonicIndex)
    }

    override fun radio(r: Rect, selected: Boolean, label: String, state: ControlState) {
        val pr = pxRect(r)
        val size = min(ch - 5.0, cw * 2.0)
        val bx = pr.x + (3 * cw - size) / 2.0
        val by = pr.y + (ch - size) / 2.0
        val circle = Ellipse2D.Double(bx, by, size, size)
        if (bevel) {
            sunken(circle, theme.surfaceAlt, 0.9)
            if (state.hovered) {
                g.color = awt(theme.accent)
                g.draw(circle)
            }
            if (selected) {
                val d = size * 0.5
                sphere(bx + size / 2, by + size / 2, d / 2, theme.accent)
            }
        } else {
            g.color = awt(theme.surfaceAlt)
            g.fill(circle)
            g.color = awt(
                when {
                    selected -> theme.accent
                    state.hovered -> theme.accent
                    else -> theme.border.mix(theme.text, 0.15)
                },
            )
            g.stroke = BasicStroke(if (selected) 2f else 1.3f)
            g.draw(circle)
            if (selected) {
                val d = size * 0.45
                g.fill(Ellipse2D.Double(bx + (size - d) / 2, by + (size - d) / 2, d, d))
            }
        }
        if (state.focused) {
            g.color = awt(theme.accent.withAlpha(120))
            g.stroke = BasicStroke(2f)
            g.draw(Ellipse2D.Double(bx - 2.5, by - 2.5, size + 5, size + 5))
        }
        g.stroke = BasicStroke(1f)
        val fgc = if (state.enabled) theme.text else theme.textMuted
        textLine(Rect(r.x + 4, r.y, max(0, r.width - 4), 1), label, Style(fg = fgc))
    }

    override fun scrollbar(track: Rect, vertical: Boolean, metrics: ScrollMetrics, state: ControlState) {
        if (!metrics.scrollable || track.isEmpty) return
        val pr = pxRect(track)
        val active = state.hovered || state.pressed
        val thick = if (active) max(6.0, cw * 0.62) else max(4.0, cw * 0.42)
        val thumbColor = if (active) theme.scrollThumbHover else theme.scrollThumb
        val trackShape: RoundRectangle2D
        val thumbShape: RoundRectangle2D
        if (vertical) {
            val (s, l) = metrics.thumb(track.height.toDouble())
            val x = pr.x + (cw - thick) / 2.0
            trackShape = round(x, pr.y + 1.0, thick, pr.height - 2.0, thick / 2)
            thumbShape = round(x, pr.y + s * ch + 1.0, thick, l * ch - 2.0, thick / 2)
        } else {
            val (s, l) = metrics.thumb(track.width.toDouble())
            val y = pr.y + (ch - thick) / 2.0
            trackShape = round(pr.x + 1.0, y, pr.width - 2.0, thick, thick / 2)
            thumbShape = round(pr.x + s * cw + 1.0, y, l * cw - 2.0, thick, thick / 2)
        }
        if (bevel) {
            sunken(trackShape, theme.scrollTrack, 0.6)
            raised(thumbShape, thumbColor, 0.8)
        } else {
            g.color = awt(theme.scrollTrack)
            g.fill(trackShape)
            g.color = awt(thumbColor)
            g.fill(thumbShape)
        }
    }

    override fun progress(r: Rect, fraction: Double) {
        val pr = pxRect(r)
        val h = max(6.0, ch * 0.45)
        val y = pr.y + (ch - h) / 2.0
        val x = pr.x + 1.0
        val w = pr.width - 2.0
        val track = round(x, y, w, h, h / 2)
        val f = fraction.coerceIn(0.0, 1.0)
        if (bevel) {
            sunken(track, theme.surfaceAlt.mix(theme.border, 0.2))
            if (f > 0) raised(round(x + 1, y + 1, max(h - 2, (w - 2) * f), h - 2, (h - 2) / 2), theme.accent, 0.9)
            return
        }
        g.color = awt(theme.surfaceAlt.mix(theme.border, 0.35))
        g.fill(track)
        if (f > 0) {
            val oldClip = g.clip
            g.clip(track)
            val fw = max(h, w * f)
            g.paint = GradientPaint(x.toFloat(), 0f, awt(theme.accent.mix(theme.success, 0.15)), (x + w).toFloat(), 0f, awt(theme.accent.lighten(0.15)))
            g.fill(round(x, y, fw, h, h / 2))
            g.color = java.awt.Color(255, 255, 255, 45)
            g.fill(Rectangle2D.Double(x, y, fw, h / 2.6))
            g.clip = oldClip
        }
    }

    override fun slider(r: Rect, fraction: Double, state: ControlState) {
        val pr = pxRect(r)
        val cy = pr.y + ch / 2.0
        val x0 = (r.x + 0.5) * cw
        val x1 = (r.right - 0.5) * cw
        val kx = SliderGeometry.knobX(r, fraction) * cw
        val th = max(4.0, ch * 0.2)
        val kr = ch * (if (state.hovered || state.pressed) 0.4 else 0.35)
        if (bevel) {
            val t = max(5.0, ch * 0.26)
            sunken(round(x0, cy - t / 2, x1 - x0, t, t / 2), theme.surfaceAlt.mix(theme.border, 0.3), 0.8)
            if (kx - x0 > 2) {
                g.color = awt(if (state.enabled) theme.accent.darken(0.15) else theme.textMuted)
                g.fill(round(x0 + 1, cy - t / 2 + 1, kx - x0 - 2, t - 2, (t - 2) / 2))
            }
            if (state.focused) {
                g.color = awt(theme.accent.withAlpha(80))
                g.fill(Ellipse2D.Double(kx - kr - 3.5, cy - kr - 3.5, 2 * kr + 7, 2 * kr + 7))
            }
            sphere(kx, cy, kr, if (state.enabled) theme.accent else theme.textMuted, elevation = if (state.pressed) 0.1 else 0.3)
            return
        }
        g.color = awt(theme.surfaceAlt.mix(theme.border, 0.5))
        g.fill(round(x0, cy - th / 2, x1 - x0, th, th / 2))
        g.color = awt(if (state.enabled) theme.accent else theme.textMuted)
        g.fill(round(x0, cy - th / 2, kx - x0, th, th / 2))
        if (state.focused) {
            g.color = awt(theme.accent.withAlpha(80))
            g.fill(Ellipse2D.Double(kx - kr - 3.5, cy - kr - 3.5, 2 * kr + 7, 2 * kr + 7))
        }
        g.color = java.awt.Color(0, 0, 0, 70)
        g.fill(Ellipse2D.Double(kx - kr, cy - kr + 1.5, 2 * kr, 2 * kr))
        g.color = awt(if (theme.dark) theme.text else theme.surface)
        g.fill(Ellipse2D.Double(kx - kr, cy - kr, 2 * kr, 2 * kr))
        g.color = awt(theme.accent)
        g.stroke = BasicStroke(2f)
        g.draw(Ellipse2D.Double(kx - kr + 1, cy - kr + 1, 2 * kr - 2, 2 * kr - 2))
        g.stroke = BasicStroke(1f)
    }

    override fun tab(r: Rect, title: String, selected: Boolean, state: ControlState) {
        val pr = pxRect(r)
        val h = pr.height - 4.0
        val shape = round(pr.x + 1.0, pr.y + 2.0, pr.width - 2.0, h, h / 2)
        val fgc = when {
            selected -> theme.onAccent
            state.hovered -> theme.text
            else -> theme.textMuted
        }
        if (selected && bevel) {
            raised(shape, theme.accent, 0.8)
        } else if (selected) {
            g.paint = GradientPaint(0f, pr.y.toFloat(), awt(theme.accent.lighten(0.08)), 0f, (pr.y + pr.height).toFloat(), awt(theme.accent.darken(0.05)))
            g.fill(shape)
        } else if (state.hovered) {
            g.color = awt(theme.hover)
            g.fill(shape)
        }
        if (state.focused) {
            g.color = awt(theme.accent.withAlpha(120))
            g.stroke = BasicStroke(2f)
            g.draw(round(pr.x - 0.5, pr.y + 0.5, pr.width + 1.0, h + 3, (h + 3) / 2))
            g.stroke = BasicStroke(1f)
        }
        textLine(r, title, Style(fg = fgc, bold = selected), Align.Center)
    }

    override fun bar(r: Rect) {
        val pr = pxRect(r)
        g.color = awt(theme.surface)
        g.fill(pr)
        g.color = awt(theme.border)
        g.fillRect(pr.x, pr.y, pr.width, 1)
    }

    override fun chevron(r: Rect, down: Boolean, state: ControlState) {
        val pr = pxRect(r)
        val w = min(pr.width * 0.75, cw * 0.9)
        val h = w * 0.5
        val cx = pr.centerX
        val cy = pr.centerY
        val path = Path2D.Double()
        if (down) {
            path.moveTo(cx - w / 2, cy - h / 2)
            path.lineTo(cx, cy + h / 2)
            path.lineTo(cx + w / 2, cy - h / 2)
        } else {
            path.moveTo(cx - w / 2, cy + h / 2)
            path.lineTo(cx, cy - h / 2)
            path.lineTo(cx + w / 2, cy + h / 2)
        }
        g.color = awt(
            when {
                !state.enabled -> theme.textMuted
                state.focused || state.hovered -> theme.accent
                else -> theme.textMuted.mix(theme.text, 0.4)
            },
        )
        g.stroke = BasicStroke(max(1.5f, ch / 11f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        g.draw(path)
        g.stroke = BasicStroke(1f)
    }

    override fun keyHint(r: Rect, key: String, label: String, state: ControlState) {
        val kr = pxRect(KeyHintGeometry.keyRect(r, key))
        val cap = round(kr.x + 1.0, kr.y + 2.5, kr.width - 2.0, kr.height - 5.0, 4.0)
        if (bevel) {
            raised(cap, if (state.hovered) theme.accent else theme.button, 0.8)
        } else {
            g.color = awt(if (state.hovered) theme.accent else theme.button)
            g.fill(cap)
            g.color = java.awt.Color(0, 0, 0, 60)
            g.fill(Rectangle2D.Double(kr.x + 3.0, kr.y + kr.height - 3.0, kr.width - 6.0, 1.0))
        }
        val keyColor = if (state.hovered) theme.onAccent else theme.text
        textLine(KeyHintGeometry.keyRect(r, key), key, Style(fg = keyColor, bold = true), Align.Center)
        textLine(KeyHintGeometry.labelRect(r, key), label, Style(fg = if (state.hovered) theme.text else theme.textMuted))
    }

    companion object {
        fun applyHints(g: Graphics2D) {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON)
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        }
    }
}
