package io.github.namanwtf.engram.core.ocr

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PreprocessTest {
    @Test fun detectorSizeIsAMultipleOf32WithinTheLimits() {
        // a phone screenshot: long side capped at 2000, then rounded to 32
        val (w, h) = DetPreprocess.targetSize(1080, 2400)
        assertEquals(0, w % 32); assertEquals(0, h % 32)
        assertTrue(h <= 2016 && h >= 1952, "$h")
        assertEquals(1080.0 / 2400, w.toDouble() / h, 0.02)
        // a small picture is enlarged until its short side is 736
        val (w2, h2) = DetPreprocess.targetSize(200, 100)
        assertEquals(736, h2); assertEquals(1472, w2)
        // never below 32
        assertEquals(32 to 32, DetPreprocess.targetSize(1, 1, minSide = 1))
    }

    @Test fun detectorTensorIsBgrWithImageNetNormalisation() {
        val img = RgbImage(32, 32, IntArray(32 * 32) { 0xFF336699.toInt() }) // r=0x33, g=0x66, b=0x99
        val t = DetPreprocess.tensor(img, minSide = 32, maxSide = 32)
        assertEquals(32, t.width); assertEquals(32, t.height)
        val plane = 32 * 32
        assertEquals((0x99 / 255f - 0.485f) / 0.229f, t.data[0], 1e-4f) // channel 0 is blue
        assertEquals((0x66 / 255f - 0.456f) / 0.224f, t.data[plane], 1e-4f)
        assertEquals((0x33 / 255f - 0.406f) / 0.225f, t.data[2 * plane], 1e-4f)
        assertEquals(listOf(1L, 3L, 32L, 32L), t.shape.toList())
    }

    @Test fun recognizerInputIsHeight48WidthByRatioPadded() {
        assertEquals(480 to 480, RecPreprocess.width(300, 30))
        assertEquals(96 to 320, RecPreprocess.width(40, 20)) // short line: scaled to 96, padded to 320
        assertEquals(2400 to 2400, RecPreprocess.width(10_000, 10)) // capped
        val crop = RgbImage(40, 20, IntArray(800) { 0xFFFFFFFF.toInt() })
        val t = RecPreprocess.tensor(crop)
        assertEquals(48, t.height); assertEquals(320, t.width)
        assertEquals(1f, t.data[0], 1e-6f) // white inside
        assertEquals(0f, t.data[47 * 320 + 319], 1e-6f) // padding
    }

    @Test fun resizeKeepsAFlatColourAndAveragesEdges() {
        val img = RgbImage(4, 1, intArrayOf(0xFF000000.toInt(), 0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt()))
        val r = img.resize(2, 1)
        assertEquals(0xFF000000.toInt(), r.argb[0]); assertEquals(0xFFFFFFFF.toInt(), r.argb[1])
        val flat = RgbImage.of(7, 5, 0xFF123456.toInt()).resize(13, 3)
        assertTrue(flat.argb.all { it == 0xFF123456.toInt() })
    }

    @Test fun axisAlignedCropIsTheSubPicture() {
        val w = 20; val h = 10
        val img = RgbImage(w, h, IntArray(w * h) { i -> 0xFF000000.toInt() or ((i % w) shl 16) or ((i / w) shl 8) })
        val c = PerspectiveCrop.crop(img, Quad(Pt(5.0, 2.0), Pt(15.0, 2.0), Pt(15.0, 6.0), Pt(5.0, 6.0)))
        assertEquals(10, c.width); assertEquals(4, c.height)
        for (y in 0 until 4) for (x in 0 until 10) {
            val p = c.pixel(x, y)
            assertEquals(5 + x, (p shr 16) and 0xff); assertEquals(2 + y, (p shr 8) and 0xff)
        }
    }

    @Test fun tallCropIsTurnedToReadLeftToRight() {
        val img = RgbImage.of(50, 50)
        val c = PerspectiveCrop.crop(img, Quad(Pt(10.0, 0.0), Pt(20.0, 0.0), Pt(20.0, 40.0), Pt(10.0, 40.0)))
        assertEquals(40, c.width); assertEquals(10, c.height)
    }

    @Test fun rotateMovesTheTopRightCornerToTheTopLeft() {
        val img = RgbImage(2, 1, intArrayOf(1, 2))
        val r = img.rotate90ccw()
        assertEquals(1, r.width); assertEquals(2, r.height)
        assertEquals(listOf(2, 1), r.argb.toList())
    }
}
