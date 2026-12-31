package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.core.graph.GraphLayout
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.store.NoteEdge
import io.github.namanwtf.engram.ui.common.displayTitle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn

/** One note in the web (#28): [id], its [title], and where it sits after layout ([x] and [y] in the unit square). */
data class GraphNode(val id: String, val title: String, val x: Float, val y: Float)

/** The note web ready to draw (#28): the placed nodes and the directed links between them. No nodes → nothing is linked yet. */
data class GraphView(val nodes: List<GraphNode>, val edges: List<NoteEdge>)

/**
 * The web of notes the person has linked (#28, D453), laid out and ready to draw. Read and laid out only while the graph screen is on,
 * and entirely off the main thread: the note-to-note links, the titles and the force-directed layout all run on [AppController.store]'s
 * IO thread, so the screen only draws. Null until the first read returns, or while Engram is locked; then a [GraphView] whose nodes may
 * be empty (nothing linked yet). Capped so a very tangled memory still draws fast — the most-connected notes are kept, and links to a
 * dropped note fall away with it.
 */
class GraphModel(private val c: AppController, scope: CoroutineScope) {
    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<GraphView?> = c.version
        .mapLatest { c.store { buildGraphView() } }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    private fun MemoryStore.buildGraphView(): GraphView {
        val g = graph.noteGraph(MAX_EDGES)
        if (g.nodes.isEmpty()) return GraphView(emptyList(), emptyList())
        val degree = HashMap<String, Int>()
        for (e in g.edges) { degree[e.from] = (degree[e.from] ?: 0) + 1; degree[e.to] = (degree[e.to] ?: 0) + 1 }
        val kept = g.nodes.sortedByDescending { degree[it] ?: 0 }.take(MAX_NODES).toHashSet()
        val titles = itemsByIds(kept.toList()).associate { it.id to it.displayTitle() }
        val nodeIds = g.nodes.filter { it in kept && it in titles } // the store's order (newest-linked first), only kept notes the lookup returned
        val edges = g.edges.filter { it.from in titles && it.to in titles } // a link to a dropped (capped-out) note falls away
        val pos = GraphLayout.layout(nodeIds, edges.map { it.from to it.to }).nodes.associateBy { it.id }
        val nodes = nodeIds.mapNotNull { id -> pos[id]?.let { p -> GraphNode(id, titles[id].orEmpty(), p.x, p.y) } }
        return GraphView(nodes, edges)
    }

    private companion object {
        /** At most this many notes are laid out and drawn (the most-connected win): the layout is O(n²), and the view stays legible. */
        const val MAX_NODES = 140
        const val MAX_EDGES = 2000
    }
}
