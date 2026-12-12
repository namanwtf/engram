package io.github.namanwtf.engram.ui.state

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.store.SearchFilter
import io.github.namanwtf.engram.core.store.SearchHit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn

enum class SearchRange(val days: Int?) { ANY(null), WEEK(7), MONTH(30), YEAR(365) }

data class SearchState(val searching: Boolean = false, val hits: List<SearchHit> = emptyList(), val query: String = "")

class SearchModel(private val c: AppController, scope: CoroutineScope) {
    /** The text in the box. Compose state, so the field never lags behind the keyboard. */
    var query by mutableStateOf("")
    val kinds = MutableStateFlow<Set<ItemKind>>(emptySet())
    val range = MutableStateFlow(SearchRange.ANY)

    @OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
    val state: StateFlow<SearchState> = combine(snapshotFlow { query }.debounce(220), kinds, range, c.version) { q, k, r, _ -> Triple(q.trim(), k, r) }
        .mapLatest { (q, k, r) ->
            if (q.isEmpty()) return@mapLatest SearchState()
            val since = r.days?.let { System.currentTimeMillis() - it * 86_400_000L }
            val hits = c.store { search.search(q, limit = 40, filter = SearchFilter(kinds = k.ifEmpty { null }, since = since)) }
            SearchState(searching = false, hits = hits.orEmpty(), query = q)
        }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), SearchState())

    fun toggleKind(kind: ItemKind) { kinds.value = kinds.value.let { if (kind in it) it - kind else it + kind } }
}
