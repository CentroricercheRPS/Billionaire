package dev.billionaire.demo

import java.awt.image.BufferedImage
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sqrt

/** Procedurally generated pictures, so the demo needs no image files. */
object Images {
    /** The Mandelbrot set with smooth (continuous) coloring and a cosine palette. */
    fun mandelbrot(w: Int, h: Int, maxIter: Int = 220): BufferedImage {
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val scale = 3.0 / w
        val cx = -0.65
        val cy = 0.0
        for (py in 0 until h) {
            for (px in 0 until w) {
                val x0 = cx + (px - w / 2.0) * scale
                val y0 = cy + (py - h / 2.0) * scale
                var x = 0.0
                var y = 0.0
                var i = 0
                while (x * x + y * y <= 256.0 && i < maxIter) {
                    val xt = x * x - y * y + x0
                    y = 2 * x * y + y0
                    x = xt
                    i++
                }
                val rgb = if (i >= maxIter) {
                    0x0b0d17
                } else {
                    val smooth = i + 1 - ln(ln(sqrt(x * x + y * y))) / ln(2.0)
                    palette(sqrt(smooth / maxIter) * 2.2)
                }
                img.setRGB(px, py, rgb)
            }
        }
        return img
    }

    /** Cosine palette: a + b·cos(2π(c·t + d)). */
    private fun palette(t: Double): Int {
        fun ch(d: Double) = (255 * (0.5 + 0.5 * cos(2 * PI * (t + d)))).toInt().coerceIn(0, 255)
        return (ch(0.58) shl 16) or (ch(0.68) shl 8) or ch(0.78)
    }
}
