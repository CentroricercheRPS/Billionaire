package dev.billionaire

import dev.billionaire.core.CellSizeReply
import dev.billionaire.core.DeviceAttributesReply
import dev.billionaire.core.Event
import dev.billionaire.core.Key
import dev.billionaire.core.KeyEvent
import dev.billionaire.core.KittyGraphicsReply
import dev.billionaire.core.KittyKeyboardReply
import dev.billionaire.core.ModeReportReply
import dev.billionaire.core.MouseAction
import dev.billionaire.core.MouseButton
import dev.billionaire.core.MouseEvent
import dev.billionaire.core.PasteEvent
import dev.billionaire.core.TerminalVersionReply
import dev.billionaire.input.InputParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class InputParserTest {
    private fun parse(s: String, setup: InputParser.() -> Unit = {}): List<Event> {
        val out = ArrayList<Event>()
        val p = InputParser { out += it }
        p.setup()
        p.feed(s)
        if (p.isPending) p.flushPending()
        return out
    }

    private fun key(s: String) = parse(s).single() as KeyEvent

    @Test
    fun plainAndControlKeys() {
        assertEquals(KeyEvent(Key.Character, 'a'.code), key("a"))
        assertEquals(KeyEvent(Key.Character, 'q'.code, ctrl = true), key("\u0011"))
        assertEquals(KeyEvent(Key.Enter), key("\r"))
        assertEquals(KeyEvent(Key.Tab), key("\t"))
        assertEquals(KeyEvent(Key.Backspace), key("\u007f"))
        assertEquals(KeyEvent(Key.Character, 0x1F600), key("😀"))
    }

    @Test
    fun escapeAndAlt() {
        assertEquals(KeyEvent(Key.Escape), key("\u001b"))
        assertEquals(KeyEvent(Key.Character, 'x'.code, alt = true), key("\u001bx"))
        assertEquals(KeyEvent(Key.Backspace, alt = true), key("\u001b\u007f"))
    }

    @Test
    fun legacySequences() {
        assertEquals(KeyEvent(Key.Up), key("\u001b[A"))
        assertEquals(KeyEvent(Key.Up, ctrl = true), key("\u001b[1;5A"))
        assertEquals(KeyEvent(Key.Right, shift = true), key("\u001b[1;2C"))
        assertEquals(KeyEvent(Key.F1), key("\u001bOP"))
        assertEquals(KeyEvent(Key.Delete), key("\u001b[3~"))
        assertEquals(KeyEvent(Key.F5, shift = true), key("\u001b[15;2~"))
        assertEquals(KeyEvent(Key.PageDown, ctrl = true), key("\u001b[6;5~"))
        assertEquals(KeyEvent(Key.Tab, shift = true), key("\u001b[Z"))
    }

    @Test
    fun kittyKeyboardProtocol() {
        assertEquals(KeyEvent(Key.Escape), key("\u001b[27u"))
        assertEquals(KeyEvent(Key.Character, 'c'.code, ctrl = true), key("\u001b[99;5u"))
        assertEquals(KeyEvent(Key.Enter, shift = true), key("\u001b[13;2u"))
        assertEquals(KeyEvent(Key.Character, 's'.code, ctrl = true, shift = true), key("\u001b[115;6u"))
        assertTrue(parse("\u001b[97;5:3u").isEmpty(), "key release events are ignored")
    }

    @Test
    fun sgrMouse() {
        val ev = parse("\u001b[<0;10;5M\u001b[<32;11;5M\u001b[<0;11;5m\u001b[<35;12;6M\u001b[<65;3;3M")
        assertEquals(
            listOf(
                MouseEvent(MouseAction.Press, MouseButton.Left, 9.5, 4.5),
                MouseEvent(MouseAction.Drag, MouseButton.Left, 10.5, 4.5),
                MouseEvent(MouseAction.Release, MouseButton.Left, 10.5, 4.5),
                MouseEvent(MouseAction.Move, MouseButton.None, 11.5, 5.5),
                MouseEvent(MouseAction.WheelDown, MouseButton.None, 2.5, 2.5),
            ),
            ev,
        )
        val ctrlClick = parse("\u001b[<16;1;1M").single() as MouseEvent
        assertTrue(ctrlClick.ctrl)
    }

    @Test
    fun pixelMouseIsConvertedToFractionalCells() {
        val ev = parse("\u001b[<0;105;45M") {
            pixelMouse = true
            cellWidthPx = 10
            cellHeightPx = 20
        }.single() as MouseEvent
        assertEquals(10.5, ev.x, 1e-9)
        assertEquals(2.25, ev.y, 1e-9)
        assertEquals(10, ev.col)
        assertEquals(2, ev.row)
    }

    @Test
    fun x10Mouse() {
        val s = "\u001b[M" + (32 + 0).toChar() + (32 + 10).toChar() + (32 + 5).toChar()
        assertEquals(MouseEvent(MouseAction.Press, MouseButton.Left, 9.5, 4.5), parse(s).single())
    }

    @Test
    fun bracketedPaste() {
        assertEquals(PasteEvent("hello\nworld [A"), parse("\u001b[200~hello\r\nworld [A\u001b[201~").single())
    }

    @Test
    fun terminalReplies() {
        val ev = parse(
            "\u001b_Gi=31;OK\u001b\\" + "\u001b[?1u" + "\u001b[?2026;2\$y" + "\u001b[6;20;10t" +
                "\u001bP>|kitty(0.35.2)\u001b\\" + "\u001b[?62;22c",
        )
        assertEquals(
            listOf(
                KittyGraphicsReply(31, "OK"),
                KittyKeyboardReply(1),
                ModeReportReply(2026, 2),
                CellSizeReply(widthPx = 10, heightPx = 20),
                TerminalVersionReply("kitty(0.35.2)"),
                DeviceAttributesReply(listOf(62, 22)),
            ),
            ev,
        )
    }

    @Test
    fun keysMixedWithReplies() {
        val ev = parse("a\u001b[?62c\u001b[Bb")
        assertEquals(4, ev.size)
        assertEquals(KeyEvent(Key.Down), ev[2])
    }
}
