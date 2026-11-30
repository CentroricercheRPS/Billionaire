package dev.billionaire.render.pixel

import dev.billionaire.core.Rect
import dev.billionaire.core.Theme
import dev.billionaire.render.ImageCache
import java.awt.Graphics2D
import java.awt.image.BufferedImage
import kotlin.math.max

/** An off-screen frame buffer covering the terminal grid, `cols × cellWidth` by `rows × cellHeight` pixels. */
class PixelSurface {
    var image: BufferedImage? = null
        private set
    var fonts: FontSet? = null
        private set
    private var g: Graphics2D? = null
    private val images = ImageCache()

    /**
     * Starts painting. With [damage] (in cells) only that area is cleared and painted; the rest of the
     * buffer keeps the previous frame. Returns the damage actually applied (null = whole frame).
     */
    fun begin(
        cols: Int,
        rows: Int,
        cellWidth: Int,
        cellHeight: Int,
        theme: Theme,
        caretVisible: Boolean,
        damage: Rect? = null,
    ): Pair<PixelPainter, Rect?> {
        val w = max(1, cols * cellWidth)
        val h = max(1, rows * cellHeight)
        var img = image
        var area = damage
        if (img == null || img.width != w || img.height != h) {
            img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
            image = img
            area = null
        }
        val oldFonts = fonts
        val f = oldFonts?.takeIf { it.matches(cellWidth, cellHeight, theme.uiFonts, theme.monoFonts) }
            ?: FontSet(cellWidth, cellHeight, theme.uiFonts, theme.monoFonts).also {
                fonts = it
                area = null
            }
        val graphics = img.createGraphics()
        PixelPainter.applyHints(graphics)
        graphics.color = java.awt.Color(theme.background.argb)
        if (area != null) {
            graphics.clipRect(area.x * cellWidth, area.y * cellHeight, area.width * cellWidth, area.height * cellHeight)
            graphics.fillRect(area.x * cellWidth, area.y * cellHeight, area.width * cellWidth, area.height * cellHeight)
        } else {
            graphics.fillRect(0, 0, w, h)
        }
        g = graphics
        return PixelPainter(graphics, theme, f, cols, rows, caretVisible, images) to area
    }

    fun end() {
        g?.dispose()
        g = null
    }
}
