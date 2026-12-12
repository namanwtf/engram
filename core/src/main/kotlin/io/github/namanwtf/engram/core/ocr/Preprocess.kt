package io.github.namanwtf.engram.core.ocr

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A float tensor in NCHW order with N = 1. */
class Chw(val channels: Int, val height: Int, val width: Int, val data: FloatArray) {
    init { require(data.size == channels * height * width) }
    val shape: LongArray get() = longArrayOf(1, channels.toLong(), height.toLong(), width.toLong())
}

/**
 * The detector's input: the picture scaled so both sides are multiples of 32 (the DB network halves the size five times), normalised
 * with the ImageNet mean and deviation, channels in B, G, R order (PaddleOCR reads pictures with OpenCV, which is BGR, and its models
 * were trained that way).
 */
object DetPreprocess {
    private val MEAN = floatArrayOf(0.485f, 0.456f, 0.406f)
    private val STD = floatArrayOf(0.229f, 0.224f, 0.225f)

    /**
     * Target size (width, height). Small pictures are enlarged until the short side is [minSide] (PP-OCRv4's `limit_type=min`), large
     * ones shrunk until the long side is at most [maxSide]; each side is then rounded to a multiple of 32, never below 32.
     */
    fun targetSize(w: Int, h: Int, minSide: Int = 736, maxSide: Int = 2000): Pair<Int, Int> {
        var ratio = if (min(w, h) < minSide) minSide.toDouble() / min(w, h) else 1.0
        if (max(w, h) * ratio > maxSide) ratio = maxSide.toDouble() / max(w, h)
        fun r32(v: Double) = max(32, (v / 32).roundToInt() * 32)
        return r32(w * ratio) to r32(h * ratio)
    }

    fun tensor(img: RgbImage, minSide: Int = 736, maxSide: Int = 2000): Chw {
        val (tw, th) = targetSize(img.width, img.height, minSide, maxSide)
        val r = img.resize(tw, th)
        val plane = tw * th
        val out = FloatArray(3 * plane)
        for (i in 0 until plane) {
            val p = r.argb[i]
            val b = (p and 0xff) / 255f; val g = ((p shr 8) and 0xff) / 255f; val red = ((p shr 16) and 0xff) / 255f
            out[i] = (b - MEAN[0]) / STD[0]
            out[plane + i] = (g - MEAN[1]) / STD[1]
            out[2 * plane + i] = (red - MEAN[2]) / STD[2]
        }
        return Chw(3, th, tw, out)
    }
}

/**
 * The recogniser's input: one cropped line scaled to height 48 (PP-OCRv3 and later), its width following the line's aspect ratio, padded
 * on the right to at least [minWidth] (PaddleOCR's 320 for a 48-pixel line), normalised to [-1, 1], channels B, G, R.
 */
object RecPreprocess {
    const val HEIGHT = 48

    fun width(cropW: Int, cropH: Int, minWidth: Int = 320, maxWidth: Int = 2400): Pair<Int, Int> {
        val scaled = min(maxWidth, max(1, ceil(HEIGHT * cropW.toDouble() / max(1, cropH)).toInt()))
        return scaled to max(minWidth, scaled)
    }

    fun tensor(crop: RgbImage, minWidth: Int = 320, maxWidth: Int = 2400): Chw {
        val (scaled, padded) = width(crop.width, crop.height, minWidth, maxWidth)
        val r = crop.resize(scaled, HEIGHT)
        val plane = padded * HEIGHT
        val out = FloatArray(3 * plane) // the padding stays 0, which is mid-grey after normalisation (as in PaddleOCR)
        for (y in 0 until HEIGHT) for (x in 0 until scaled) {
            val p = r.argb[y * scaled + x]
            val i = y * padded + x
            out[i] = ((p and 0xff) / 255f - 0.5f) / 0.5f
            out[plane + i] = (((p shr 8) and 0xff) / 255f - 0.5f) / 0.5f
            out[2 * plane + i] = (((p shr 16) and 0xff) / 255f - 0.5f) / 0.5f
        }
        return Chw(3, HEIGHT, padded, out)
    }
}

/** Cuts a box out of the picture and straightens it (PaddleOCR's `get_rotate_crop_image`, without OpenCV). */
object PerspectiveCrop {
    fun crop(img: RgbImage, q: Quad): RgbImage {
        val w = max(1, max(Quad.dist(q.tl, q.tr), Quad.dist(q.bl, q.br)).toInt())
        val h = max(1, max(Quad.dist(q.tl, q.bl), Quad.dist(q.tr, q.br)).toInt())
        val dst = listOf(Pt(0.0, 0.0), Pt(w.toDouble(), 0.0), Pt(w.toDouble(), h.toDouble()), Pt(0.0, h.toDouble()))
        // map each output pixel back into the picture
        val m = try { Geometry.homography(dst, q.points) } catch (_: IllegalArgumentException) { return RgbImage.of(w, h) }
        val out = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val s = Geometry.apply(m, x.toDouble(), y.toDouble())
            out[y * w + x] = img.sample(s.x, s.y)
        }
        val c = RgbImage(w, h, out)
        // a box much taller than wide is vertical text: turn it so the line reads left to right
        return if (h.toDouble() / w >= 1.5) c.rotate90ccw() else c
    }
}
