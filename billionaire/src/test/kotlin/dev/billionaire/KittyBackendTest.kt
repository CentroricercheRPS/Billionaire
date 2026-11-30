package dev.billionaire

import dev.billionaire.render.pixel.KittyBackend
import dev.billionaire.testing.CapturingOutput
import dev.billionaire.testing.Offscreen
import dev.billionaire.widgets.Label
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Inflater
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Decodes the escape stream produced by [KittyBackend] and checks it against the frame buffer. */
class KittyBackendTest {
    private data class Image(val keys: Map<String, String>, val payload: ByteArray, val col: Int, val row: Int)

    private val apc = Regex("\u001b_G([^;]*);([^\u001b]*)\u001b\\\\")
    private val cup = Regex("\u001b\\[(\\d+);(\\d+)H")

    private fun decode(stream: String): List<Image> {
        val images = ArrayList<Image>()
        var keys: Map<String, String>? = null
        var col = 0
        var row = 0
        val b64 = StringBuilder()
        var pos = 0
        while (true) {
            val m = apc.find(stream, pos) ?: break
            val before = stream.substring(pos, m.range.first)
            cup.findAll(before).lastOrNull()?.let {
                row = it.groupValues[1].toInt() - 1
                col = it.groupValues[2].toInt() - 1
            }
            val k = m.groupValues[1].split(',').filter { it.isNotEmpty() }.associate { it.substringBefore('=') to it.substringAfter('=') }
            val chunk = m.groupValues[2]
            assertTrue(chunk.length <= 4096, "chunks must be at most 4096 bytes")
            if (k["a"] == "d") {
                pos = m.range.last + 1
                continue
            }
            if (keys == null) keys = k
            b64.append(chunk)
            if (k["m"] == "0") {
                images += Image(keys, Base64.getDecoder().decode(b64.toString()), col, row)
                keys = null
                b64.setLength(0)
            }
            pos = m.range.last + 1
        }
        return images
    }

    private fun inflate(data: ByteArray): ByteArray {
        val inf = Inflater()
        inf.setInput(data)
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (!inf.finished()) out.write(buf, 0, inf.inflate(buf))
        return out.toByteArray()
    }

    @Test
    fun framesAreTransmittedAsTilesAndOnlyChangesAreResent() {
        val out = CapturingOutput()
        val backend = KittyBackend(out, cols = 40, rows = 10, cellWidth = 8, cellHeight = 16, tileCols = 16, tileRows = 4)
        val app = App("test", config = AppConfig())
        val label = Label("Hello kitty")
        Offscreen.render(app, backend, label)

        val first = decode(out.take())
        assertEquals(3 * 3, first.size, "40x10 cells with 16x4 tiles -> 3x3 tiles")
        val fb = backend.frameBuffer!!
        for (img in first) {
            assertEquals("T", img.keys["a"])
            assertEquals("24", img.keys["f"])
            assertEquals("z", img.keys["o"])
            assertEquals("1", img.keys["C"])
            val w = img.keys.getValue("s").toInt()
            val h = img.keys.getValue("v").toInt()
            assertEquals(img.keys.getValue("c").toInt() * 8, w)
            assertEquals(img.keys.getValue("r").toInt() * 16, h)
            val rgb = inflate(img.payload)
            assertEquals(w * h * 3, rgb.size)
            // compare a few pixels with the frame buffer
            for ((px, py) in listOf(0 to 0, w - 1 to h - 1, w / 2 to h / 2)) {
                val expected = fb.getRGB(img.col * 8 + px, img.row * 16 + py) and 0xFFFFFF
                val i = (py * w + px) * 3
                val actual = ((rgb[i].toInt() and 0xFF) shl 16) or ((rgb[i + 1].toInt() and 0xFF) shl 8) or (rgb[i + 2].toInt() and 0xFF)
                assertEquals(expected, actual, "pixel ($px,$py) of tile at ${img.col},${img.row}")
            }
        }

        // nothing changed: nothing is sent
        app.renderOffscreen(backend)
        assertEquals("", out.take())

        // a change in the first cells only re-sends the first tile
        label.text = "Hello KITTY"
        app.renderOffscreen(backend)
        val second = decode(out.take())
        assertEquals(1, second.size)
        assertEquals(0 to 0, second[0].col to second[0].row)
    }
}
