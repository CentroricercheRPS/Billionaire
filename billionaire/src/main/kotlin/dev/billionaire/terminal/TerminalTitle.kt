package dev.billionaire.terminal

/** Escape sequences for the terminal window / tab title. */
object TerminalTitle {
    /** Saves icon name and window title on the xterm title stack (kitty, WezTerm, xterm, VTE, foot...). */
    const val PUSH = "\u001b[22;0t"

    /** Restores the title saved by [PUSH]. Terminals without a title stack ignore both. */
    const val POP = "\u001b[23;0t"

    /** OSC 0: sets both the icon name and the window title (what most terminals show in tabs). */
    fun sequence(title: String): String = "\u001b]0;" + sanitize(title) + "\u0007"

    /**
     * Drops control characters (C0, DEL and C1, which includes ST) so that a title cannot end the OSC
     * sequence early and inject other escape sequences.
     */
    fun sanitize(title: String): String =
        title.filter { it >= ' ' && it != '\u007f' && it !in '\u0080'..'\u009f' }.take(MAX_LENGTH)

    private const val MAX_LENGTH = 256
}
