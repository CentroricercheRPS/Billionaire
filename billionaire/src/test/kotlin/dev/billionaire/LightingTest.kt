package dev.billionaire

import dev.billionaire.core.Color
import dev.billionaire.core.Insets
import dev.billionaire.core.MouseAction
import dev.billionaire.core.MouseButton
import dev.billionaire.core.MouseEvent
import dev.billionaire.core.Theme
import dev.billionaire.render.pixel.KittyBackend
import dev.billionaire.render.text.TextBackend
import dev.billionaire.testing.Offscreen
import dev.billionaire.widgets.Button
import dev.billionaire.widgets.Column
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** With a lighting theme, shadows fall on the side away from the mouse pointer. */
class LightingTest {
    // a light background makes the shadows easy to measure
    private val theme = Theme.gold().copy(background = Color.hex("#d8c89a"))

    private fun setup(backend: dev.billionaire.render.RenderBackend): Triple<App, Button, Column> {
        val app = App("test", theme, AppConfig())
        val button = Button("Shadow")
        val root = Column().apply {
            padding = Insets(4, 30, 4, 30)
            add(button)
        }
        Offscreen.render(app, backend, root)
        return Triple(app, button, root)
    }

    private fun App.pointAt(x: Double, y: Double) {
        dispatch(MouseEvent(MouseAction.Move, MouseButton.None, x, y))
        requestRender() // the light normally follows after a short delay; render now
    }

    private fun luminance(rgb: Int) = Color.rgb(rgb).luminance

    @Test
    fun kittyShadowFallsAwayFromThePointer() {
        val backend = Offscreen.kittyBackend(80, 12, 8, 16)
        val (app, button) = setup(backend)
        val b = button.bounds
        val y = (b.y + 1) * 16 + 8 // middle row of the button, in pixels
        val leftX = b.x * 8 - 2 // just outside the button rectangle
        val rightX = b.right * 8 + 2

        app.pointAt(79.5, b.y + 1.5) // light far to the right: the shadow goes left
        app.renderOffscreen(backend)
        var img = backend.frameBuffer!!
        val leftLit = luminance(img.getRGB(rightX, y))
        val leftShadow = luminance(img.getRGB(leftX, y))
        assertTrue(leftShadow < leftLit - 0.02, "light on the right: left side darker ($leftShadow vs $leftLit)")

        app.pointAt(0.5, b.y + 1.5) // light far to the left: the shadow goes right
        app.renderOffscreen(backend)
        img = backend.frameBuffer!!
        val rightShadow = luminance(img.getRGB(rightX, y))
        val rightLit = luminance(img.getRGB(leftX, y))
        assertTrue(rightShadow < rightLit - 0.02, "light on the left: right side darker ($rightShadow vs $rightLit)")
    }

    @Test
    fun textShadowFallsAwayFromThePointer() {
        val backend = Offscreen.textBackend(80, 12)
        val (app, button) = setup(backend)
        val b = button.bounds
        val row = b.y + 1
        fun bgAt(x: Int) = backend.buffer.bg[backend.buffer.index(x, row)]
        val background = theme.background.argb

        app.pointAt(79.5, row + 0.5)
        app.renderOffscreen(backend)
        assertTrue(bgAt(b.x - 1) != background, "light on the right: the cell left of the button is shaded")
        assertEquals(background, bgAt(b.right), "light on the right: the cell right of the button is lit")

        app.pointAt(0.5, row + 0.5)
        app.renderOffscreen(backend)
        assertEquals(background, bgAt(b.x - 1), "light on the left: the cell left of the button is lit")
        assertTrue(bgAt(b.right) != background, "light on the left: the cell right of the button is shaded")
    }

    @Test
    fun flatThemesHaveNoLight() {
        val app = App("test", Theme.dark(), AppConfig())
        val backend = Offscreen.textBackend(40, 10)
        Offscreen.render(app, backend, Column().apply { add(Button("Flat")) })
        val before = backend.buffer.bg.copyOf()
        app.dispatch(MouseEvent(MouseAction.Move, MouseButton.None, 39.5, 9.5))
        app.requestRender()
        app.renderOffscreen(backend)
        assertTrue(before.contentEquals(backend.buffer.bg), "moving the mouse changes nothing in a flat theme")
    }
}
