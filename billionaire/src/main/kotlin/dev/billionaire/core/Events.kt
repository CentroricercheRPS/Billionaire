package dev.billionaire.core

import kotlin.math.floor

/** Everything that flows through the application event queue. */
sealed interface Event

enum class Key {
    Character, Enter, Escape, Backspace, Tab,
    Up, Down, Left, Right, Home, End, PageUp, PageDown, Insert, Delete,
    F1, F2, F3, F4, F5, F6, F7, F8, F9, F10, F11, F12,
}

/** A key press. For [Key.Character] the typed code point is in [codepoint]. */
data class KeyEvent(
    val key: Key,
    val codepoint: Int = 0,
    val ctrl: Boolean = false,
    val alt: Boolean = false,
    val shift: Boolean = false,
) : Event {
    val text: String get() = if (key == Key.Character) String(Character.toChars(codepoint)) else ""

    /** True for keys that should insert text into an editor. */
    val isPrintable: Boolean
        get() = key == Key.Character && !ctrl && !alt && codepoint >= 0x20 && codepoint != 0x7F

    override fun toString(): String = KeyStroke.normalize(this).label
}

enum class MouseButton { Left, Middle, Right, None }

enum class MouseAction { Press, Release, Move, Drag, WheelUp, WheelDown, WheelLeft, WheelRight }

/**
 * A mouse event. [x] and [y] are fractional cell coordinates: with the kitty backend (SGR-pixel
 * mouse mode) they have sub-cell precision, otherwise they point at the center of the cell.
 */
data class MouseEvent(
    val action: MouseAction,
    val button: MouseButton,
    val x: Double,
    val y: Double,
    val ctrl: Boolean = false,
    val alt: Boolean = false,
    val shift: Boolean = false,
    val clickCount: Int = 1,
) : Event {
    val col: Int get() = floor(x).toInt()
    val row: Int get() = floor(y).toInt()
    val isWheel: Boolean
        get() = action == MouseAction.WheelUp || action == MouseAction.WheelDown ||
            action == MouseAction.WheelLeft || action == MouseAction.WheelRight
}

/** Text pasted through the terminal (bracketed paste). */
data class PasteEvent(val text: String) : Event

/** The terminal window changed size (in cells). */
data class ResizeEvent(val cols: Int, val rows: Int) : Event

/** The terminal window gained or lost focus. */
data class TerminalFocusEvent(val focused: Boolean) : Event

/** Replies sent by the terminal in response to queries. */
sealed interface TerminalReply : Event

data class KittyGraphicsReply(val imageId: Int, val message: String) : TerminalReply {
    val ok: Boolean get() = message == "OK"
}

data class DeviceAttributesReply(val params: List<Int>) : TerminalReply
data class CellSizeReply(val widthPx: Int, val heightPx: Int) : TerminalReply
data class WindowPixelsReply(val widthPx: Int, val heightPx: Int) : TerminalReply
data class InBandResizeReply(val rows: Int, val cols: Int, val heightPx: Int, val widthPx: Int) : TerminalReply
data class KittyKeyboardReply(val flags: Int) : TerminalReply
data class ModeReportReply(val mode: Int, val value: Int) : TerminalReply {
    /** DECRPM: 1 = set, 2 = reset, 3 = permanently set. 0 = unknown, 4 = permanently reset. */
    val supported: Boolean get() = value in 1..3
}

data class TerminalVersionReply(val text: String) : TerminalReply
