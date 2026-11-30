package dev.billionaire.render.pixel

import java.util.Base64
import java.util.zip.Deflater

/**
 * Encoder for the kitty terminal graphics protocol
 * (https://sw.kovidgoyal.net/kitty/graphics-protocol/).
 *
 * Images are sent as zlib-compressed 24-bit RGB (`f=24,o=z`), base64 encoded and split into chunks of at most
 * 4096 bytes. `a=T` transmits and displays in one step; re-sending an existing image id replaces the image
 * and its placement atomically, which is how changed screen tiles are updated.
 */
class KittyGraphics {
    private val deflater = Deflater(Deflater.BEST_SPEED)
    private var raw = ByteArray(0)
    private var packed = ByteArray(0)
    private val base64 = Base64.getEncoder()

    /**
     * Appends the escape codes that move the cursor to ([col], [row]) (0-based) and display the
     * [pw]×[ph] pixel region at ([px0], [py0]) of [pixels] (ARGB ints, row stride [stride]) as image [id],
     * scaled to exactly [cols]×[rows] cells. The cursor does not move afterwards (`C=1`).
     */
    fun placeRegion(
        out: StringBuilder,
        id: Int,
        col: Int,
        row: Int,
        cols: Int,
        rows: Int,
        pixels: IntArray,
        stride: Int,
        px0: Int,
        py0: Int,
        pw: Int,
        ph: Int,
    ) {
        val size = pw * ph * 3
        if (raw.size < size) raw = ByteArray(size)
        var k = 0
        for (y in py0 until py0 + ph) {
            var idx = y * stride + px0
            for (x in 0 until pw) {
                val p = pixels[idx++]
                raw[k++] = (p shr 16).toByte()
                raw[k++] = (p shr 8).toByte()
                raw[k++] = p.toByte()
            }
        }
        val compressedLen = deflate(size)
        val encoded = base64.encode(if (compressedLen == packed.size) packed else packed.copyOf(compressedLen))

        out.append("\u001b[").append(row + 1).append(';').append(col + 1).append('H')
        var off = 0
        var first = true
        while (true) {
            val end = minOf(off + CHUNK, encoded.size)
            val more = end < encoded.size
            out.append("\u001b_G")
            if (first) {
                out.append("a=T,f=24,o=z,s=").append(pw).append(",v=").append(ph)
                    .append(",i=").append(id).append(",p=1,c=").append(cols).append(",r=").append(rows)
                    .append(",C=1,")
            }
            out.append("q=2,m=").append(if (more) '1' else '0').append(';')
            for (j in off until end) out.append(encoded[j].toInt().toChar())
            out.append("\u001b\\")
            first = false
            off = end
            if (!more) break
        }
    }

    private fun deflate(size: Int): Int {
        deflater.reset()
        deflater.setInput(raw, 0, size)
        deflater.finish()
        if (packed.size < size / 2 + 64) packed = ByteArray(size / 2 + 64)
        var len = 0
        while (!deflater.finished()) {
            if (len == packed.size) packed = packed.copyOf(packed.size * 2)
            len += deflater.deflate(packed, len, packed.size - len)
        }
        return len
    }

    companion object {
        const val CHUNK = 4096

        /** Deletes image [id] and frees its data. */
        fun delete(id: Int) = "\u001b_Ga=d,d=I,i=$id,q=2\u001b\\"
    }
}
