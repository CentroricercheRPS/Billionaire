package dev.billionaire

import dev.billionaire.core.Insets
import dev.billionaire.core.Key
import dev.billionaire.core.KeyEvent
import dev.billionaire.core.MouseAction
import dev.billionaire.core.MouseButton
import dev.billionaire.core.MouseEvent
import dev.billionaire.render.text.TextBackend
import dev.billionaire.testing.Offscreen
import dev.billionaire.widgets.Button
import dev.billionaire.widgets.Column
import dev.billionaire.widgets.Dropdown
import dev.billionaire.widgets.Spacer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DropdownTest {
    private val fruits = listOf("Apple", "Banana", "Cherry", "Date", "Elderberry")

    private class Ui(val app: App, val backend: TextBackend, val dropdown: Dropdown<String>, val button: Button)

    /** A dropdown at the top (or bottom) of a 40x16 screen, with a button next to it. */
    private fun ui(atBottom: Boolean = false, picked: MutableList<String> = ArrayList()): Ui {
        val app = App("test", config = AppConfig())
        val backend = Offscreen.textBackend(40, 16)
        val dropdown = Dropdown(fruits, onChange = { _, f -> picked += f })
        val button = Button("Other")
        val root = Column().apply {
            padding = Insets.all(1)
            if (atBottom) add(Spacer())
            add(dropdown)
            add(button)
        }
        Offscreen.render(app, backend, root)
        app.focus(dropdown)
        return Ui(app, backend, dropdown, button)
    }

    private fun App.key(k: Key, cp: Int = 0, alt: Boolean = false) = dispatch(KeyEvent(k, cp, alt = alt))
    private fun App.click(x: Double, y: Double) {
        dispatch(MouseEvent(MouseAction.Press, MouseButton.Left, x, y))
        dispatch(MouseEvent(MouseAction.Release, MouseButton.Left, x, y))
    }

    private fun screen(u: Ui): String {
        Offscreen.render(u.app, u.backend)
        return u.backend.buffer.toPlainText()
    }

    @Test
    fun keyboardOpenNavigateAndPick() {
        val picked = ArrayList<String>()
        val u = ui(picked = picked)
        assertTrue("Apple" in screen(u))
        u.app.key(Key.Enter)
        assertTrue(u.dropdown.isOpen && u.app.popupOpen)
        val open = screen(u)
        assertTrue(fruits.all { it in open }, "the list shows every item")
        u.app.key(Key.Down)
        u.app.key(Key.Down)
        u.app.key(Key.Enter)
        assertFalse(u.dropdown.isOpen)
        assertEquals("Cherry", u.dropdown.selectedItem)
        assertEquals(listOf("Cherry"), picked)
        assertEquals(u.dropdown, u.app.focusedWidget, "focus returns to the dropdown")
    }

    @Test
    fun escapeClosesWithoutChanging() {
        val u = ui()
        u.app.key(Key.Down, alt = true)
        assertTrue(u.dropdown.isOpen)
        u.app.key(Key.Down)
        u.app.key(Key.Escape)
        assertFalse(u.dropdown.isOpen)
        assertEquals("Apple", u.dropdown.selectedItem)
    }

    @Test
    fun closedKeysAndTypeAhead() {
        val u = ui()
        u.app.key(Key.Down)
        assertEquals("Banana", u.dropdown.selectedItem)
        u.app.key(Key.End)
        assertEquals("Elderberry", u.dropdown.selectedItem)
        u.app.key(Key.Character, 'c'.code)
        assertEquals("Cherry", u.dropdown.selectedItem)
        assertFalse(u.dropdown.isOpen)
    }

    @Test
    fun mouseOpenPickAndClickOutside() {
        val u = ui()
        val d = u.dropdown.bounds
        u.app.click(d.x + 2.5, d.y + 1.5)
        assertTrue(u.dropdown.isOpen)
        screen(u)
        // the list opens below the field: border row, then one row per item -> pick "Date" (4th)
        u.app.click(d.x + 3.5, d.bottom + 1 + 3 + 0.5)
        assertFalse(u.dropdown.isOpen)
        assertEquals("Date", u.dropdown.selectedItem)

        // a click outside closes the list without picking, and is not passed to the widget below
        var clicked = false
        u.button.onClick = { clicked = true }
        u.app.click(d.x + 2.5, d.y + 1.5)
        assertTrue(u.dropdown.isOpen)
        u.app.click(39.5, 15.5)
        assertFalse(u.dropdown.isOpen)
        assertEquals("Date", u.dropdown.selectedItem)
        assertFalse(clicked)
    }

    @Test
    fun opensAboveWhenThereIsNoRoomBelow() {
        val u = ui(atBottom = true)
        u.app.key(Key.Enter)
        screen(u)
        val text = u.backend.buffer.toPlainText().lines()
        val appleRows = text.indices.filter { "Apple" in text[it] }
        assertTrue(appleRows.size == 2, "Apple appears in the field and in the list")
        assertTrue(appleRows.first() < u.dropdown.bounds.y, "the list is above the field")
    }

    @Test
    fun tabClosesAndMovesFocus() {
        val u = ui()
        u.app.key(Key.Enter)
        u.app.key(Key.Tab)
        assertFalse(u.dropdown.isOpen)
        assertEquals(u.button, u.app.focusedWidget)
    }
}
