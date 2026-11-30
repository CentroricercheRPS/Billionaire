package dev.billionaire

import com.github.ajalt.mordant.rendering.AnsiLevel
import dev.billionaire.core.Insets
import dev.billionaire.core.Key
import dev.billionaire.core.KeyEvent
import dev.billionaire.core.KeyStroke
import dev.billionaire.core.MouseAction
import dev.billionaire.core.MouseButton
import dev.billionaire.core.MouseEvent
import dev.billionaire.core.Rect
import dev.billionaire.core.TextUtil
import dev.billionaire.render.ScrollMetrics
import dev.billionaire.render.text.TextBackend
import dev.billionaire.testing.CapturingOutput
import dev.billionaire.testing.Offscreen
import dev.billionaire.widgets.Button
import dev.billionaire.widgets.Column
import dev.billionaire.widgets.Dim
import dev.billionaire.widgets.Label
import dev.billionaire.widgets.Spacer
import dev.billionaire.widgets.TextArea
import dev.billionaire.widgets.cells
import dev.billionaire.widgets.fill
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WidgetsTest {
    private fun app() = App("test", config = AppConfig())

    @Test
    fun columnDistributesSpace() {
        val a = Label("a")
        val b = Spacer(1).apply { height = fill(1) }
        val c = Label("c").apply { height = 3.cells }
        val d = Spacer(2).apply { height = fill(2) }
        val col = Column().apply {
            padding = Insets.all(1)
            spacing = 1
            add(a)
            add(b)
            add(c)
            add(d)
        }
        col.layout(Rect(0, 0, 20, 22))
        // inner height 20, spacing 3, fixed/auto 1+3 -> 13 left for weights 1:2
        assertEquals(Rect(1, 1, 1, 1), a.bounds)
        assertEquals(4, b.bounds.height)
        assertEquals(3, c.bounds.height)
        assertEquals(9, d.bounds.height)
        assertEquals(21, d.bounds.bottom)
    }

    @Test
    fun keyStrokes() {
        assertTrue(KeyStroke.parse("Ctrl+S").matches(KeyEvent(Key.Character, 's'.code, ctrl = true)))
        assertTrue(KeyStroke.parse("^Q").matches(KeyEvent(Key.Character, 'q'.code, ctrl = true)))
        assertTrue(KeyStroke.parse("Shift+Tab").matches(KeyEvent(Key.Tab, shift = true)))
        assertTrue(KeyStroke.parse("Shift+A").matches(KeyEvent(Key.Character, 'A'.code)))
        assertTrue(KeyStroke.parse("F5").matches(KeyEvent(Key.F5)))
        assertTrue(KeyStroke.parse("?").matches(KeyEvent(Key.Character, '?'.code)))
        assertFalse(KeyStroke.parse("Ctrl+S").matches(KeyEvent(Key.Character, 's'.code)))
        assertEquals("Ctrl+Shift+Z", KeyStroke.parse("ctrl+shift+z").label)
    }

    @Test
    fun textAreaEditing() {
        val app = app()
        val ta = TextArea("fun main() {\n    println()\n}")
        Offscreen.render(app, Offscreen.textBackend(40, 10), ta)
        app.focus(ta)
        ta.moveTo(1, ta.line(1).length)
        app.dispatch(KeyEvent(Key.Enter))
        app.dispatch(KeyEvent(Key.Character, 'x'.code))
        assertEquals("    x", ta.line(2), "auto-indent keeps the indentation")
        app.dispatch(KeyEvent(Key.Backspace))
        app.dispatch(KeyEvent(Key.Backspace, ctrl = true))
        assertEquals("", ta.line(2))
        // three undo groups: the deletions, the typing, the new line
        repeat(3) { app.dispatch(KeyEvent(Key.Character, 'z'.code, ctrl = true)) }
        assertEquals("fun main() {\n    println()\n}", ta.text, "undo restores the original text")
        app.dispatch(KeyEvent(Key.Character, 'y'.code, ctrl = true))
        assertEquals(4, ta.lineCount, "redo")

        // selection with shift + delete
        ta.text = "hello world"
        ta.moveTo(0, 0)
        app.dispatch(KeyEvent(Key.Right, ctrl = true, shift = true))
        assertEquals("hello", ta.selectedText)
        app.dispatch(KeyEvent(Key.Delete))
        assertEquals(" world", ta.text)
        assertNull(ta.selectedText)

        // paste multi-line text through the terminal
        app.dispatch(dev.billionaire.core.PasteEvent("a\nb"))
        assertEquals("a\nb world", ta.text)
    }

    @Test
    fun buttonClickWithMouseAndMnemonic() {
        val app = app()
        var clicks = 0
        val button = Button("&Go") { clicks++ }
        val root = Column().apply { add(button) }
        Offscreen.render(app, Offscreen.textBackend(20, 5), root)
        val b = button.bounds
        app.dispatch(MouseEvent(MouseAction.Press, MouseButton.Left, b.x + 1.5, b.y + 1.5))
        app.dispatch(MouseEvent(MouseAction.Release, MouseButton.Left, b.x + 1.5, b.y + 1.5))
        assertEquals(1, clicks)
        assertEquals(button, app.focusedWidget)
        // release outside cancels the click
        app.dispatch(MouseEvent(MouseAction.Press, MouseButton.Left, b.x + 1.5, b.y + 1.5))
        app.dispatch(MouseEvent(MouseAction.Release, MouseButton.Left, 19.5, 4.5))
        assertEquals(1, clicks)
        app.dispatch(KeyEvent(Key.Character, 'g'.code, alt = true))
        assertEquals(2, clicks)
    }

    @Test
    fun textBackendWritesOnlyChanges() {
        val app = app()
        val out = CapturingOutput()
        val backend = TextBackend(out, 30, 3, AnsiLevel.TRUECOLOR)
        val label = Label("Hello")
        Offscreen.render(app, backend, label)
        val first = out.take()
        assertTrue("Hello" in first)
        assertTrue("\u001b[38;2;" in first, "truecolor escape codes from Mordant")
        Offscreen.render(app, backend)
        assertFalse(out.take().contains("Hello"), "an identical frame writes no text")
        label.text = "Help!"
        Offscreen.render(app, backend)
        val third = out.take()
        assertTrue("p!" in third && "Hel" !in third, "only the changed cells are written: $third")
    }

    @Test
    fun ansi16Downsampling() {
        val app = app()
        val out = CapturingOutput()
        Offscreen.render(app, TextBackend(out, 10, 1, AnsiLevel.ANSI16), Label("x"))
        assertFalse("38;2;" in out.buffer, "no truecolor codes for a 16 color terminal")
    }

    @Test
    fun scrollMetricsRoundTrip() {
        val m = ScrollMetrics(total = 100, visible = 20, offset = 40)
        val (start, len) = m.thumb(20.0)
        assertEquals(4.0, len, 1e-9)
        assertEquals(40, m.offsetForThumbStart(start, 20.0))
    }

    @Test
    fun cellWidths() {
        assertEquals(5, TextUtil.width("héllo"))
        assertEquals(4, TextUtil.width("日本"))
        assertEquals("日…", TextUtil.truncate("日本語", 3))
        assertEquals(listOf("the quick", "brown fox"), TextUtil.wrap("the quick brown fox", 10))
    }

    @Test
    fun dialogsAreModal() {
        val app = app()
        var clicked = false
        val base = Column().apply { add(Button("Base") { clicked = true }.apply { width = Dim.Fill() }) }
        Offscreen.render(app, Offscreen.textBackend(60, 20), base)
        app.alert("Title", "Message")
        assertTrue(app.dialogOpen)
        app.dispatch(MouseEvent(MouseAction.Press, MouseButton.Left, 0.5, 1.5))
        app.dispatch(MouseEvent(MouseAction.Release, MouseButton.Left, 0.5, 1.5))
        assertFalse(clicked, "widgets below a dialog do not receive clicks")
        app.dispatch(KeyEvent(Key.Escape))
        assertFalse(app.dialogOpen)
    }
}
