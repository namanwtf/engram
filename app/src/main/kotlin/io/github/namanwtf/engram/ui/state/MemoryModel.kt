package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.core.model.Item
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn

/**
 * What the Memory screen lists (D419): the notes the person pinned, then the newest of the rest. Each is read as a title and one line,
 * never a code (D411); a note's whole text is read only when it is opened, one note at a time.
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

/** The one suggestion at the top of Memory (D420, was For you's SUGGESTED, D270): only the most useful is shown, in this order. */
enum class Suggestion { PROBLEM, BACKUP, NAME_PLACE }

/**
 * Which suggestion Memory shows, if any (D420): a source that stopped (the health line, D122, D417) before the backup words (D100);
 * naming a place (D415) comes last, so it is still offered.
 */
fun pickSuggestion(problem: Boolean, backup: Boolean, namePlace: Boolean): Suggestion? = when {
    problem -> Suggestion.PROBLEM
    backup -> Suggestion.BACKUP
    namePlace -> Suggestion.NAME_PLACE
    else -> null
}

/** "Not now" on the backup card puts it away for 30 days (D100). */
const val BACKUP_CARD_SNOOZE_MS = 30L * 24 * 3_600_000

/** For a memory that "Start" just made, the backup card waits this long: offered later, not on the first screen after Start (D417). */
const val BACKUP_CARD_FIRST_DELAY_MS = 24L * 3_600_000

/** Whether Memory shows "Save your backup words": not after "I saved them", and not while "Not now" holds. */
fun backupCardShown(gone: Boolean, snoozedUntil: Long, now: Long): Boolean = !gone && !snoozeHolds(snoozedUntil, now, BACKUP_CARD_SNOOZE_MS)

/** The Memory screen's lists, its own search box (D419) and the backup card at its top (D420). */
class MemoryModel(private val c: AppController, scope: CoroutineScope) {
    /** The search under the Memory screen's own field. */
    val search = SearchModel(c, scope)

    /** "Save your backup words" (D100): gone for good after "I saved them"; "Not now" puts it away for [BACKUP_CARD_SNOOZE_MS]. */
    val backupCard: StateFlow<Boolean> = c.version.map { cardShown() }.stateIn(scope, SharingStarted.Eagerly, cardShown())

    private fun cardShown() = backupCardShown(c.prefs.backupCardGone, c.prefs.backupCardSnoozedUntil, System.currentTimeMillis())

    fun dismissBackupCard() { c.prefs.backupCardSnoozedUntil = System.currentTimeMillis() + BACKUP_CARD_SNOOZE_MS; c.changed() }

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
