package dev.billionaire.render

import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.util.WeakHashMap

/** Caches scaled copies of images so they are not resampled on every frame. */
class ImageCache {
    private class Entry(val key: Long, val image: BufferedImage)

    private val cache = WeakHashMap<BufferedImage, Entry>()

    /** [src] scaled to exactly [w]×[h]; when [background] is not null, transparency is flattened onto it. */
    fun scaled(src: BufferedImage, w: Int, h: Int, background: Int? = null): BufferedImage {
        val key = (w.toLong() shl 40) or (h.toLong() shl 16) or ((background ?: 0).toLong() and 0xFFFF)
        cache[src]?.let { if (it.key == key) return it.image }
        val out = resize(src, w.coerceAtLeast(1), h.coerceAtLeast(1), background)
        cache[src] = Entry(key, out)
        return out
    }

    private fun resize(src: BufferedImage, w: Int, h: Int, background: Int?): BufferedImage {
        var cur = src
        var cw = src.width
        var ch = src.height
        // progressive halving keeps quality when shrinking a lot
        while (cw / 2 >= w && ch / 2 >= h && cw > 1 && ch > 1) {
            cw /= 2
            ch /= 2
            cur = draw(cur, cw, ch, null)
        }
        return draw(cur, w, h, background)
    }

    private fun draw(src: BufferedImage, w: Int, h: Int, background: Int?): BufferedImage {
        val dst = BufferedImage(w, h, if (background != null) BufferedImage.TYPE_INT_RGB else BufferedImage.TYPE_INT_ARGB)
        val g = dst.createGraphics()
        if (background != null) {
            g.color = java.awt.Color(background)
            g.fillRect(0, 0, w, h)
        }
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
        g.drawImage(src, 0, 0, w, h, null)
        g.dispose()
        return dst
    }
}
