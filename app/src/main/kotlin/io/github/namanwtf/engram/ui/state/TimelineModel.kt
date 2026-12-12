package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Item
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn

data class TimelineState(val loaded: Boolean = false, val failed: Boolean = false, val items: List<Item> = emptyList(), val endReached: Boolean = false)

/** Newest first. Paging grows the window; each reload reads the whole window again so edits and forgets show at once. */
class TimelineModel(private val c: AppController, scope: CoroutineScope) {
    val sourceFilter = MutableStateFlow<CaptureSource?>(null)
    private val limit = MutableStateFlow(PAGE)

    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<TimelineState> = combine(c.version, sourceFilter, limit) { _, source, n -> source to n }
        .mapLatest { (source, n) ->
            when (val r = c.attempt { items(limit = n, source = source) }) {
                is Outcome.Ok -> TimelineState(loaded = true, items = r.value, endReached = r.value.size < n)
                is Outcome.Failed -> TimelineState(failed = true)
                Outcome.Locked -> TimelineState()
            }
        }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), TimelineState())

    fun setSource(source: CaptureSource?) { limit.value = PAGE; sourceFilter.value = source }

    fun retry() { c.changed() }

    fun loadMore() { if (!state.value.endReached) limit.value = limit.value + PAGE }

    private companion object { const val PAGE = 60 }
}
