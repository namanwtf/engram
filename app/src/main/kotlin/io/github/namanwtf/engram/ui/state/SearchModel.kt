package io.github.namanwtf.engram.ui.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.store.SearchFilter
import io.github.namanwtf.engram.core.store.SearchHit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class SearchRange(val days: Int?) { ANY(null), WEEK(7), MONTH(30), YEAR(365) }

/** What a result list was made for: the trimmed words and the filters. A list is "settled" for the box when the keys are equal. */
data class SearchKey(val query: String, val kinds: Set<ItemKind>, val range: SearchRange)

enum class SearchPhase {
    /** Nothing asked (empty box). */
    IDLE,
    /** The first page for [SearchState.key] is on its way (older hits may still be shown). */
    LOADING,
    DONE,
    /** Reading failed, but not because Engram is locked. */
    FAILED,
    /** Engram locked while searching. */
    LOCKED,
}

data class SearchState(
    val key: SearchKey? = null,
    val phase: SearchPhase = SearchPhase.IDLE,
    val hits: List<SearchHit> = emptyList(),
    /** The last page was full, so there may be more. */
    val canLoadMore: Boolean = false,
    val loadingMore: Boolean = false,
)

class SearchModel(private val c: AppController, private val scope: CoroutineScope) {
    /** The text in the box. Compose state, so the field never lags behind the keyboard. */
    var query by mutableStateOf("")
    val kinds = MutableStateFlow<Set<ItemKind>>(emptySet())
    val range = MutableStateFlow(SearchRange.ANY)

    private val _state = MutableStateFlow(SearchState())
    val state: StateFlow<SearchState> = _state

    /** What the box and the filters say right now (not yet debounced). */
    fun currentKey() = SearchKey(query.trim(), kinds.value, range.value)

    init {
        scope.launch {
            @OptIn(FlowPreview::class)
            combine(snapshotFlow { query.trim() }.debounce(DEBOUNCE_MS), kinds, range, c.version) { q, k, r, _ -> SearchKey(q, k, r) }
                .collectLatest { run(it) }
        }
    }

    private fun filterOf(key: SearchKey): SearchFilter {
        val since = key.range.days?.let { System.currentTimeMillis() - it * 86_400_000L }
        return SearchFilter(kinds = key.kinds.ifEmpty { null }, since = since)
    }

    /** First page for [key]. When only the memory changed (a new capture) and the words are the same, the pages already loaded are read again, not dropped. */
    private suspend fun run(key: SearchKey) {
        if (key.query.isEmpty()) { _state.value = SearchState(); return }
        val before = _state.value
        val same = before.key == key
        val n = if (same) maxOf(PAGE, before.hits.size) else PAGE
        _state.update { it.copy(phase = SearchPhase.LOADING, loadingMore = false) }
        val filter = filterOf(key)
        _state.value = when (val r = c.attempt { search.search(key.query, n, 0, filter) }) {
            is Outcome.Ok -> SearchState(key, SearchPhase.DONE, r.value, canLoadMore = r.value.size >= n)
            is Outcome.Failed -> SearchState(key, SearchPhase.FAILED)
            Outcome.Locked -> SearchState(key, SearchPhase.LOCKED)
        }
    }

    /** The next page, after the hits already shown (the engine's offset). */
    fun loadMore() {
        val s = _state.value
        val key = s.key ?: return
        if (s.phase != SearchPhase.DONE || !s.canLoadMore || s.loadingMore) return
        _state.update { it.copy(loadingMore = true) }
        scope.launch {
            val filter = filterOf(key)
            val r = c.attempt { search.search(key.query, PAGE, s.hits.size, filter) }
            _state.update { now ->
                if (now.key != key) return@update now // the words or filters changed meanwhile: that list is already being replaced
                when (r) {
                    is Outcome.Ok -> {
                        val seen = now.hits.mapTo(HashSet()) { it.item.id }
                        now.copy(hits = now.hits + r.value.filter { it.item.id !in seen }, canLoadMore = r.value.size >= PAGE, loadingMore = false)
                    }
                    is Outcome.Failed -> now.copy(loadingMore = false)
                    Outcome.Locked -> now.copy(phase = SearchPhase.LOCKED, loadingMore = false)
                }
            }
            if (r is Outcome.Failed) c.message(R.string.msg_search_more_failed)
        }
    }

    fun retry() { c.changed() }

    fun toggleKind(kind: ItemKind) { kinds.value = kinds.value.let { if (kind in it) it - kind else it + kind } }

    private companion object {
        const val PAGE = 40
        const val DEBOUNCE_MS = 220L
    }
}
