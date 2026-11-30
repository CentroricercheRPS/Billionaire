package dev.billionaire.core

import kotlin.math.max
import kotlin.math.min

/** A size measured in terminal cells. */
data class Size(val width: Int, val height: Int) {
    companion object {
        val ZERO = Size(0, 0)
    }
}

/** A position measured in terminal cells. */
data class Point(val x: Int, val y: Int)

/** Spacing around a rectangle, in cells. */
data class Insets(val top: Int = 0, val right: Int = 0, val bottom: Int = 0, val left: Int = 0) {
    val horizontal: Int get() = left + right
    val vertical: Int get() = top + bottom

    companion object {
        val NONE = Insets()
        fun all(n: Int) = Insets(n, n, n, n)
        fun symmetric(vertical: Int = 0, horizontal: Int = 0) = Insets(vertical, horizontal, vertical, horizontal)
    }
}

/** A rectangle in cell coordinates; [right] and [bottom] are exclusive. */
data class Rect(val x: Int, val y: Int, val width: Int, val height: Int) {
    val right: Int get() = x + width
    val bottom: Int get() = y + height
    val isEmpty: Boolean get() = width <= 0 || height <= 0

    fun contains(px: Int, py: Int): Boolean = px >= x && py >= y && px < right && py < bottom
    fun contains(px: Double, py: Double): Boolean = px >= x && py >= y && px < right && py < bottom

    fun inset(i: Insets): Rect =
        Rect(x + i.left, y + i.top, max(0, width - i.horizontal), max(0, height - i.vertical))

    fun inset(n: Int): Rect = inset(Insets.all(n))
    fun inset(dx: Int, dy: Int): Rect = inset(Insets(dy, dx, dy, dx))

    fun intersect(o: Rect): Rect {
        val nx = max(x, o.x)
        val ny = max(y, o.y)
        val nr = min(right, o.right)
        val nb = min(bottom, o.bottom)
        return if (nr <= nx || nb <= ny) Rect(nx, ny, 0, 0) else Rect(nx, ny, nr - nx, nb - ny)
    }

    /** Smallest rectangle containing both (an empty rectangle is ignored). */
    fun union(o: Rect): Rect {
        if (o.isEmpty) return this
        if (isEmpty) return o
        val nx = min(x, o.x)
        val ny = min(y, o.y)
        return Rect(nx, ny, max(right, o.right) - nx, max(bottom, o.bottom) - ny)
    }

    fun intersects(o: Rect): Boolean = x < o.right && o.x < right && y < o.bottom && o.y < bottom

    fun translate(dx: Int, dy: Int) = Rect(x + dx, y + dy, width, height)

    /** A rectangle of the given size centered inside this one (clamped to fit). */
    fun centered(w: Int, h: Int): Rect {
        val cw = min(w, width)
        val ch = min(h, height)
        return Rect(x + (width - cw) / 2, y + (height - ch) / 2, cw, ch)
    }

    companion object {
        val EMPTY = Rect(0, 0, 0, 0)
    }
}

enum class Align { Start, Center, End }
