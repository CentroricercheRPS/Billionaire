package dev.billionaire

import dev.billionaire.core.Key
import dev.billionaire.core.KeyEvent
import dev.billionaire.core.MouseAction
import dev.billionaire.core.MouseButton
import dev.billionaire.core.MouseEvent
import dev.billionaire.core.Theme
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

    private fun check(theme: Theme = Theme.dark(), makeBackend: (CapturingOutput) -> RenderBackend) {
        val out = CapturingOutput()
        val backend = makeBackend(out)
        val app = App("test", theme, AppConfig())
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
            is IntArray -> {
                full as IntArray
                val width = (backend as KittyBackend).frameBuffer!!.width
                // compare RGB only: Java2D leaves the unused top byte of TYPE_INT_RGB pixels in varying states
                val diff = partial.indices.filter { (partial[it] xor full[it]) and 0xFFFFFF != 0 }
                val where = if (diff.isEmpty()) "" else {
                    val xs = diff.map { it % width }
                    val ys = diff.map { it / width }
                    val img = java.awt.image.BufferedImage(width, full.size / width, java.awt.image.BufferedImage.TYPE_INT_RGB)
                    img.setRGB(0, 0, width, full.size / width, partial, 0, width)
                    Offscreen.savePng(img, java.io.File("build/partial-repaint-failure-partial.png"))
                    img.setRGB(0, 0, width, full.size / width, full, 0, width)
                    Offscreen.savePng(img, java.io.File("build/partial-repaint-failure-full.png"))
                    "${diff.size} pixels differ in x ${xs.min()}..${xs.max()}, y ${ys.min()}..${ys.max()} (see build/partial-repaint-failure-*.png)"
                }
                assertTrue(diff.isEmpty(), where)
            }
            else -> assertTrue(partial == full, "cell buffers differ")
        }
        assertTrue(partialOutput.isNotEmpty())
    }

    @Test
    fun kitty() = check { Offscreen.kittyBackend(48, 16, 8, 16, it) }

    @Test
    fun text() = check { Offscreen.textBackend(48, 16, out = it) }

    // Gold: 3D relief and cast shadows reaching outside the widgets. The light is fixed here, because a moving
    // light is (by design) only applied on the next full frame.
    private val fixedGold = Theme.gold().let { it.copy(lighting = it.lighting!!.copy(followPointer = false, position = 0.9 to 0.1)) }

    @Test
    fun kittyWithShadows() = check(fixedGold) { Offscreen.kittyBackend(48, 16, 8, 16, it) }

    @Test
    fun textWithShadows() = check(fixedGold) { Offscreen.textBackend(48, 16, out = it) }
}
