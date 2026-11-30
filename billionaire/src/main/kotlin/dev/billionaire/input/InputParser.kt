package dev.billionaire.input

import dev.billionaire.core.CellSizeReply
import dev.billionaire.core.DeviceAttributesReply
import dev.billionaire.core.Event
import dev.billionaire.core.InBandResizeReply
import dev.billionaire.core.Key
import dev.billionaire.core.KeyEvent
import dev.billionaire.core.KittyGraphicsReply
import dev.billionaire.core.KittyKeyboardReply
import dev.billionaire.core.ModeReportReply
import dev.billionaire.core.MouseAction
import dev.billionaire.core.MouseButton
import dev.billionaire.core.MouseEvent
import dev.billionaire.core.PasteEvent
import dev.billionaire.core.TerminalFocusEvent
import dev.billionaire.core.TerminalVersionReply
import dev.billionaire.core.WindowPixelsReply

/**
 * Incremental decoder for terminal input: plain keys, legacy (xterm) escape sequences, the kitty keyboard
 * protocol (`CSI … u`), SGR / SGR-pixel / X10 mouse reports, bracketed paste and replies to queries.
 *
 * Feed characters with [feed]; when the input goes quiet while [isPending] is true, call [flushPending] so
 * that a lone ESC is reported as the Escape key.
 */
class InputParser(private val emit: (Event) -> Unit) {
    /** When true, mouse coordinates are pixels (mode 1016) and are converted using the cell size below. */
    @Volatile var pixelMouse: Boolean = false
    @Volatile var cellWidthPx: Int = 0
    @Volatile var cellHeightPx: Int = 0

    private enum class State { Ground, Escape, Csi, Ss3, Str, StrEscape, X10Mouse, Paste }

    private var state = State.Ground
    private val buf = StringBuilder()
    private var strIntro = ' '
    private val paste = StringBuilder()
    private var highSurrogate: Char = '\u0000'
    private var escAlt = false
    private val x10 = IntArray(3)
    private var x10n = 0

    /** True while in the middle of an escape sequence that may still be continued. */
    val isPending: Boolean get() = state != State.Ground && state != State.Paste

    fun feed(s: CharSequence) {
        for (c in s) feed(c)
    }

    fun feed(c: Char) {
        when (state) {
            State.Ground -> ground(c)
            State.Escape -> escape(c)
            State.Csi -> csi(c)
            State.Ss3 -> ss3(c)
            State.Str -> when (c) {
                '\u001b' -> state = State.StrEscape
                '\u0007' -> finishString()
                else -> if (buf.length < MAX_STRING) buf.append(c)
            }
            State.StrEscape -> if (c == '\\') finishString() else {
                buf.append('\u001b').append(c)
                state = State.Str
            }
            State.X10Mouse -> {
                x10[x10n++] = c.code - 32
                if (x10n == 3) {
                    state = State.Ground
                    x10Mouse()
                }
            }
            State.Paste -> pasteChar(c)
        }
    }

    /** Resolves an incomplete escape sequence after an input timeout. */
    fun flushPending() {
        when (state) {
            State.Escape -> {
                state = State.Ground
                emit(KeyEvent(Key.Escape))
            }
            State.Csi -> {
                val pending = buf.toString()
                buf.setLength(0)
                state = State.Ground
                emit(KeyEvent(Key.Character, '['.code, alt = true))
                pending.forEach { ground(it) }
            }
            State.Ss3 -> {
                state = State.Ground
                emit(KeyEvent(Key.Character, 'O'.code, alt = true, shift = true))
            }
            State.Str, State.StrEscape -> if (buf.isEmpty()) {
                // ESC P, ESC ] ... typed by the user (Alt+key) rather than a terminal reply
                state = State.Ground
                emit(KeyEvent(Key.Character, strIntro.code, alt = true))
            }
            else -> {}
        }
    }

    // ---------------------------------------------------------------- ground / escape

    private fun ground(c: Char) {
        if (Character.isHighSurrogate(c)) {
            highSurrogate = c
            return
        }
        if (Character.isLowSurrogate(c) && highSurrogate != '\u0000') {
            val cp = Character.toCodePoint(highSurrogate, c)
            highSurrogate = '\u0000'
            emit(KeyEvent(Key.Character, cp, alt = escAlt))
            escAlt = false
            return
        }
        highSurrogate = '\u0000'
        if (c == '\u001b') {
            state = State.Escape
            return
        }
        emitKey(c.code, alt = false)
    }

    private fun emitKey(code: Int, alt: Boolean) {
        val ev = when (code) {
            0x0d, 0x0a -> KeyEvent(Key.Enter, alt = alt)
            0x09 -> KeyEvent(Key.Tab, alt = alt)
            0x7f, 0x08 -> KeyEvent(Key.Backspace, alt = alt)
            0x00 -> KeyEvent(Key.Character, ' '.code, ctrl = true, alt = alt)
            in 0x01..0x1a -> KeyEvent(Key.Character, 'a'.code + code - 1, ctrl = true, alt = alt)
            0x1c -> KeyEvent(Key.Character, '\\'.code, ctrl = true, alt = alt)
            0x1d -> KeyEvent(Key.Character, ']'.code, ctrl = true, alt = alt)
            0x1e -> KeyEvent(Key.Character, '^'.code, ctrl = true, alt = alt)
            0x1f -> KeyEvent(Key.Character, '_'.code, ctrl = true, alt = alt)
            else -> KeyEvent(Key.Character, code, alt = alt)
        }
        emit(ev)
    }

    private fun escape(c: Char) {
        when (c) {
            '[' -> {
                state = State.Csi
                buf.setLength(0)
            }
            'O' -> state = State.Ss3
            'P', ']', '_', '^', 'X' -> {
                state = State.Str
                strIntro = c
                buf.setLength(0)
            }
            '\u001b' -> emit(KeyEvent(Key.Escape)) // stay in Escape: ESC ESC = Escape + pending ESC
            else -> {
                state = State.Ground
                if (Character.isHighSurrogate(c)) {
                    escAlt = true
                    highSurrogate = c
                } else {
                    emitKey(c.code, alt = true)
                }
            }
        }
    }

    // ---------------------------------------------------------------- CSI

    private fun csi(c: Char) {
        val code = c.code
        when (code) {
            in 0x20..0x3f -> {
                buf.append(c)
                if (buf.length > 128) {
                    buf.setLength(0)
                    state = State.Ground
                }
            }
            in 0x40..0x7e -> {
                val seq = buf.toString()
                buf.setLength(0)
                state = State.Ground
                if (c == 'M' && seq.isEmpty()) {
                    state = State.X10Mouse
                    x10n = 0
                } else {
                    handleCsi(seq, c)
                }
            }
            else -> { // malformed: drop the sequence and process the character normally
                buf.setLength(0)
                state = State.Ground
                ground(c)
            }
        }
    }

    private fun handleCsi(seq: String, final: Char) {
        val prefix = if (seq.isNotEmpty() && seq[0] in "<=>?") seq[0] else null
        val body = if (prefix != null) seq.substring(1) else seq
        val interIdx = body.indexOfFirst { it.code in 0x20..0x2f }
        val intermediates = if (interIdx >= 0) body.substring(interIdx) else ""
        val paramStr = if (interIdx >= 0) body.substring(0, interIdx) else body
        val params: List<String> = if (paramStr.isEmpty()) emptyList() else paramStr.split(';')
        fun p(i: Int, def: Int = 0): Int = params.getOrNull(i)?.substringBefore(':')?.toIntOrNull() ?: def

        when {
            prefix == '<' && (final == 'M' || final == 'm') ->
                sgrMouse(p(0), p(1), p(2), release = final == 'm')
            prefix == '?' && final == 'c' -> emit(DeviceAttributesReply(params.mapNotNull { it.toIntOrNull() }))
            prefix == '?' && final == 'u' -> emit(KittyKeyboardReply(p(0)))
            prefix == '?' && final == 'y' && intermediates == "$" -> emit(ModeReportReply(p(0), p(1)))
            prefix != null -> {} // other replies (e.g. secondary DA) are ignored
            final == 't' -> when (p(0)) {
                6 -> emit(CellSizeReply(widthPx = p(2), heightPx = p(1)))
                4 -> emit(WindowPixelsReply(widthPx = p(2), heightPx = p(1)))
                48 -> emit(InBandResizeReply(rows = p(1), cols = p(2), heightPx = p(3), widthPx = p(4)))
            }
            final == 'u' -> kittyKey(params)
            final == '~' -> tildeKey(p(0), p(1, 1), p(2))
            final == 'Z' -> emit(KeyEvent(Key.Tab, shift = true))
            final == 'I' && params.isEmpty() -> emit(TerminalFocusEvent(true))
            final == 'O' && params.isEmpty() -> emit(TerminalFocusEvent(false))
            final in "ABCDHFPQRS" -> {
                val key = when (final) {
                    'A' -> Key.Up
                    'B' -> Key.Down
                    'C' -> Key.Right
                    'D' -> Key.Left
                    'H' -> Key.Home
                    'F' -> Key.End
                    'P' -> Key.F1
                    'Q' -> Key.F2
                    'R' -> Key.F3
                    else -> Key.F4
                }
                emitWithMods(key, 0, p(1, 1))
            }
        }
    }

    private fun emitWithMods(key: Key, codepoint: Int, modParam: Int) {
        val m = (modParam - 1).coerceAtLeast(0)
        emit(
            KeyEvent(
                key, codepoint,
                ctrl = m and 4 != 0,
                alt = m and 2 != 0 || m and 8 != 0 || m and 32 != 0,
                shift = m and 1 != 0,
            ),
        )
    }

    private fun tildeKey(n: Int, mods: Int, extra: Int) {
        val key = when (n) {
            1, 7 -> Key.Home
            2 -> Key.Insert
            3 -> Key.Delete
            4, 8 -> Key.End
            5 -> Key.PageUp
            6 -> Key.PageDown
            11 -> Key.F1
            12 -> Key.F2
            13 -> Key.F3
            14 -> Key.F4
            15 -> Key.F5
            17 -> Key.F6
            18 -> Key.F7
            19 -> Key.F8
            20 -> Key.F9
            21 -> Key.F10
            23 -> Key.F11
            24 -> Key.F12
            200 -> {
                state = State.Paste
                paste.setLength(0)
                return
            }
            27 -> { // xterm modifyOtherKeys: CSI 27 ; mods ; code ~
                keyFromCodepoint(extra, mods)
                return
            }
            else -> return
        }
        emitWithMods(key, 0, mods)
    }

    /** Kitty keyboard protocol: `CSI code[:alternates] ; mods[:event] ; text u`. */
    private fun kittyKey(params: List<String>) {
        val code = params.getOrNull(0)?.substringBefore(':')?.toIntOrNull() ?: return
        val modFields = params.getOrNull(1)?.split(':')
        val mods = modFields?.getOrNull(0)?.toIntOrNull() ?: 1
        val eventType = modFields?.getOrNull(1)?.toIntOrNull() ?: 1
        if (eventType == 3) return // key release
        keyFromCodepoint(code, mods)
    }

    private fun keyFromCodepoint(code: Int, mods: Int) {
        val key = when (code) {
            27 -> Key.Escape
            13, 57414 -> Key.Enter
            9 -> Key.Tab
            127, 8 -> Key.Backspace
            57417 -> Key.Left
            57418 -> Key.Right
            57419 -> Key.Up
            57420 -> Key.Down
            57421 -> Key.PageUp
            57422 -> Key.PageDown
            57423 -> Key.Home
            57424 -> Key.End
            57425 -> Key.Insert
            57426 -> Key.Delete
            in 57399..57408 -> return keyFromCodepoint('0'.code + code - 57399, mods)
            in 57344..63743 -> return // other functional keys (lone modifiers, media keys...)
            else -> Key.Character
        }
        emitWithMods(key, if (key == Key.Character) code else 0, mods)
    }

    // ---------------------------------------------------------------- SS3 / strings / paste

    private fun ss3(c: Char) {
        state = State.Ground
        val key = when (c) {
            'A' -> Key.Up
            'B' -> Key.Down
            'C' -> Key.Right
            'D' -> Key.Left
            'H' -> Key.Home
            'F' -> Key.End
            'P' -> Key.F1
            'Q' -> Key.F2
            'R' -> Key.F3
            'S' -> Key.F4
            'M' -> Key.Enter
            else -> return
        }
        emit(KeyEvent(key))
    }

    private fun finishString() {
        val s = buf.toString()
        buf.setLength(0)
        state = State.Ground
        when (strIntro) {
            '_' -> if (s.startsWith("G")) {
                val semi = s.indexOf(';')
                val keys = s.substring(1, if (semi < 0) s.length else semi)
                val message = if (semi < 0) "" else s.substring(semi + 1)
                val id = keys.split(',').firstOrNull { it.startsWith("i=") }?.substring(2)?.toIntOrNull() ?: 0
                emit(KittyGraphicsReply(id, message))
            }
            'P' -> if (s.startsWith(">|")) emit(TerminalVersionReply(s.substring(2)))
        }
    }

    private fun pasteChar(c: Char) {
        paste.append(c)
        if (c == '~' && paste.endsWith(PASTE_END)) {
            paste.setLength(paste.length - PASTE_END.length)
            val text = paste.toString().replace("\r\n", "\n").replace('\r', '\n')
            paste.setLength(0)
            state = State.Ground
            emit(PasteEvent(text))
        }
    }

    // ---------------------------------------------------------------- mouse

    private fun mapX(v: Int): Double =
        if (pixelMouse && cellWidthPx > 0) v.toDouble() / cellWidthPx else v - 1 + 0.5

    private fun mapY(v: Int): Double =
        if (pixelMouse && cellHeightPx > 0) v.toDouble() / cellHeightPx else v - 1 + 0.5

    private fun sgrMouse(b: Int, x: Int, y: Int, release: Boolean) {
        val shift = b and 4 != 0
        val alt = b and 8 != 0
        val ctrl = b and 16 != 0
        val motion = b and 32 != 0
        val wheel = b and 64 != 0
        val bits = b and 3
        val fx = mapX(x)
        val fy = mapY(y)
        val (action, button) = when {
            wheel -> when (bits) {
                0 -> MouseAction.WheelUp
                1 -> MouseAction.WheelDown
                2 -> MouseAction.WheelLeft
                else -> MouseAction.WheelRight
            } to MouseButton.None
            motion && bits == 3 -> MouseAction.Move to MouseButton.None
            motion -> MouseAction.Drag to button(bits)
            release -> MouseAction.Release to button(bits)
            else -> MouseAction.Press to button(bits)
        }
        emit(MouseEvent(action, button, fx, fy, ctrl, alt, shift))
    }

    private fun x10Mouse() {
        val b = x10[0]
        // X10 coordinates are always cells, even when pixel mode was requested
        val fx = x10[1] - 1 + 0.5
        val fy = x10[2] - 1 + 0.5
        val shift = b and 4 != 0
        val alt = b and 8 != 0
        val ctrl = b and 16 != 0
        val bits = b and 3
        val (action, button) = when {
            b and 64 != 0 -> (if (bits == 0) MouseAction.WheelUp else MouseAction.WheelDown) to MouseButton.None
            b and 32 != 0 && bits == 3 -> MouseAction.Move to MouseButton.None
            b and 32 != 0 -> MouseAction.Drag to button(bits)
            bits == 3 -> MouseAction.Release to MouseButton.None
            else -> MouseAction.Press to button(bits)
        }
        emit(MouseEvent(action, button, fx, fy, ctrl, alt, shift))
    }

    private fun button(bits: Int) = when (bits) {
        0 -> MouseButton.Left
        1 -> MouseButton.Middle
        2 -> MouseButton.Right
        else -> MouseButton.None
    }

    private companion object {
        const val PASTE_END = "\u001b[201~"
        const val MAX_STRING = 1 shl 16
    }
}
