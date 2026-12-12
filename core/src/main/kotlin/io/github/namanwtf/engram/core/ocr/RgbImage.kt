package io.github.namanwtf.engram.core.ocr

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * A decoded picture as packed ARGB pixels, row by row (what Android's `Bitmap.getPixels` gives). Plain Kotlin so the whole OCR pipeline
 * runs in JVM tests.
 */
class RgbImage(val width: Int, val height: Int, val argb: IntArray) {
    init { require(width > 0 && height > 0 && argb.size == width * height) { "bad image ${width}x$height (${argb.size} pixels)" } }

    fun pixel(x: Int, y: Int): Int = argb[y * width + x]

    /** Bilinear resize with half-pixel centres (the same sampling as OpenCV's INTER_LINEAR). */
    fun resize(newW: Int, newH: Int): RgbImage {
        require(newW > 0 && newH > 0)
        if (newW == width && newH == height) return this
        val out = IntArray(newW * newH)
        val sx = width.toDouble() / newW
        val sy = height.toDouble() / newH
        for (y in 0 until newH) {
            val fy = ((y + 0.5) * sy - 0.5).coerceIn(0.0, (height - 1).toDouble())
            val y0 = floor(fy).toInt(); val y1 = min(y0 + 1, height - 1); val wy = fy - y0
            for (x in 0 until newW) {
                val fx = ((x + 0.5) * sx - 0.5).coerceIn(0.0, (width - 1).toDouble())
                val x0 = floor(fx).toInt(); val x1 = min(x0 + 1, width - 1); val wx = fx - x0
                out[y * newW + x] = blend(argb[y0 * width + x0], argb[y0 * width + x1], argb[y1 * width + x0], argb[y1 * width + x1], wx, wy)
            }
        }
        return RgbImage(newW, newH, out)
    }

    /** The pixel at a fractional position, bilinear, with the border repeated outside the picture (OpenCV's BORDER_REPLICATE). */
    fun sample(fx: Double, fy: Double): Int {
        val cx = fx.coerceIn(0.0, (width - 1).toDouble()); val cy = fy.coerceIn(0.0, (height - 1).toDouble())
        val x0 = floor(cx).toInt(); val y0 = floor(cy).toInt()
        val x1 = min(x0 + 1, width - 1); val y1 = min(y0 + 1, height - 1)
        return blend(argb[y0 * width + x0], argb[y0 * width + x1], argb[y1 * width + x0], argb[y1 * width + x1], cx - x0, cy - y0)
    }

    /** Turned a quarter turn counter-clockwise (numpy's `rot90` as PaddleOCR uses it for tall crops). */
    fun rotate90ccw(): RgbImage {
        val out = IntArray(width * height)
        // new image is height x width; new (x', y') = (y, width - 1 - x)
        for (y in 0 until height) for (x in 0 until width) out[(width - 1 - x) * height + y] = argb[y * width + x]
        return RgbImage(height, width, out)
    }

    companion object {
        fun of(width: Int, height: Int, color: Int = 0xFFFFFFFF.toInt()) = RgbImage(width, height, IntArray(width * height) { color })

        private fun blend(p00: Int, p01: Int, p10: Int, p11: Int, wx: Double, wy: Double): Int {
            fun ch(shift: Int): Int {
                val a = (p00 shr shift) and 0xff; val b = (p01 shr shift) and 0xff
                val c = (p10 shr shift) and 0xff; val d = (p11 shr shift) and 0xff
                val top = a + (b - a) * wx; val bottom = c + (d - c) * wx
                return max(0, min(255, (top + (bottom - top) * wy + 0.5).toInt()))
            }
            return (0xff shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }
    }
}
