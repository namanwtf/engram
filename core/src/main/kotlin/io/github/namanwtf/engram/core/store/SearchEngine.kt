package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.search.FtsQuery
import kotlin.math.pow

data class SearchFilter(
    val kinds: Set<ItemKind>? = null,
    val since: Long? = null,
    /** Items above this sensitivity are never returned (apps get what they were approved for). */
    val maxSensitivity: Sensitivity = Sensitivity.SENSITIVE,
)

data class SearchHit(val item: Item, val score: Double, val snippet: String, val reasons: List<String>)

/**
 * Full text (FTS5, BM25) + vectors + the graph, fused by reciprocal rank, then a recency nudge.
 * Each hit says why it matched, so results can be trusted and debugged.
 */
class SearchEngine(private val store: MemoryStore) {
    private val k = 60.0

    companion object {
        /** At most this many candidates per list are ranked; a query returns at most that many results over all pages. */
        const val POOL = 500
    }

    fun search(query: String, limit: Int = 20, offset: Int = 0, filter: SearchFilter = SearchFilter()): List<SearchHit> = synchronized(store.lock) {
        val q = query.trim()
        if (q.isEmpty()) {
            return store.items(limit + offset, null, null, filter.maxSensitivity)
                .filter { passes(it, filter) }.drop(offset).take(limit)
                .map { SearchHit(it, 0.0, snippetOf(it.text), listOf("recent")) }
        }
        val pool = POOL // the same candidates for every page, so paging with an offset neither skips nor repeats
        val fts = ftsRanked(q, pool)
        val vec = if (store.vectors.size > 0) store.vectors.topK(store.embedder.embed(q), pool).map { it.first } else emptyList()
        val entityIds = store.graph.matchQuery(q)
        val graph = entityIds.flatMap { store.graph.itemsOf(it, 30) }.distinct()
        val fused = HashMap<String, Double>()
        val reasons = HashMap<String, MutableList<String>>()
        fun add(list: List<String>, why: String, weight: Double) {
            list.forEachIndexed { rank, id ->
                fused[id] = (fused[id] ?: 0.0) + weight / (k + rank + 1)
                reasons.getOrPut(id) { ArrayList() }.let { if (why !in it) it.add(why) }
            }
        }
        add(fts.map { it.first }, "words match", 1.0)
        add(vec, "similar wording", 0.8)
        add(graph, "mentions " + entityIds.mapNotNull { store.graph.entity(it)?.name }.firstOrNull().orEmpty(), 0.6)
        if (fused.isEmpty()) return emptyList()
        val snippets = fts.toMap().mapValues { it.value }
        val items = store.itemsByIds(fused.keys.toList()).filter { it.state != "archived" && passes(it, filter) }
        val now = store.now()
        return items.map { item ->
            val ageDays = ((now - item.createdAt).coerceAtLeast(0)) / 86_400_000.0
            val recency = 1.0 + 0.25 * 0.5.pow(ageDays / 30.0)
            val why = reasons[item.id].orEmpty().toMutableList().also { if (ageDays < 3) it.add("recent") }
            SearchHit(item, (fused[item.id] ?: 0.0) * recency, snippets[item.id]?.takeIf { it.isNotBlank() } ?: snippetOf(item.text), why)
        }.sortedByDescending { it.score }.drop(offset).take(limit)
    }

    private fun passes(i: Item, f: SearchFilter): Boolean =
        i.sensitivity.ordinal <= f.maxSensitivity.ordinal && (f.kinds == null || i.kind in f.kinds) && (f.since == null || i.createdAt >= f.since)

    /** (item id, snippet) best first. */
    private fun ftsRanked(query: String, limit: Int): List<Pair<String, String>> {
        val match = FtsQuery.build(query) ?: return emptyList()
        return try {
            store.db.query(
                "SELECT i.id, snippet(items_fts, 1, '[', ']', '…', 14) FROM items_fts JOIN items i ON i.rid = items_fts.rowid " +
                    "WHERE items_fts MATCH ? ORDER BY bm25(items_fts, 3.0, 1.0, 0.6) LIMIT ?",
                listOf(match, limit),
            ) { it.getString(0) to it.getString(1) }
        } catch (e: Exception) { emptyList() } // a malformed MATCH expression must not break search
    }

    private fun snippetOf(text: String): String = text.replace('\n', ' ').trim().let { if (it.length > 140) it.take(140) + "…" else it }
}
