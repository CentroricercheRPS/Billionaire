package dev.billionaire.render

import dev.billionaire.core.Rect
import dev.billionaire.core.Theme
import dev.billionaire.core.TerminalReply

/** Turns painted frames into terminal output. */
interface RenderBackend {
    /** Short id: `kitty` or `text`. */
    val name: String

    /** Human readable description, e.g. "kitty graphics · 10×20 px cells". */
    val description: String

    /** True when widgets are drawn as pixels (kitty graphics protocol). */
    val graphical: Boolean

    val cols: Int
    val rows: Int

    fun resize(cols: Int, rows: Int)

    /** Lets the backend react to terminal replies (cell size changes...). Returns true if a redraw is needed. */
    fun handleReply(reply: TerminalReply): Boolean = false

    /**
     * Starts a frame. With a [damage] rectangle only that area is repainted (everything else is kept from
     * the previous frame); null repaints the whole screen. Backends may ignore the hint and repaint all.
     */
    fun beginFrame(theme: Theme, caretVisible: Boolean, damage: Rect? = null): Painter

    /** The damage applied to the last frame, or null when it was painted in full. */
    val lastDamage: Rect?

    fun endFrame()

    /** Forces the next frame to be sent in full. */
    fun invalidate()

    /** Releases terminal-side resources (e.g. kitty images). */
    fun shutdown() {}
}
