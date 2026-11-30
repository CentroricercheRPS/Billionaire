package dev.billionaire

import dev.billionaire.core.Key
import dev.billionaire.core.KeyEvent
import dev.billionaire.core.MouseAction
import dev.billionaire.core.MouseButton
import dev.billionaire.core.MouseEvent
import dev.billionaire.render.RenderBackend
import dev.billionaire.render.pixel.KittyBackend
import dev.billionaire.render.text.TextBackend
import dev.billionaire.testing.CapturingOutput
import dev.billionaire.testing.Offscreen
import dev.billionaire.widgets.Button
import dev.billionaire.widgets.Label
import dev.billionaire.widgets.ProgressBar
import dev.billionaire.widgets.TextField
import java.awt.image.DataBufferInt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Repainting only the damaged area must give exactly the same frame as repainting everything. */
class PartialRepaintTest {
    private class Ui(val app: App) {
        lateinit var label: Label
        lateinit var progress: ProgressBar
        lateinit var field: TextField
        lateinit var button: Button

        val root = column {
            panel("Panel") {
                label = label("Status: idle")
                progress = progressBar(0.25)
                field = textField(placeholder = "type here")
                row { button = button("&Go") {} }
            }
        }
    }

    private fun snapshot(backend: RenderBackend): Any = when (backend) {
        is KittyBackend -> (backend.frameBuffer!!.raster.dataBuffer as DataBufferInt).data.copyOf()
        is TextBackend -> with(backend.buffer) { listOf(text.toList(), fg.toList(), bg.toList(), attr.toList()) }
        else -> error("unknown backend")
    }

    private fun check(makeBackend: (CapturingOutput) -> RenderBackend) {
        val out = CapturingOutput()
        val backend = makeBackend(out)
        val app = App("test", config = AppConfig())
        val ui = Ui(app)
        Offscreen.render(app, backend, ui.root)
        app.focus(ui.field) // focus changes repaint everything: do it before the partial frame
        app.renderOffscreen(backend)
        out.take()

        // small state changes that only repaint the widgets involved
        ui.label.text = "Status: busy" // same width: no relayout
        ui.progress.value = 0.75
        app.dispatch(KeyEvent(Key.Character, 'h'.code))
        app.dispatch(KeyEvent(Key.Character, 'i'.code))
        val b = ui.button.bounds
        app.dispatch(MouseEvent(MouseAction.Move, MouseButton.None, b.x + 1.5, b.y + 1.5))
        app.renderOffscreen(backend)
        assertNotNull(backend.lastDamage, "the frame should have been painted partially")
        val partialOutput = out.take()
        val partial = snapshot(backend)

        app.requestRender()
        app.renderOffscreen(backend)
        val full = snapshot(backend)
        when (partial) {
            is IntArray -> assertContentEquals(full as IntArray, partial)
            else -> assertTrue(partial == full, "cell buffers differ")
        }
        assertTrue(partialOutput.isNotEmpty())
    }

    @Test
    fun kitty() = check { Offscreen.kittyBackend(48, 16, 8, 16, it) }

    @Test
    fun text() = check { Offscreen.textBackend(48, 16, out = it) }
}
