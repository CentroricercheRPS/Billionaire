package dev.billionaire

import dev.billionaire.terminal.TerminalTitle
import kotlin.test.Test
import kotlin.test.assertEquals

class TerminalTitleTest {
    @Test
    fun oscSequence() {
        assertEquals("\u001b]0;Billionaire — 日本語\u0007", TerminalTitle.sequence("Billionaire — 日本語"))
    }

    @Test
    fun controlCharactersCannotInjectSequences() {
        // BEL or ST would end the OSC early, ESC would start a new sequence
        assertEquals("evil[2J]0;x", TerminalTitle.sanitize("evil\u0007\u001b[2J\u009c\u001b]0;x\n"))
    }

    @Test
    fun settingTheTitleWithoutATerminalIsHarmless() {
        val app = App("first", config = AppConfig())
        app.title = "second"
        assertEquals("second", app.title)
    }
}
