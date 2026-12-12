package io.github.namanwtf.engram.core.ocr

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

data class Pt(val x: Double, val y: Double)

/**
 * A four-cornered box in image coordinates, corners in the order top-left, top-right, bottom-right, bottom-left (the order PaddleOCR's
 * `get_mini_boxes` produces). It is a rotated rectangle when it comes from [Geometry.minAreaRect].
 */
data class Quad(val tl: Pt, val tr: Pt, val br: Pt, val bl: Pt) {
    val points: List<Pt> get() = listOf(tl, tr, br, bl)
    val minX get() = points.minOf { it.x }
    val maxX get() = points.maxOf { it.x }
    val minY get() = points.minOf { it.y }
    val maxY get() = points.maxOf { it.y }
    val centerY get() = (tl.y + tr.y + br.y + bl.y) / 4
    val height get() = max(dist(tl, bl), dist(tr, br))
    val width get() = max(dist(tl, tr), dist(bl, br))

    fun map(f: (Pt) -> Pt) = Quad(f(tl), f(tr), f(br), f(bl))

    /** The same box moved down by [dy]. */
    fun shifted(dy: Double) = if (dy == 0.0) this else map { Pt(it.x, it.y + dy) }

    /** True when ([x], [y]) is inside the (convex) box or within [tolerance] of its edge. */
    fun contains(x: Double, y: Double, tolerance: Double = 0.5): Boolean {
        val pts = points
        // the sign of the cross products tells inside from outside for a convex polygon; tolerance is measured as a distance
        var sign = 0
        for (i in 0 until 4) {
            val a = pts[i]; val b = pts[(i + 1) % 4]
            val len = dist(a, b)
            if (len < 1e-9) continue
            val cross = ((b.x - a.x) * (y - a.y) - (b.y - a.y) * (x - a.x)) / len
            if (abs(cross) <= tolerance) continue
            val s = if (cross > 0) 1 else -1
            if (sign == 0) sign = s else if (s != sign) return false
        }
        return true
    }

    companion object {
        fun dist(a: Pt, b: Pt) = hypot(a.x - b.x, a.y - b.y)
    }
}

/** A rectangle at any angle: its centre, side lengths and corners. [width] runs along the first edge of [corners]. */
data class RotatedRect(val center: Pt, val width: Double, val height: Double, val corners: List<Pt>) {
    val shortSide get() = min(width, height)
}

object Geometry {
    /** Convex hull of integer points (Andrew's monotone chain), counter-clockwise in a y-down image, no repeated end point. */
    fun convexHull(xs: IntArray, ys: IntArray, n: Int = xs.size): List<Pt> {
        if (n == 0) return emptyList()
        val idx = (0 until n).sortedWith(compareBy<Int>({ xs[it] }, { ys[it] }))
        val pts = ArrayList<Pt>(n)
        var lastX = Int.MIN_VALUE; var lastY = Int.MIN_VALUE
        for (i in idx) { if (xs[i] != lastX || ys[i] != lastY) { pts.add(Pt(xs[i].toDouble(), ys[i].toDouble())); lastX = xs[i]; lastY = ys[i] } }
        if (pts.size <= 2) return pts
        fun cross(o: Pt, a: Pt, b: Pt) = (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x)
        val hull = ArrayList<Pt>(pts.size * 2)
        for (p in pts) { while (hull.size >= 2 && cross(hull[hull.size - 2], hull[hull.size - 1], p) <= 0) hull.removeAt(hull.size - 1); hull.add(p) }
        val lower = hull.size + 1
        for (i in pts.size - 2 downTo 0) {
            val p = pts[i]
            while (hull.size >= lower && cross(hull[hull.size - 2], hull[hull.size - 1], p) <= 0) hull.removeAt(hull.size - 1)
            hull.add(p)
        }
        hull.removeAt(hull.size - 1)
        return hull
    }

    /**
     * The smallest-area rectangle around a convex hull (rotating calipers: the best rectangle has one side on a hull edge). A hull of one
     * or two points gives a rectangle of zero height, which callers drop as too small.
     */
    fun minAreaRect(hull: List<Pt>): RotatedRect {
        require(hull.isNotEmpty())
        if (hull.size == 1) return RotatedRect(hull[0], 0.0, 0.0, List(4) { hull[0] })
        var best: RotatedRect? = null
        var bestArea = Double.MAX_VALUE
        for (i in hull.indices) {
            val a = hull[i]; val b = hull[(i + 1) % hull.size]
            val len = Quad.dist(a, b)
            if (len < 1e-12) continue
            val ux = (b.x - a.x) / len; val uy = (b.y - a.y) / len
            val vx = -uy; val vy = ux
            var minU = Double.MAX_VALUE; var maxU = -Double.MAX_VALUE; var minV = Double.MAX_VALUE; var maxV = -Double.MAX_VALUE
            for (p in hull) {
                val u = p.x * ux + p.y * uy; val v = p.x * vx + p.y * vy
                if (u < minU) minU = u; if (u > maxU) maxU = u; if (v < minV) minV = v; if (v > maxV) maxV = v
            }
            val area = (maxU - minU) * (maxV - minV)
            if (area < bestArea - 1e-9) {
                bestArea = area
                fun at(u: Double, v: Double) = Pt(u * ux + v * vx, u * uy + v * vy)
                val corners = listOf(at(minU, minV), at(maxU, minV), at(maxU, maxV), at(minU, maxV))
                val cu = (minU + maxU) / 2; val cv = (minV + maxV) / 2
                best = RotatedRect(at(cu, cv), maxU - minU, maxV - minV, corners)
            }
        }
        return best ?: RotatedRect(hull[0], 0.0, 0.0, List(4) { hull[0] })
    }

    /** A rectangle grown by [d] on every side (same centre and angle). */
    fun grow(r: RotatedRect, d: Double): RotatedRect {
        if (r.corners.size != 4) return r
        val c = r.center
        val e1x = r.corners[1].x - r.corners[0].x; val e1y = r.corners[1].y - r.corners[0].y
        val l1 = hypot(e1x, e1y)
        val (ux, uy) = if (l1 > 1e-12) e1x / l1 to e1y / l1 else 1.0 to 0.0
        val vx = -uy; val vy = ux
        val hw = r.width / 2 + d; val hh = r.height / 2 + d
        fun at(su: Double, sv: Double) = Pt(c.x + su * ux * hw + sv * vx * hh, c.y + su * uy * hw + sv * vy * hh)
        return RotatedRect(c, r.width + 2 * d, r.height + 2 * d, listOf(at(-1.0, -1.0), at(1.0, -1.0), at(1.0, 1.0), at(-1.0, 1.0)))
    }

    /** PaddleOCR's corner order: of the two leftmost corners the upper is top-left, of the two rightmost the upper is top-right. */
    fun order(corners: List<Pt>): Quad {
        require(corners.size == 4)
        val p = corners.sortedWith(compareBy<Pt>({ it.x }, { it.y }))
        val (tl, bl) = if (p[1].y > p[0].y) p[0] to p[1] else p[1] to p[0]
        val (tr, br) = if (p[3].y > p[2].y) p[2] to p[3] else p[3] to p[2]
        return Quad(tl, tr, br, bl)
    }

    /**
     * The projective transform (3x3, row-major, last entry 1) that maps each of [from] onto the matching point of [to]. Four point pairs,
     * no three collinear. Solved as the usual 8x8 linear system with partial pivoting.
     */
    fun homography(from: List<Pt>, to: List<Pt>): DoubleArray {
        require(from.size == 4 && to.size == 4)
        val a = Array(8) { DoubleArray(9) }
        for (i in 0 until 4) {
            val (x, y) = from[i]; val (u, v) = to[i]
            a[2 * i] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -x * u, -y * u, u)
            a[2 * i + 1] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -x * v, -y * v, v)
        }
        for (col in 0 until 8) {
            var pivot = col
            for (r in col + 1 until 8) if (abs(a[r][col]) > abs(a[pivot][col])) pivot = r
            require(abs(a[pivot][col]) > 1e-12) { "degenerate quadrilateral" }
            val t = a[col]; a[col] = a[pivot]; a[pivot] = t
            for (r in 0 until 8) {
                if (r == col) continue
                val f = a[r][col] / a[col][col]
                if (f == 0.0) continue
                for (k in col until 9) a[r][k] -= f * a[col][k]
            }
        }
        return DoubleArray(9) { if (it == 8) 1.0 else a[it][8] / a[it][it] }
    }

    fun apply(h: DoubleArray, x: Double, y: Double): Pt {
        val w = h[6] * x + h[7] * y + h[8]
        return Pt((h[0] * x + h[1] * y + h[2]) / w, (h[3] * x + h[4] * y + h[5]) / w)
    }

    fun polygonArea(p: List<Pt>): Double {
        var s = 0.0
        for (i in p.indices) { val a = p[i]; val b = p[(i + 1) % p.size]; s += a.x * b.y - b.x * a.y }
        return abs(s) / 2
    }

    fun perimeter(p: List<Pt>): Double { var s = 0.0; for (i in p.indices) s += Quad.dist(p[i], p[(i + 1) % p.size]); return s }
}
