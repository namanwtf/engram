package io.github.namanwtf.engram.core.shots

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The files of a screenshot and what the person decided about its image (D190 to D195). A screenshot item holds its full image (an
 * attachment of kind [IMAGE]) and, once made, a small preview (kind [THUMB]): about [THUMB_LONG_EDGE] pixels on the long edge, lossy at
 * quality [THUMB_QUALITY], encrypted like every attachment. When an old image is removed only the full image goes; the item, its text,
 * its facts and the preview stay. Forgetting the item removes everything, the preview included.
 */
object ShotFiles {
    const val IMAGE = "image"
    const val THUMB = "thumb"

    /** `image_expiry.state`: the person chose to keep the full image (it is never offered for removal again until they change it). */
    const val STATE_KEEP = "keep"
    /** `image_expiry.state`: the full image was removed at `image_expiry.at`; text, facts and the preview stay. */
    const val STATE_REMOVED = "removed"

    /** The long edge of a preview, in pixels. */
    const val THUMB_LONG_EDGE = 256
    /** The quality of a preview (WebP or JPEG). */
    const val THUMB_QUALITY = 60
    /** No preview is larger than this; one that would be is not kept (a 256 px WebP at quality 60 is 5 to 30 KB). */
    const val MAX_THUMB_BYTES = 256 * 1024
}

/** Width and height in pixels. */
data class PixelSize(val width: Int, val height: Int)

/**
 * The size arithmetic of a preview, apart from Android so it is tested on the JVM. The app decodes the picture at a power-of-two
 * [sample] (never below the preview's size), then scales it to [target] and compresses it.
 */
object ThumbnailSize {
    /** The preview's size for a picture of [width] x [height]: the long edge [edge] (never larger than the picture), the ratio kept. */
    fun target(width: Int, height: Int, edge: Int = ShotFiles.THUMB_LONG_EDGE): PixelSize {
        require(width > 0 && height > 0 && edge > 0)
        val long = max(width, height)
        if (long <= edge) return PixelSize(width, height)
        val f = edge.toDouble() / long
        return PixelSize(max(1, (width * f).roundToInt()), max(1, (height * f).roundToInt()))
    }

    /**
     * The largest power of two to decode [width] x [height] at, so that the decoded picture's long edge is still at least [edge]: the
     * decoder then holds a few hundred pixels, never the whole screenshot.
     */
    fun sample(width: Int, height: Int, edge: Int = ShotFiles.THUMB_LONG_EDGE): Int {
        require(width > 0 && height > 0 && edge > 0)
        val long = max(width, height)
        var s = 1
        while (long / (s * 2) >= edge) s *= 2
        return s
    }
}

/** What came of one try at a screenshot's preview. */
sealed interface PreviewResult {
    /** The preview: [mime] and its bytes (at most [ShotFiles.MAX_THUMB_BYTES]). */
    class Made(val mime: String, val bytes: ByteArray) : PreviewResult

    /** The picture cannot be decoded at all (no size found in it, or the decoder gave nothing back): no preview is possible, ever. */
    data object Undecodable : PreviewResult

    /** Something that may pass (memory, a failed compression, an error): try again later. Never a reason to drop the image unseen. */
    data class RetryLater(val why: String) : PreviewResult
}

/**
 * The steps of making a preview, apart from Android so the verdict is tested on the JVM: [bounds] reads the picture's size, [decode]
 * decodes it at a power-of-two sample, [shrink] scales and compresses the decoded picture to (mime, bytes) and frees it. Only a picture
 * whose size is not found (null or not positive) or that decodes to nothing is [PreviewResult.Undecodable]; an exception, running out
 * of memory, a failed compression or a preview that is too large is [PreviewResult.RetryLater].
 */
object PreviewSteps {
    fun <B : Any> make(bounds: () -> PixelSize?, decode: (sample: Int) -> B?, shrink: (B, PixelSize) -> Pair<String, ByteArray>?): PreviewResult = try {
        val size = bounds()
        if (size == null || size.width <= 0 || size.height <= 0) PreviewResult.Undecodable
        else {
            val decoded = decode(ThumbnailSize.sample(size.width, size.height))
            if (decoded == null) PreviewResult.Undecodable
            else {
                val out = shrink(decoded, ThumbnailSize.target(size.width, size.height))
                when {
                    out == null -> PreviewResult.RetryLater("compress")
                    out.second.isEmpty() || out.second.size > ShotFiles.MAX_THUMB_BYTES -> PreviewResult.RetryLater("size")
                    else -> PreviewResult.Made(out.first, out.second)
                }
            }
        }
    } catch (_: OutOfMemoryError) {
        PreviewResult.RetryLater("memory")
    } catch (e: Exception) {
        PreviewResult.RetryLater(e.javaClass.simpleName)
    }
}
