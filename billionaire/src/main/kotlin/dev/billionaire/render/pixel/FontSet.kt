package dev.billionaire.render.pixel

import java.awt.Font
import java.awt.GraphicsEnvironment
import java.awt.font.FontRenderContext
import java.awt.geom.AffineTransform
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Fonts sized for a given terminal cell. The monospaced font is horizontally scaled so that its advance is
 * exactly one cell: text drawn with it lines up perfectly with the cell grid (carets, selections, mouse).
 */
class FontSet(
    val cellWidth: Int,
    val cellHeight: Int,
    private val uiFamilies: List<String>,
    private val monoFamilies: List<String>,
) {
    val frc = FontRenderContext(null, true, true)
    val monoFamily: String = pick(monoFamilies, Font.MONOSPACED)
    val uiFamily: String = pick(uiFamilies, Font.SANS_SERIF)

    private val mono = arrayOfNulls<Font>(4)
    private val monoFallback = arrayOfNulls<Font>(4)
    private val ui = arrayOfNulls<Font>(4)
    private val uiFallback = arrayOfNulls<Font>(4)

    /** Baseline offset of the mono font inside a cell, in pixels. */
    val monoBaseline: Int
    val monoSize: Float
    val uiSize: Float

    init {
        val probe = Font(monoFamily, Font.PLAIN, 100)
        val lm = probe.getLineMetrics("Mg", frc)
        val lineH = lm.ascent + lm.descent
        val adv = probe.getStringBounds("M", frc).width
        val sizeByHeight = 100f * cellHeight * 0.84f / lineH
        val sizeByWidth = (100.0 * cellWidth / adv).toFloat()
        monoSize = min(sizeByHeight, sizeByWidth * 1.12f).coerceAtLeast(4f)
        val advAtSize = probe.deriveFont(monoSize).getStringBounds("M", frc).width
        val scaleX = AffineTransform.getScaleInstance(cellWidth / advAtSize, 1.0)
        for (style in 0..3) {
            mono[style] = Font(monoFamily, style, 100).deriveFont(monoSize).deriveFont(scaleX)
            val fb = Font(Font.MONOSPACED, style, 100).deriveFont(monoSize)
            val fbAdv = fb.getStringBounds("M", frc).width
            monoFallback[style] = fb.deriveFont(AffineTransform.getScaleInstance(cellWidth / fbAdv, 1.0))
        }
        val m = mono[0]!!.getLineMetrics("Mg", frc)
        monoBaseline = ((cellHeight - (m.ascent + m.descent)) / 2f + m.ascent).roundToInt()

        uiSize = min(monoSize * 0.98f, cellHeight * 0.68f).coerceAtLeast(4f)
        for (style in 0..3) {
            ui[style] = Font(uiFamily, style, 100).deriveFont(uiSize)
            uiFallback[style] = Font(Font.DIALOG, style, 100).deriveFont(uiSize)
        }
    }

    fun matches(cw: Int, ch: Int, uiFamilies: List<String>, monoFamilies: List<String>) =
        cw == cellWidth && ch == cellHeight && uiFamilies == this.uiFamilies && monoFamilies == this.monoFamilies

    private fun styleIndex(bold: Boolean, italic: Boolean) = (if (bold) Font.BOLD else 0) or (if (italic) Font.ITALIC else 0)

    fun mono(bold: Boolean = false, italic: Boolean = false): Font = mono[styleIndex(bold, italic)]!!
    fun monoFallback(bold: Boolean = false, italic: Boolean = false): Font = monoFallback[styleIndex(bold, italic)]!!
    fun ui(bold: Boolean = false, italic: Boolean = false): Font = ui[styleIndex(bold, italic)]!!
    fun uiFallback(bold: Boolean = false, italic: Boolean = false): Font = uiFallback[styleIndex(bold, italic)]!!

    /** UI font, or a logical fallback font when the preferred one lacks glyphs for [text]. */
    fun uiFor(text: String, bold: Boolean, italic: Boolean): Font {
        val f = ui(bold, italic)
        return if (f.canDisplayUpTo(text) == -1) f else uiFallback(bold, italic)
    }

    companion object {
        private val available: Set<String> by lazy {
            runCatching { GraphicsEnvironment.getLocalGraphicsEnvironment().availableFontFamilyNames.toSet() }
                .getOrDefault(emptySet())
        }

        fun pick(candidates: List<String>, fallback: String): String =
            candidates.firstOrNull { it in available } ?: fallback
    }
}
