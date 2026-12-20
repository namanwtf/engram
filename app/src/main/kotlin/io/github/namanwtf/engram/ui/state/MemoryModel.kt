package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.core.model.Item
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn

/**
 * What the Memory screen lists (D419): the notes the person pinned, then the newest of the rest. Read the way Home's lists are read
 * (titles and one line, never a code, D411); a note's whole text is read only when it is opened, one note at a time.
 */
data class MemoryState(
    val loaded: Boolean = false,
    /** Reading failed (not because Engram is locked). */
    val failed: Boolean = false,
    val pinned: List<Item> = emptyList(),
    val newest: List<Item> = emptyList(),
    /** No more notes past [newest]. */
    val end: Boolean = true,
) {
    /** The memory holds no note at all yet. */
    val empty: Boolean get() = loaded && pinned.isEmpty() && newest.isEmpty()
}

/** The Memory screen's lists and its own search box (D419); Home's search box and lists are not touched by it. */
class MemoryModel(private val c: AppController, scope: CoroutineScope) {
    /** The search under the Memory screen's own field: the same engine as Home's search, with its own words. */
    val search = SearchModel(c, scope)

    private val limit = MutableStateFlow(PAGE)

    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<MemoryState> = combine(c.version, limit) { _, n -> n }
        .mapLatest { load(it) }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), MemoryState())

    fun loadMore() { if (!state.value.end) limit.value = limit.value + PAGE }

    fun retry() = c.changed()

    private suspend fun load(n: Int): MemoryState = when (val r = c.attempt { pinnedItems() to newestUnpinned(n + 1) }) {
        is Outcome.Ok -> MemoryState(loaded = true, pinned = r.value.first, newest = r.value.second.take(n), end = r.value.second.size <= n)
        is Outcome.Failed -> MemoryState(failed = true)
        Outcome.Locked -> MemoryState()
    }

    companion object {
        const val PAGE = 40
    }
}
