package dev.billionaire.core

import kotlin.math.roundToInt

/** An ARGB color. Alpha 0 means "transparent / terminal default". */
@JvmInline
value class Color(val argb: Int) {
    val alpha: Int get() = (argb ushr 24) and 0xFF
    val red: Int get() = (argb shr 16) and 0xFF
    val green: Int get() = (argb shr 8) and 0xFF
    val blue: Int get() = argb and 0xFF
    val rgb: Int get() = argb and 0xFFFFFF

    fun withAlpha(a: Int): Color = Color(rgb or ((a and 0xFF) shl 24))

    /** Linear interpolation towards [other]; `t = 0` keeps this color, `t = 1` gives [other]. */
    fun mix(other: Color, t: Double): Color {
        val k = t.coerceIn(0.0, 1.0)
        fun ch(a: Int, b: Int) = (a + (b - a) * k).roundToInt().coerceIn(0, 255)
        return rgb(ch(red, other.red), ch(green, other.green), ch(blue, other.blue))
    }

    fun lighten(t: Double): Color = mix(WHITE, t)
    fun darken(t: Double): Color = mix(BLACK, t)

    /** Relative luminance in 0..1 (sRGB weights, no gamma). */
    val luminance: Double get() = (0.2126 * red + 0.7152 * green + 0.0722 * blue) / 255.0

    fun hex(): String = "#%06x".format(rgb)

    override fun toString(): String = hex()

    companion object {
        fun rgb(r: Int, g: Int, b: Int): Color =
            Color((0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF))

        fun rgb(rgb: Int): Color = Color((0xFF shl 24) or (rgb and 0xFFFFFF))

        fun hex(s: String): Color {
            val h = s.removePrefix("#")
            return when (h.length) {
                3 -> rgb(h.map { "$it$it" }.joinToString("").toInt(16))
                6 -> rgb(h.toInt(16))
                8 -> Color(h.toLong(16).toInt())
                else -> throw IllegalArgumentException("Invalid color: $s")
            }
        }

        val BLACK = rgb(0x000000)
        val WHITE = rgb(0xFFFFFF)
        val TRANSPARENT = Color(0)
    }
}

/** Text attributes used by both renderers. A null color means "inherit what is underneath". */
data class Style(
    val fg: Color? = null,
    val bg: Color? = null,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val dim: Boolean = false,
    val strikethrough: Boolean = false,
) {
    val attrs: Int
        get() = (if (bold) BOLD else 0) or (if (italic) ITALIC else 0) or (if (underline) UNDERLINE else 0) or
            (if (dim) DIM else 0) or (if (strikethrough) STRIKE else 0)

    companion object {
        const val BOLD = 1
        const val ITALIC = 2
        const val UNDERLINE = 4
        const val DIM = 8
        const val STRIKE = 16

        val DEFAULT = Style()

        fun fromAttrs(fg: Color?, bg: Color?, attrs: Int) = Style(
            fg = fg,
            bg = bg,
            bold = attrs and BOLD != 0,
            italic = attrs and ITALIC != 0,
            underline = attrs and UNDERLINE != 0,
            dim = attrs and DIM != 0,
            strikethrough = attrs and STRIKE != 0,
        )
    }
}
