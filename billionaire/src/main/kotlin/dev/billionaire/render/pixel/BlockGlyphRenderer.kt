package dev.billionaire.render.pixel

import java.awt.Graphics2D

/** Public entry point to the procedural box-drawing / block-element renderer. */
object BlockGlyphRenderer {
    /** Draws [c] in the cell at ([x], [y]) with size [w]×[h] if it is a box/block glyph; returns false otherwise. */
    fun draw(g: Graphics2D, c: Char, x: Int, y: Int, w: Int, h: Int): Boolean = BlockGlyphs.draw(g, c, x, y, w, h)
}
