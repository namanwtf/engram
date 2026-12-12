package io.github.namanwtf.engram.ocr

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import io.github.namanwtf.engram.core.ocr.ImageSource
import io.github.namanwtf.engram.core.ocr.RgbImage
import io.github.namanwtf.engram.core.ocr.Strips
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * A picture for the OCR pipeline, decoded with bounded memory:
 *
 * - an ordinary picture is decoded once with its long side at most [MAX_SIDE] (the detector never looks at more), turned upright from
 *   its EXIF orientation (ImageDecoder does that itself from Android 9; below, androidx.exifinterface reads the tag);
 * - a picture much taller than wide (a long screenshot) is never decoded whole: each band the pipeline asks for is decoded on its own
 *   with [BitmapRegionDecoder], its width at most [MAX_SIDE].
 *
 * Transparent pixels are put on white (a transparent PNG would otherwise read as black). [close] clears the pixels still held.
 */
class PictureSource private constructor(
    override val width: Int,
    override val height: Int,
    private var whole: RgbImage?,
    private val regions: BitmapRegionDecoder?,
    /** Source pixels per pixel of this picture (bands only). */
    private val scale: Double,
    private val sample: Int,
) : ImageSource, Closeable {

    override fun rows(top: Int, bottom: Int): RgbImage {
        whole?.let { return it.rows(top, bottom) }
        val r = regions ?: error("closed")
        val srcW = r.width; val srcH = r.height
        val y0 = (top * scale).roundToInt().coerceIn(0, srcH - 1)
        val y1 = (bottom * scale).roundToInt().coerceIn(y0 + 1, srcH)
        val opts = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val bmp = r.decodeRegion(Rect(0, y0, srcW, y1), opts) ?: error("band $top..$bottom could not be decoded")
        val wantH = bottom - top
        return try {
            val img = pixels(bmp)
            if (img.width == width && img.height == wantH) img else img.resize(width, wantH).also { img.argb.fill(0) }
        } finally { bmp.recycle() }
    }

    override fun close() {
        whole?.argb?.fill(0); whole = null
        regions?.recycle()
    }

    companion object {
        /** Longest side a picture is decoded at; for bands, the widest. */
        const val MAX_SIDE = 2000

        /** Null when Android cannot decode [encoded]. */
        fun open(encoded: ByteArray): PictureSource? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(encoded, 0, encoded.size, bounds)
            val w = bounds.outWidth; val h = bounds.outHeight
            if (w <= 0 || h <= 0) return null
            val orientation = orientation(encoded)
            if (orientation == ExifInterface.ORIENTATION_NORMAL && h > w * Strips.ASPECT) {
                bands(encoded, w, h)?.let { return it }
            }
            val img = whole(encoded, w, h, orientation) ?: return null
            return PictureSource(img.width, img.height, img, null, 1.0, 1)
        }

        private fun bands(encoded: ByteArray, w: Int, h: Int): PictureSource? {
            val decoder = try {
                @Suppress("DEPRECATION") // the (bytes, offset, length) form without the flag is Android 12 and later
                BitmapRegionDecoder.newInstance(encoded, 0, encoded.size, false)
            } catch (_: Exception) { null } ?: return null
            var sample = 1
            while (w / (sample * 2) >= MAX_SIDE) sample *= 2
            val outW = minOf(MAX_SIDE, w / sample)
            val scale = w.toDouble() / outW
            return PictureSource(outW, max(1, (h / scale).roundToInt()), null, decoder, scale, sample)
        }

        /** The whole picture, upright, long side at most [MAX_SIDE]. */
        private fun whole(encoded: ByteArray, w: Int, h: Int, orientation: Int): RgbImage? {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val bmp = try {
                    ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(encoded))) { d, info, _ ->
                        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE // getPixels needs a software bitmap
                        val sw = info.size.width; val sh = info.size.height // already upright
                        val f = MAX_SIDE.toDouble() / max(sw, sh)
                        if (f < 1.0) d.setTargetSize(max(1, (sw * f).roundToInt()), max(1, (sh * f).roundToInt()))
                    }
                } catch (_: Exception) { null } ?: return null
                return try { pixels(bmp) } finally { bmp.recycle() }
            }
            // Android 8: power-of-two sampling that keeps the long side at least MAX_SIDE, then scaling to it while decoding
            val long = max(w, h)
            var sample = 1
            while (long / (sample * 2) >= MAX_SIDE) sample *= 2
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
                if (long / sample > MAX_SIDE) { inScaled = true; inDensity = long / sample; inTargetDensity = MAX_SIDE }
            }
            val bmp = BitmapFactory.decodeByteArray(encoded, 0, encoded.size, opts) ?: return null
            val img = try { pixels(bmp) } finally { bmp.recycle() }
            val upright = img.oriented(orientation)
            if (upright !== img) img.argb.fill(0)
            return upright
        }

        private fun orientation(encoded: ByteArray): Int = try {
            ExifInterface(ByteArrayInputStream(encoded)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
                .takeIf { it in 1..8 } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Exception) { ExifInterface.ORIENTATION_NORMAL }

        private fun pixels(bmp: Bitmap): RgbImage {
            val w = bmp.width; val h = bmp.height
            val px = IntArray(w * h)
            bmp.getPixels(px, 0, w, 0, 0, w, h)
            for (i in px.indices) {
                val p = px[i]
                val a = p ushr 24
                if (a == 255) continue
                fun on(c: Int) = (c * a + 255 * (255 - a)) / 255
                px[i] = (0xff shl 24) or (on((p shr 16) and 0xff) shl 16) or (on((p shr 8) and 0xff) shl 8) or on(p and 0xff)
            }
            return RgbImage(w, h, px)
        }
    }
}
