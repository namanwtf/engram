package io.github.namanwtf.engram.core.ocr

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DbPostProcessTest {
    /** A probability map with [value] inside each rectangle (x0, y0, x1, y1 inclusive) and [background] elsewhere. */
    private fun map(w: Int, h: Int, rects: List<IntArray>, value: Float = 0.9f, background: Float = 0.02f): FloatArray {
        val m = FloatArray(w * h) { background }
        for (r in rects) for (y in r[1]..r[3]) for (x in r[0]..r[2]) m[y * w + x] = value
        return m
    }

    @Test fun twoRectanglesGiveTwoBoxesAroundThem() {
        val w = 128; val h = 64
        val rects = listOf(intArrayOf(10, 8, 59, 19), intArrayOf(20, 36, 99, 51))
        val boxes = DbPostProcess().boxes(map(w, h, rects), w, h, w, h).sortedBy { it.quad.minY }
        assertEquals(2, boxes.size)
        for ((b, r) in boxes.zip(rects)) {
            assertTrue(b.score > 0.85f, "score ${b.score}")
            // the unclipped box covers the region and is a few pixels larger on every side, not more
            assertTrue(b.quad.minX <= r[0] && b.quad.maxX >= r[2] && b.quad.minY <= r[1] && b.quad.maxY >= r[3], "$b does not cover ${r.toList()}")
            val rw = r[2] - r[0]; val rh = r[3] - r[1]
            // d = area * 1.5 / perimeter on each side
            val d = rw * rh * 1.5 / (2.0 * (rw + rh))
            assertEquals(rw + 2 * d, b.quad.width, 1.5)
            assertEquals(rh + 2 * d, b.quad.height, 1.5)
        }
    }

    @Test fun boxesAreScaledToTheOriginalPicture() {
        val w = 64; val h = 32
        val b = DbPostProcess().boxes(map(w, h, listOf(intArrayOf(8, 8, 39, 19))), w, h, 640, 320).single()
        val d = 31 * 11 * 1.5 / (2.0 * (31 + 11)) // the unclip distance in map pixels
        assertEquals((8 - d) * 10, b.quad.minX, 12.0); assertEquals((39 + d) * 10, b.quad.maxX, 12.0)
        assertEquals((8 - d) * 10, b.quad.minY, 12.0); assertEquals((19 + d) * 10, b.quad.maxY, 12.0)
    }

    @Test fun faintSmallAndThinRegionsAreDropped() {
        val w = 100; val h = 60
        val m = map(w, h, listOf(intArrayOf(5, 5, 6, 6), intArrayOf(10, 30, 90, 30))) // a dot and a one-pixel line
        // a region above the binarisation threshold but below the box threshold
        for (y in 40..55) for (x in 20..80) m[y * w + x] = 0.4f
        assertTrue(DbPostProcess().boxes(m, w, h, w, h).isEmpty())
    }

    @Test fun regionsAreEightConnected() {
        val w = 10; val h = 10
        val bm = BooleanArray(w * h)
        bm[1 * w + 1] = true; bm[2 * w + 2] = true; bm[3 * w + 3] = true // a diagonal
        bm[8 * w + 8] = true
        val r = DbPostProcess.regions(bm, w, h)
        assertEquals(2, r.size)
        assertEquals(3, r[0].pixels)
    }

    @Test fun candidatesAreCapped() {
        val w = 100; val h = 10
        val bm = BooleanArray(w * h) { (it % w) % 2 == 0 && it / w == 5 }
        assertEquals(7, DbPostProcess.regions(bm, w, h, max = 7).size)
    }

    @Test fun aTiltedLineGivesATiltedBox() {
        val w = 200; val h = 120
        val m = FloatArray(w * h) { 0.01f }
        // a band 12 px thick rising 1 px every 4 px
        for (x in 20..180) { val y0 = 80 - (x - 20) / 4; for (y in y0 until y0 + 12) m[y * w + x] = 0.95f }
        val b = DbPostProcess().boxes(m, w, h, w, h).single()
        val q = b.quad
        assertTrue(q.tr.y < q.tl.y - 20, "the right end is higher: $q")
        assertTrue(q.height < 40, "the box follows the band instead of its axis-aligned bounds: $q")
    }
}
