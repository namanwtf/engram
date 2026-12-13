package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.LocalOnly
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.search.FtsQuery
import kotlin.math.pow

data class SearchFilter(
    val kinds: Set<ItemKind>? = null,
    val since: Long? = null,
    /** Only items of these sensitivities are returned (apps get exactly the classes they were approved for). */
    val allowed: Set<Sensitivity> = Sensitivity.entries.toSet(),
    /** Leaves out calls and stays, which never leave the phone ([LocalOnly], D142): set for every other app. */
    val shareableOnly: Boolean = false,
) {
    companion object {
        /** Everything up to and including [max]: for the app's own screens. */
        fun upTo(max: Sensitivity, kinds: Set<ItemKind>? = null, since: Long? = null) =
            SearchFilter(kinds, since, Sensitivity.entries.filterTo(LinkedHashSet()) { it.ordinal <= max.ordinal })
    }
}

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
        // a page past the pool is empty; a page that starts inside it ends at most at its end (so limit + offset cannot grow without bound)
        if (limit <= 0 || offset < 0 || offset >= POOL || filter.allowed.isEmpty()) return emptyList()
        val take = minOf(limit, POOL - offset)
        val q = query.trim()
        if (q.isEmpty()) {
            // newest first, filtered and paged in SQL: nothing but the page is read
            return store.itemsPage(take, offset, filter.kinds, filter.since, filter.allowed, filter.shareableOnly)
                .map { SearchHit(it, 0.0, snippetOf(body(it)), listOf("recent")) }
        }
        val pool = POOL // the same candidates for every page, so paging with an offset neither skips nor repeats
        val fts = ftsRanked(q, pool, filter.shareableOnly)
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
        // candidates are read without their people and files; only the page that is returned gets those
        val items = store.itemsByIdsLight(fused.keys.toList()).filter { it.state != "archived" && passes(it, filter) }
        val now = store.now()
        val ranked = items.map { item ->
            val ageDays = ((now - item.createdAt).coerceAtLeast(0)) / 86_400_000.0
            val recency = 1.0 + 0.25 * 0.5.pow(ageDays / 30.0)
            val why = reasons[item.id].orEmpty().toMutableList().also { if (ageDays < 3) it.add("recent") }
            SearchHit(item, (fused[item.id] ?: 0.0) * recency, snippets[item.id].orEmpty(), why)
        }.sortedByDescending { it.score }.drop(offset).take(take)
        // the page gets its people, files and text read from pictures; the snippet falls back to those when FTS gave none
        return ranked.map { h -> store.withExtras(h.item).let { full -> h.copy(item = full, snippet = h.snippet.ifBlank { snippetOf(body(full)) }) } }
    }

    private fun passes(i: Item, f: SearchFilter): Boolean =
        i.sensitivity in f.allowed && (f.kinds == null || i.kind in f.kinds) && (f.since == null || i.createdAt >= f.since) &&
            (!f.shareableOnly || !LocalOnly.isLocalOnly(i))

    /** (item id, snippet) best first. */
    private fun ftsRanked(query: String, limit: Int, shareableOnly: Boolean = false): List<Pair<String, String>> {
        val match = FtsQuery.build(query) ?: return emptyList()
        // for another app the local-only rows (calls, stays) are left out here, so they cannot fill the pool ahead of what it may see
        // (the FTS table has no kind or source column: those of LocalOnly.SQL_SHAREABLE are the item's)
        val shareable = if (shareableOnly) " AND ${LocalOnly.SQL_SHAREABLE}" else ""
        return try {
            store.db.query(
                "SELECT i.id, snippet(items_fts, 1, '[', ']', '…', 14) FROM items_fts JOIN items i ON i.rid = items_fts.rowid " +
                    "WHERE items_fts MATCH ?$shareable ORDER BY bm25(items_fts, 3.0, 1.0, 0.6) LIMIT ?",
                listOf(match, limit),
            ) { it.getString(0) to it.getString(1) }
        } catch (e: Exception) { emptyList() } // a malformed MATCH expression must not break search
    }

    /** The item's text, or the text read from its pictures when it has none of its own. */
    private fun body(i: Item): String = i.text.ifBlank { i.recognized.joinToString("\n") { it.text } }

    private fun snippetOf(text: String): String = text.replace('\n', ' ').trim().let { if (it.length > 140) it.take(140) + "…" else it }
}
