package io.github.namanwtf.engram.ui.common

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.material3.MaterialTheme
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.roundToInt

/** Turns an attachment id into a small picture: the session's decoder on the phone, a stand-in in the screenshot tests. */
fun interface PictureLoader {
    suspend fun load(attachmentId: String, maxPx: Int): ImageBitmap?
}

val LocalPictureLoader = staticCompositionLocalOf { PictureLoader { _, _ -> null } }

/** Decodes [encoded] upright, its long side at most [maxPx]. Null when Android cannot decode it. */
fun decodePicture(encoded: ByteArray, maxPx: Int): ImageBitmap? = try {
    val bmp: Bitmap? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(encoded))) { d, info, _ ->
            val f = maxPx.toDouble() / max(info.size.width, info.size.height)
            if (f < 1.0) d.setTargetSize(max(1, (info.size.width * f).roundToInt()), max(1, (info.size.height * f).roundToInt()))
        }
    } else {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(encoded, 0, encoded.size, bounds)
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxPx) sample *= 2
        BitmapFactory.decodeByteArray(encoded, 0, encoded.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }
    bmp?.asImageBitmap()
} catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }

/** A picture of the memory, loaded when it comes on screen. A quiet tile until it is ready (or if it cannot be shown). */
@Composable
fun AttachmentPicture(
    attachmentId: String, maxPx: Int, contentDescription: String?, modifier: Modifier = Modifier, scale: ContentScale = ContentScale.Crop,
    alignment: Alignment = Alignment.Center,
) {
    val loader = LocalPictureLoader.current
    val image by produceState<ImageBitmap?>(null, attachmentId, maxPx) { value = loader.load(attachmentId, maxPx) }
    val img = image
    if (img == null) Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest))
    else Image(img, contentDescription = contentDescription, modifier = modifier, alignment = alignment, contentScale = scale)
}
