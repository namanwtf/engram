package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.NoteType
import io.github.namanwtf.engram.ui.common.Format
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

/**
 * What the Today screen shows (D432): the day it is about and what was kept in it, in groups ([TodayGroups]). Read when the screen
 * opens, when the memory changes and when the app comes back to the front ([TodayModel.refresh]); nothing runs in the background, on
 * a timer or at midnight. Left open in the front across midnight, it moves to the new day at the next capture or the next return.
 */
data class TodayState(
    val loaded: Boolean = false,
    /** Reading failed (not because Engram is locked). */
    val failed: Boolean = false,
    val day: LocalDate? = null,
    val groups: List<TodayGroup> = emptyList(),
) {
    /** Nothing was kept today. */
    val empty: Boolean get() = loaded && groups.isEmpty()
    /** How many notes the day holds. */
    val count: Int get() = groups.sumOf { it.items.size }
}

/** One kind of thing kept today (D432), in the order the screen shows them: what the day was, then what was kept in it. */
enum class TodayKind {
    PLACES, CALLS, MESSAGES, PICTURES, SAVED, VOICE, NOTES;

    companion object {
        /** The group of a note of [type]. */
        fun of(type: NoteType): TodayKind = when (type) {
            NoteType.PLACE -> PLACES
            NoteType.CALL -> CALLS
            NoteType.MESSAGE -> MESSAGES
            NoteType.SCREENSHOT, NoteType.PHOTO, NoteType.VIDEO -> PICTURES
            NoteType.LINK, NoteType.DOCUMENT, NoteType.HIGHLIGHT -> SAVED
            NoteType.VOICE -> VOICE
            NoteType.NOTE, NoteType.JOURNAL, NoteType.TOPIC, NoteType.LEARNED, NoteType.SKILL, NoteType.CODE, NoteType.AI_SESSION, NoteType.EVENT -> NOTES
        }
    }
}

/** The notes of one [kind], newest first. */
data class TodayGroup(val kind: TodayKind, val items: List<Item>)

object TodayGroups {
    /** [items] (any order) in their groups: the groups in [TodayKind]'s order, only those with a note, each newest first. */
    fun of(items: List<Item>): List<TodayGroup> {
        val byKind = items.sortedWith(compareByDescending<Item> { it.createdAt }).groupBy { TodayKind.of(it.type) }
        return TodayKind.entries.mapNotNull { k -> byKind[k]?.let { TodayGroup(k, it) } }
    }
}

/** The day "today" is, and where it starts and ends, in the phone's time zone (D432). */
object TodayDay {
    fun of(clock: Clock): LocalDate = LocalDate.now(clock)

    /** From the start of [day] (included) to the start of the next day (not included), in [zone]: a day of 23 or 25 hours too. */
    fun bounds(day: LocalDate, zone: ZoneId): Pair<Long, Long> =
        day.atStartOfDay(zone).toInstant().toEpochMilli() to day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
}

class TodayModel(private val c: AppController, scope: CoroutineScope) {
    /** A return to the front, so the day is read again (a new day, perhaps). */
    private val returned = MutableStateFlow(0)

    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<TodayState> = combine(c.version, returned) { _, _ -> }
        .mapLatest { load() }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), TodayState())

    /** The app came back to the front (the screen's resume): read the day again. */
    fun refresh() { returned.value = returned.value + 1 }

    private suspend fun load(): TodayState {
        val clock = Format.clock
        val day = TodayDay.of(clock)
        val (from, to) = TodayDay.bounds(day, clock.zone)
        return when (val r = c.attempt { itemsBetween(from, to) }) {
            is Outcome.Ok -> TodayState(loaded = true, day = day, groups = TodayGroups.of(r.value))
            is Outcome.Failed -> TodayState(failed = true, day = day)
            Outcome.Locked -> TodayState(day = day)
        }
    }
}
