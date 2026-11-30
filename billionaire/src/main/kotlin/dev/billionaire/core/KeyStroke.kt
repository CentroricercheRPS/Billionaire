package dev.billionaire.core

/**
 * A keyboard shortcut such as `Ctrl+S`, `Alt+Enter`, `F5` or `Shift+Tab`.
 *
 * Letters are stored lower-case; an upper-case letter typed without modifiers is treated as Shift+letter,
 * so `KeyStroke.parse("Shift+A")` matches a plain `A` coming from any terminal.
 */
data class KeyStroke(
    val key: Key,
    val codepoint: Int = 0,
    val ctrl: Boolean = false,
    val alt: Boolean = false,
    val shift: Boolean = false,
) {
    fun matches(e: KeyEvent): Boolean = normalize(e) == this

    /** Human readable label, e.g. `Ctrl+S`. */
    val label: String
        get() = buildString {
            if (ctrl) append("Ctrl+")
            if (alt) append("Alt+")
            if (shift) append("Shift+")
            append(keyName())
        }

    /** Compact label used in hint bars, e.g. `^S`, `F1`, `M-x`. */
    val shortLabel: String
        get() = when {
            ctrl && !alt && !shift && key == Key.Character -> "^" + keyName()
            else -> label
        }

    private fun keyName(): String = when (key) {
        Key.Character -> when (codepoint) {
            ' '.code -> "Space"
            else -> String(Character.toChars(codepoint)).uppercase()
        }
        Key.PageUp -> "PgUp"
        Key.PageDown -> "PgDn"
        Key.Escape -> "Esc"
        Key.Delete -> "Del"
        Key.Insert -> "Ins"
        else -> key.name
    }

    override fun toString(): String = label

    companion object {
        private val NAMED = mapOf(
            "enter" to Key.Enter, "return" to Key.Enter,
            "esc" to Key.Escape, "escape" to Key.Escape,
            "tab" to Key.Tab, "backspace" to Key.Backspace, "bs" to Key.Backspace,
            "up" to Key.Up, "down" to Key.Down, "left" to Key.Left, "right" to Key.Right,
            "home" to Key.Home, "end" to Key.End,
            "pgup" to Key.PageUp, "pageup" to Key.PageUp, "pgdn" to Key.PageDown, "pagedown" to Key.PageDown,
            "ins" to Key.Insert, "insert" to Key.Insert, "del" to Key.Delete, "delete" to Key.Delete,
        ) + (1..12).associate { "f$it" to Key.valueOf("F$it") }

        /** Parses `Ctrl+Shift+Z`, `Alt+X`, `^Q`, `F5`, `Shift+Tab`, `Space`, `?` ... */
        fun parse(spec: String): KeyStroke {
            val s = spec.trim()
            require(s.isNotEmpty()) { "Empty key stroke" }
            if (s.length == 2 && s[0] == '^') return KeyStroke(Key.Character, s[1].lowercaseChar().code, ctrl = true)
            val parts = if (s.endsWith("++")) s.dropLast(2).split('+').filter { it.isNotEmpty() } + "+"
            else s.split('+')
            var ctrl = false
            var alt = false
            var shift = false
            for (mod in parts.dropLast(1)) {
                when (mod.trim().lowercase()) {
                    "ctrl", "control", "c" -> ctrl = true
                    "alt", "meta", "option", "m" -> alt = true
                    "shift", "s" -> shift = true
                    else -> throw IllegalArgumentException("Unknown modifier '$mod' in '$spec'")
                }
            }
            val last = parts.last().trim()
            val named = NAMED[last.lowercase()]
            return when {
                named != null -> KeyStroke(named, 0, ctrl, alt, shift)
                last.equals("space", ignoreCase = true) -> KeyStroke(Key.Character, ' '.code, ctrl, alt, shift)
                last.codePointCount(0, last.length) == 1 -> {
                    var cp = last.codePointAt(0)
                    if (Character.isUpperCase(cp)) {
                        cp = Character.toLowerCase(cp)
                        // "Ctrl+S" means the S key, not Ctrl+Shift+S; only a bare "A" implies shift.
                        if (!ctrl && !alt) shift = true
                    }
                    if (!Character.isLetter(cp)) shift = false
                    KeyStroke(Key.Character, cp, ctrl, alt, shift)
                }
                else -> throw IllegalArgumentException("Unknown key '$last' in '$spec'")
            }
        }

        /** Canonical form of an event used for matching. */
        fun normalize(e: KeyEvent): KeyStroke {
            if (e.key != Key.Character) return KeyStroke(e.key, 0, e.ctrl, e.alt, e.shift)
            var cp = e.codepoint
            var shift = e.shift
            if (Character.isUpperCase(cp)) {
                cp = Character.toLowerCase(cp)
                shift = true
            }
            if (!Character.isLetter(cp)) shift = false
            return KeyStroke(Key.Character, cp, e.ctrl, e.alt, shift)
        }
    }
}
