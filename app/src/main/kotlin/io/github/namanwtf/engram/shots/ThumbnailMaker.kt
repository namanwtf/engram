package io.github.namanwtf.engram.shots

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import androidx.core.graphics.scale
import io.github.namanwtf.engram.core.shots.PixelSize
import io.github.namanwtf.engram.core.shots.PreviewResult
import io.github.namanwtf.engram.core.shots.PreviewSteps
import io.github.namanwtf.engram.core.shots.ShotFiles
import io.github.namanwtf.engram.core.shots.ThumbnailSize
import java.io.ByteArrayOutputStream

/**
 * Makes the small preview of a screenshot (D192): about 256 px on the long edge, WebP (JPEG before Android 11) at quality 60, a few
 * kilobytes. Decoded at a power-of-two sample ([ThumbnailSize.sample]) so the full screenshot is never held as a bitmap. The bytes go
 * into the memory like any attachment (encrypted with their own key); nothing is written anywhere else. The verdict follows
 * [PreviewSteps]: [PreviewResult.Undecodable] only when the picture has no size or decodes to nothing; any other failure (memory, an
 * error, a failed compression) is [PreviewResult.RetryLater].
 */
object ThumbnailMaker {
    fun make(encoded: ByteArray): PreviewResult = PreviewSteps.make(
        bounds = {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(encoded, 0, encoded.size, o)
            PixelSize(o.outWidth, o.outHeight)
        },
        decode = { sample -> BitmapFactory.decodeByteArray(encoded, 0, encoded.size, BitmapFactory.Options().apply { inSampleSize = sample }) },
        shrink = { decoded, t ->
            try {
                val small = if (decoded.width == t.width && decoded.height == t.height) decoded else decoded.scale(t.width, t.height)
                try { compress(small) } finally { if (small !== decoded) small.recycle() }
            } finally { decoded.recycle() }
        },
    )

    /** The preview made now, or null (at capture: a missing one is made later, or found undecodable then). */
    fun makeOrNull(encoded: ByteArray): PreviewResult.Made? = make(encoded) as? PreviewResult.Made

    private fun compress(b: Bitmap): Pair<String, ByteArray>? {
        val out = ByteArrayOutputStream(16 * 1024)
        val (format, mime) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY to "image/webp" else Bitmap.CompressFormat.JPEG to "image/jpeg"
        if (!b.compress(format, ShotFiles.THUMB_QUALITY, out)) return null
        return mime to out.toByteArray()
    }
}
