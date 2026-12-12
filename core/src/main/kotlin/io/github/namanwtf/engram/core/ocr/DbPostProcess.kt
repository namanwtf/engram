package io.github.namanwtf.engram.core.ocr

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A text box found by the detector, in the coordinates of the original picture, with the mean probability inside it. */
data class TextBox(val quad: Quad, val score: Float)

/**
 * Turns the DB detector's probability map into boxes, the way PaddleOCR's `DBPostProcess` does, in plain Kotlin:
 * binarise at [threshold]; find 8-connected regions (in place of OpenCV's outer contours); for each region take the minimum-area
 * rectangle of its convex hull; drop it when its short side is under [minSize] or the mean probability inside it is under
 * [boxThreshold]; grow it by `area * unclipRatio / perimeter` on every side (what pyclipper's offset followed by a new minimum-area
 * rectangle gives for a rectangle); drop it if still small; scale it to the original picture.
 */
class DbPostProcess(
    val threshold: Float = 0.3f,
    val boxThreshold: Float = 0.6f,
    val unclipRatio: Double = 1.5,
    val minSize: Int = 3,
    val maxCandidates: Int = 1000,
) {
    fun boxes(prob: FloatArray, mapW: Int, mapH: Int, srcW: Int, srcH: Int): List<TextBox> {
        require(prob.size == mapW * mapH) { "map is ${prob.size}, expected ${mapW}x$mapH" }
        val bitmap = BooleanArray(prob.size) { prob[it] > threshold }
        val out = ArrayList<TextBox>()
        for (region in regions(bitmap, mapW, mapH, maxCandidates)) {
            val hull = Geometry.convexHull(region.xs, region.ys, region.n)
            if (hull.size < 3) continue
            val rect = Geometry.minAreaRect(hull)
            if (rect.shortSide < minSize) continue
            val quad = Geometry.order(rect.corners)
            val score = meanInside(prob, mapW, mapH, quad)
            if (score < boxThreshold) continue
            val d = Geometry.polygonArea(rect.corners) * unclipRatio / Geometry.perimeter(rect.corners)
            val grown = Geometry.grow(rect, d)
            if (grown.shortSide < minSize + 2) continue
            val sx = srcW.toDouble() / mapW; val sy = srcH.toDouble() / mapH
            val scaled = Geometry.order(grown.corners).map { p ->
                Pt((p.x * sx).roundToInt().toDouble().coerceIn(0.0, srcW.toDouble()), (p.y * sy).roundToInt().toDouble().coerceIn(0.0, srcH.toDouble()))
            }
            // PaddleOCR's filter_tag_det_res: boxes that collapse to almost nothing after clipping are dropped
            if (scaled.width <= 3 || scaled.height <= 3) continue
            out.add(TextBox(scaled, score))
        }
        return out
    }

    /** The pixels of one connected region, kept as the two ends of each of its rows (enough for the convex hull). */
    class Region(val xs: IntArray, val ys: IntArray, val n: Int, val pixels: Int)

    companion object {
        /** 8-connected regions of true pixels in scan order, at most [max]. Iterative (no recursion), memory bounded by the map size. */
        fun regions(bitmap: BooleanArray, w: Int, h: Int, max: Int = Int.MAX_VALUE): List<Region> {
            val seen = BooleanArray(bitmap.size)
            val stack = IntArray(bitmap.size)
            val out = ArrayList<Region>()
            // per-row ends of the region being filled; reset after each region, only on the rows it touched
            val rowMin = IntArray(h) { Int.MAX_VALUE }; val rowMax = IntArray(h) { Int.MIN_VALUE }
            for (start in bitmap.indices) {
                if (!bitmap[start] || seen[start]) continue
                if (out.size >= max) break
                var top = 0
                stack[top++] = start; seen[start] = true
                var y0 = h; var y1 = -1; var count = 0
                while (top > 0) {
                    val p = stack[--top]
                    val x = p % w; val y = p / w
                    count++
                    if (y < y0) y0 = y
                    if (y > y1) y1 = y
                    if (x < rowMin[y]) rowMin[y] = x
                    if (x > rowMax[y]) rowMax[y] = x
                    for (dy in -1..1) {
                        val ny = y + dy
                        if (ny < 0 || ny >= h) continue
                        for (dx in -1..1) {
                            if (dx == 0 && dy == 0) continue
                            val nx = x + dx
                            if (nx < 0 || nx >= w) continue
                            val q = ny * w + nx
                            if (bitmap[q] && !seen[q]) { seen[q] = true; stack[top++] = q }
                        }
                    }
                }
                val rows = y1 - y0 + 1
                val xs = IntArray(rows * 2); val ys = IntArray(rows * 2)
                var n = 0
                for (r in y0..y1) {
                    if (rowMin[r] == Int.MAX_VALUE) continue
                    xs[n] = rowMin[r]; ys[n] = r; n++
                    if (rowMax[r] != rowMin[r]) { xs[n] = rowMax[r]; ys[n] = r; n++ }
                    rowMin[r] = Int.MAX_VALUE; rowMax[r] = Int.MIN_VALUE
                }
                out.add(Region(xs, ys, n, count))
            }
            return out
        }

        /** Mean of the map over the pixels whose centres lie in the box (PaddleOCR's `box_score_fast`: mask of the box, mean inside). */
        fun meanInside(prob: FloatArray, w: Int, h: Int, q: Quad): Float {
            val x0 = max(0, floor(q.minX).toInt()); val x1 = min(w - 1, ceil(q.maxX).toInt())
            val y0 = max(0, floor(q.minY).toInt()); val y1 = min(h - 1, ceil(q.maxY).toInt())
            var sum = 0.0; var n = 0
            for (y in y0..y1) for (x in x0..x1) {
                if (q.contains(x.toDouble(), y.toDouble())) { sum += prob[y * w + x]; n++ }
            }
            return if (n == 0) 0f else (sum / n).toFloat()
        }
    }
}
