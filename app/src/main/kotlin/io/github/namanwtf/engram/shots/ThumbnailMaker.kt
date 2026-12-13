package io.github.namanwtf.engram.shots

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import androidx.core.graphics.scale
import io.github.namanwtf.engram.core.shots.ShotFiles
import io.github.namanwtf.engram.core.shots.ThumbnailSize
import java.io.ByteArrayOutputStream

/**
 * Makes the small preview of a screenshot (D192): about 256 px on the long edge, WebP (JPEG before Android 11) at quality 60, a few
 * kilobytes. Decoded at a power-of-two sample ([ThumbnailSize.sample]) so the full screenshot is never held as a bitmap. The bytes go
 * into the memory like any attachment (encrypted with their own key); nothing is written anywhere else. Null when the picture cannot
 * be decoded or the preview would be larger than [ShotFiles.MAX_THUMB_BYTES].
 */
object ThumbnailMaker {
    class Preview(val mime: String, val bytes: ByteArray)

    fun make(encoded: ByteArray): Preview? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(encoded, 0, encoded.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) null
        else {
            val decoded = BitmapFactory.decodeByteArray(encoded, 0, encoded.size, BitmapFactory.Options().apply {
                inSampleSize = ThumbnailSize.sample(bounds.outWidth, bounds.outHeight)
            })
            if (decoded == null) null
            else {
                val t = ThumbnailSize.target(bounds.outWidth, bounds.outHeight)
                val small = if (decoded.width == t.width && decoded.height == t.height) decoded else decoded.scale(t.width, t.height)
                if (small !== decoded) decoded.recycle()
                try { compress(small) } finally { small.recycle() }
            }
        }
    } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }

    private fun compress(b: Bitmap): Preview? {
        val out = ByteArrayOutputStream(16 * 1024)
        val (format, mime) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY to "image/webp" else Bitmap.CompressFormat.JPEG to "image/jpeg"
        if (!b.compress(format, ShotFiles.THUMB_QUALITY, out)) return null
        val bytes = out.toByteArray()
        return if (bytes.isEmpty() || bytes.size > ShotFiles.MAX_THUMB_BYTES) null else Preview(mime, bytes)
    }
}
