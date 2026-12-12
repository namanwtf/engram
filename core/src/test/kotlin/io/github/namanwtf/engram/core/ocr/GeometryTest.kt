package io.github.namanwtf.engram.core.ocr

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class GeometryTest {
    private fun near(a: Double, b: Double, eps: Double = 1e-6) = assertTrue(abs(a - b) <= eps, "$a != $b")

    @Test fun hullOfAFilledRectangleIsItsFourCorners() {
        val xs = ArrayList<Int>(); val ys = ArrayList<Int>()
        for (y in 2..6) for (x in 3..9) { xs += x; ys += y }
        val hull = Geometry.convexHull(xs.toIntArray(), ys.toIntArray())
        assertEquals(setOf(Pt(3.0, 2.0), Pt(9.0, 2.0), Pt(9.0, 6.0), Pt(3.0, 6.0)), hull.toSet())
    }

    @Test fun minAreaRectOfARotatedRectangleFindsItsAngleAndSides() {
        // a 40 x 10 rectangle turned by 30 degrees, sampled as integer points
        val a = PI / 6
        val xs = ArrayList<Int>(); val ys = ArrayList<Int>()
        for (u in 0..400) for (v in 0..100) {
            val x = 100 + (u / 10.0) * cos(a) - (v / 10.0) * sin(a)
            val y = 100 + (u / 10.0) * sin(a) + (v / 10.0) * cos(a)
            xs += (x * 4).roundToInt(); ys += (y * 4).roundToInt() // 4x finer grid keeps the rounding small
        }
        val r = Geometry.minAreaRect(Geometry.convexHull(xs.toIntArray(), ys.toIntArray()))
        val long = maxOf(r.width, r.height) / 4; val short = minOf(r.width, r.height) / 4
        near(long, 40.0, 0.5); near(short, 10.0, 0.5)
        // the axis-aligned box of that shape would be far bigger
        assertTrue(r.width * r.height < 0.5 * (xs.max() - xs.min()).toDouble() * (ys.max() - ys.min()))
    }

    @Test fun growAddsTheDistanceOnEverySide() {
        val r = Geometry.minAreaRect(listOf(Pt(0.0, 0.0), Pt(20.0, 0.0), Pt(20.0, 10.0), Pt(0.0, 10.0)))
        val g = Geometry.grow(r, 3.0)
        near(g.width, 26.0); near(g.height, 16.0)
        val q = Geometry.order(g.corners)
        near(q.tl.x, -3.0); near(q.tl.y, -3.0); near(q.br.x, 23.0); near(q.br.y, 13.0)
    }

    @Test fun orderPutsTopLeftFirstClockwise() {
        val q = Geometry.order(listOf(Pt(10.0, 5.0), Pt(0.0, 5.0), Pt(0.0, 0.0), Pt(10.0, 0.0)))
        assertEquals(Quad(Pt(0.0, 0.0), Pt(10.0, 0.0), Pt(10.0, 5.0), Pt(0.0, 5.0)), q)
    }

    @Test fun homographyMapsTheFourCornersAndTheCentreOfAParallelogram() {
        val src = listOf(Pt(0.0, 0.0), Pt(100.0, 0.0), Pt(100.0, 20.0), Pt(0.0, 20.0))
        val dst = listOf(Pt(10.0, 30.0), Pt(110.0, 40.0), Pt(108.0, 60.0), Pt(8.0, 50.0))
        val h = Geometry.homography(src, dst)
        for (i in 0 until 4) { val p = Geometry.apply(h, src[i].x, src[i].y); near(p.x, dst[i].x, 1e-6); near(p.y, dst[i].y, 1e-6) }
        val c = Geometry.apply(h, 50.0, 10.0)
        near(c.x, 59.0, 1e-6); near(c.y, 45.0, 1e-6)
    }

    @Test fun degenerateQuadIsRefused() {
        assertFailsWith<IllegalArgumentException> {
            Geometry.homography(List(4) { Pt(0.0, 0.0) }, listOf(Pt(0.0, 0.0), Pt(1.0, 0.0), Pt(1.0, 1.0), Pt(0.0, 1.0)))
        }
    }

    @Test fun quadContainsWithTolerance() {
        val q = Quad(Pt(0.0, 0.0), Pt(10.0, 0.0), Pt(10.0, 4.0), Pt(0.0, 4.0))
        assertTrue(q.contains(5.0, 2.0)); assertTrue(q.contains(10.0, 4.0)); assertTrue(!q.contains(12.0, 2.0)); assertTrue(!q.contains(5.0, -1.0))
    }
}
