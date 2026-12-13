package io.github.namanwtf.engram.core.shots

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** D192: only a real decode failure means "no preview is possible"; everything else is tried again later. */
class PreviewStepsTest {
    private val ok: (String, PixelSize) -> Pair<String, ByteArray>? = { _, _ -> "image/webp" to ByteArray(5_000) }

    @Test fun aPictureThatDecodesGetsItsPreviewAtTheRightSize() {
        var sample = 0
        var target: PixelSize? = null
        val r = PreviewSteps.make({ PixelSize(1080, 2400) }, { s -> sample = s; "bitmap" }) { _, t -> target = t; "image/webp" to ByteArray(7_000) }
        assertIs<PreviewResult.Made>(r)
        assertEquals("image/webp", r.mime)
        assertEquals(ThumbnailSize.sample(1080, 2400), sample)
        assertEquals(ThumbnailSize.target(1080, 2400), target)
    }

    @Test fun noSizeOrNothingDecodedIsUndecodable() {
        assertEquals(PreviewResult.Undecodable, PreviewSteps.make({ PixelSize(-1, -1) }, { "b" }, ok))
        assertEquals(PreviewResult.Undecodable, PreviewSteps.make({ PixelSize(0, 300) }, { "b" }, ok))
        assertEquals(PreviewResult.Undecodable, PreviewSteps.make({ null }, { "b" }, ok))
        assertEquals(PreviewResult.Undecodable, PreviewSteps.make<String>({ PixelSize(100, 100) }, { null }, ok))
    }

    @Test fun everythingElseIsTriedAgainLater() {
        val failures = listOf(
            PreviewSteps.make({ throw IllegalStateException("bounds") }, { "b" }, ok),
            PreviewSteps.make({ PixelSize(100, 100) }, { throw OutOfMemoryError() }, ok),
            PreviewSteps.make({ PixelSize(100, 100) }, { throw RuntimeException("decoder") }, ok),
            PreviewSteps.make({ PixelSize(100, 100) }, { "b" }) { _, _ -> throw OutOfMemoryError() },
            PreviewSteps.make({ PixelSize(100, 100) }, { "b" }) { _, _ -> null }, // the compression failed
            PreviewSteps.make({ PixelSize(100, 100) }, { "b" }) { _, _ -> "image/webp" to ByteArray(0) },
            PreviewSteps.make({ PixelSize(100, 100) }, { "b" }) { _, _ -> "image/webp" to ByteArray(ShotFiles.MAX_THUMB_BYTES + 1) },
        )
        assertTrue(failures.all { it is PreviewResult.RetryLater }, failures.toString())
    }
}
