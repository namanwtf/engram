package io.github.namanwtf.engram.core.graph

import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** A node's place after layout: [x] and [y] are in the unit square [0,1], ready to scale onto any canvas. */
data class NodePos(val id: String, val x: Float, val y: Float)

/** The laid-out web (#28): each node's place, in the same order as the ids given to [GraphLayout.layout]. */
data class GraphPositions(val nodes: List<NodePos>)

/**
 * A small, deterministic force-directed layout (Fruchterman–Reingold) for the note web (#28). Pure math with no Android, so it is unit
 * tested and runs off the main thread. It is deterministic: the same nodes and edges always give the same places (each node starts from
 * a stable hash of its id, never a clock or random), so the web does not jump around between opens. Edges are undirected springs here —
 * direction is only drawn, not laid out. It is O(n²) per step, so the caller caps how many nodes it asks to lay out.
 */
object GraphLayout {

    /**
     * Places [nodeIds] in the unit square, pulling linked notes together and pushing the rest apart over [steps] cooling steps. Edges
     * naming an id not in [nodeIds], or a self-loop, are ignored. Returns a place for every id (0 → empty, 1 → the centre), each finite
     * and within [0,1].
     */
    fun layout(nodeIds: List<String>, edges: List<Pair<String, String>>, steps: Int = 300): GraphPositions {
        val n = nodeIds.size
        if (n == 0) return GraphPositions(emptyList())
        if (n == 1) return GraphPositions(listOf(NodePos(nodeIds[0], 0.5f, 0.5f)))

        val index = HashMap<String, Int>(n * 2)
        nodeIds.forEachIndexed { i, id -> index[id] = i }
        val adj = edges.mapNotNull { (f, t) -> val a = index[f]; val b = index[t]; if (a != null && b != null && a != b) a to b else null }

        // Deterministic start: each node on a ring whose angle and radius come from a stable hash of its id. Linked ones still pull
        // together, but two opens of the same web start identically, so nothing jitters.
        val x = DoubleArray(n); val y = DoubleArray(n)
        for (i in 0 until n) {
            val h = stableHash(nodeIds[i])
            val angle = (h and 0xffffL).toDouble() / 0xffffL * TWO_PI
            val radius = 0.15 + ((h ushr 16) and 0xffffL).toDouble() / 0xffffL * 0.35
            x[i] = 0.5 + radius * cos(angle)
            y[i] = 0.5 + radius * sin(angle)
        }

        val k = sqrt(1.0 / n) // the distance the forces settle toward
        var temp = 0.10 // the most a node may move in one step; cools each step so the web settles
        val dx = DoubleArray(n); val dy = DoubleArray(n)
        repeat(steps) {
            dx.fill(0.0); dy.fill(0.0)
            // repulsion between every pair
            for (i in 0 until n) for (j in i + 1 until n) {
                var ex = x[i] - x[j]; var ey = y[i] - y[j]
                var dist = sqrt(ex * ex + ey * ey)
                if (dist < EPS) { ex = EPS; ey = 0.0; dist = EPS } // coincident: shove apart along one axis, deterministically
                val force = k * k / dist
                val ux = ex / dist * force; val uy = ey / dist * force
                dx[i] += ux; dy[i] += uy; dx[j] -= ux; dy[j] -= uy
            }
            // attraction along each edge
            for ((a, b) in adj) {
                var ex = x[a] - x[b]; var ey = y[a] - y[b]
                var dist = sqrt(ex * ex + ey * ey)
                if (dist < EPS) dist = EPS
                val force = dist * dist / k
                val ux = ex / dist * force; val uy = ey / dist * force
                dx[a] -= ux; dy[a] -= uy; dx[b] += ux; dy[b] += uy
            }
            // move each node, but no further than the current temperature
            for (i in 0 until n) {
                val len = sqrt(dx[i] * dx[i] + dy[i] * dy[i])
                if (len > EPS) { x[i] += dx[i] / len * min(len, temp); y[i] += dy[i] / len * min(len, temp) }
            }
            temp *= COOL
        }
        return GraphPositions(normalise(nodeIds, x, y))
    }

    /** Fit the settled places into [MARGIN, 1-MARGIN] on each axis (a flat line in one axis is centred on that axis). */
    private fun normalise(ids: List<String>, x: DoubleArray, y: DoubleArray): List<NodePos> {
        val n = ids.size
        val minX = x.min(); val maxX = x.max(); val minY = y.min(); val maxY = y.max()
        val spanX = maxX - minX; val spanY = maxY - minY
        val scale = 1.0 - 2 * MARGIN
        return (0 until n).map { i ->
            val nx = if (spanX > EPS) MARGIN + (x[i] - minX) / spanX * scale else 0.5
            val ny = if (spanY > EPS) MARGIN + (y[i] - minY) / spanY * scale else 0.5
            NodePos(ids[i], nx.toFloat(), ny.toFloat())
        }
    }

    /** A stable, positive hash of an id (not [String.hashCode], which is not guaranteed across runtimes): the FNV-ish start place. */
    private fun stableHash(s: String): Long {
        var h = 1125899906842597L
        for (c in s) h = 31 * h + c.code
        return h and 0x7fffffffffffffffL
    }

    private const val TWO_PI = 2.0 * Math.PI
    private const val EPS = 1e-6
    private const val COOL = 0.985
    private const val MARGIN = 0.06
}
