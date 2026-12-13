package io.github.namanwtf.engram.core.shots

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** D192: the size arithmetic of a preview (the app decodes and compresses; this decides how large). */
class ThumbnailSizeTest {
    @Test fun theLongEdgeBecomes256AndTheRatioIsKept() {
        assertEquals(PixelSize(118, 256), ThumbnailSize.target(1080, 2340)) // a tall phone screenshot
        assertEquals(PixelSize(256, 118), ThumbnailSize.target(2340, 1080)) // the same, turned
        assertEquals(PixelSize(256, 192), ThumbnailSize.target(2208, 1656)) // an unfolded inner screen
        assertEquals(PixelSize(256, 256), ThumbnailSize.target(1440, 1440))
    }

    @Test fun aSmallPictureIsNeverMadeLargerAndAThinOneKeepsAPixel() {
        assertEquals(PixelSize(200, 100), ThumbnailSize.target(200, 100))
        assertEquals(PixelSize(256, 10), ThumbnailSize.target(256, 10))
        assertEquals(PixelSize(256, 1), ThumbnailSize.target(10_000, 3))
        assertEquals(PixelSize(1, 256), ThumbnailSize.target(2, 20_000))
        assertFailsWith<IllegalArgumentException> { ThumbnailSize.target(0, 100) }
        assertFailsWith<IllegalArgumentException> { ThumbnailSize.sample(100, -1) }
    }

    @Test fun theDecoderSampleKeepsAtLeastThePreviewSize() {
        assertEquals(8, ThumbnailSize.sample(1080, 2340)) // decoded at 135 x 292
        assertEquals(4, ThumbnailSize.sample(1080, 1920)) // decoded at 270 x 480 (an eighth would be 240 long)
        assertEquals(1, ThumbnailSize.sample(300, 200))
        assertEquals(1, ThumbnailSize.sample(100, 50))
        for (w in listOf(1, 255, 256, 257, 511, 512, 513, 1080, 1440, 2208, 3000, 9999)) for (h in listOf(1, 300, 2340, 5000)) {
            val s = ThumbnailSize.sample(w, h)
            assertTrue(s >= 1 && Integer.bitCount(s) == 1, "a power of two")
            val long = maxOf(w, h)
            if (long >= ShotFiles.THUMB_LONG_EDGE) assertTrue(long / s >= ShotFiles.THUMB_LONG_EDGE, "$w x $h at 1/$s is still a full preview")
            assertTrue(long / (s * 2) < ShotFiles.THUMB_LONG_EDGE, "$w x $h: 1/$s is the smallest decode that is enough")
        }
    }
}
