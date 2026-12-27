package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.LinkTodo
import io.github.namanwtf.engram.core.store.HomePerson
import io.github.namanwtf.engram.core.store.OnThisDay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.util.Locale

/**
 * Everything the Home screen (D445) shows, read in one pass when the screen opens. [now] is the phone's clock at that read, so the
 * header's greeting and dates are of the moment. An empty memory shows [loaded] with the lists empty; [failed] is a read error that is
 * not the lock.
 */
data class HomeData(
    val loaded: Boolean = false,
    val failed: Boolean = false,
    val now: Long = 0L,
    val newToday: Int = 0,
    /** People to show as faces, most recently noted first. */
    val people: List<HomePerson> = emptyList(),
    /** People who matter but have gone quiet: the People card's nudge. */
    val quiet: List<HomePerson> = emptyList(),
    /** The to-dos to show, open ones first; [openTodos] is how many are open in all. */
    val todos: List<LinkTodo> = emptyList(),
    val openTodos: Int = 0,
    /** Ids of open to-dos falling before today (overdue) or within today, by due or reminder time: the gentle "due" nudge on Home (D455). */
    val overdueTodoIds: Set<String> = emptySet(),
    val dueTodayTodoIds: Set<String> = emptySet(),
    val recent: List<Item> = emptyList(),
    val onThisDay: OnThisDay? = null,
    /** Today's calendar events, earliest first: the "Today" card (D454). */
    val events: List<Item> = emptyList(),
) {
    val empty: Boolean get() = loaded && people.isEmpty() && todos.isEmpty() && recent.isEmpty() && onThisDay == null && events.isEmpty()
}

/**
 * What the Home screen reads (D445). Every query runs only while the screen is subscribed, at the moment it opens and again when the
 * memory changes — there is no timer, no background job and no location: the screen costs nothing while it is off. The day boundaries are
 * worked out from the store's own clock and time zone inside the read, so the screen is the same on the phone and in a test.
 */
class HomeModel(private val c: AppController, scope: CoroutineScope) {
    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<HomeData> = c.version
        .mapLatest { load() }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), HomeData())

    fun retry() = c.changed()

    private suspend fun load(): HomeData = when (
        val r = c.attempt {
            val nowMs = now()
            val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
            val startOfToday = today.atStartOfDay(zone).toInstant().toEpochMilli()
            val endOfToday = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            // matched as ASCII "MM-DD" against SQLite's strftime, so format with Locale.ROOT: a device locale with non-Latin digits
            // (Arabic, Persian, some Indic) would otherwise emit localized digits that never match, silently hiding the On-this-day card
            val monthDay = "%02d-%02d".format(Locale.ROOT, today.monthValue, today.dayOfMonth)
            val offsetSeconds = zone.rules.getOffset(Instant.ofEpochMilli(nowMs)).totalSeconds.toLong()
            // one read of the to-dos (open and done), split for the card and its "all N" count
            val everyTodo = linkTodos.list(open = false, limit = TODO_SCAN, offset = 0).todos
            val open = everyTodo.filter { !it.done }
            val events = eventsBetween(startOfToday, endOfToday, EVENTS_SHOWN)
            // Today already lists these events; keep them out of Recent so a freshly-synced event is not shown twice (D454)
            val eventIds = events.mapTo(HashSet()) { it.id }
            val recent = newestUnpinned(RECENT_SHOWN + eventIds.size).filter { it.id !in eventIds }.take(RECENT_SHOWN)
            val (overdue, dueToday) = dueBuckets(open, startOfToday, endOfToday)
            HomeData(
                loaded = true,
                now = nowMs,
                newToday = dashboard.newSince(startOfToday),
                people = dashboard.people(PEOPLE_FACES),
                quiet = dashboard.quietPeople(nowMs, QUIET_MS, QUIET_MIN_MENTIONS, QUIET_SHOWN),
                todos = (open + everyTodo.filter { it.done }).take(TODOS_SHOWN),
                openTodos = open.size,
                recent = recent,
                onThisDay = dashboard.onThisDay(monthDay, startOfToday, offsetSeconds),
                events = events,
                overdueTodoIds = overdue,
                dueTodayTodoIds = dueToday,
            )
        }
    ) {
        is Outcome.Ok -> r.value
        is Outcome.Failed -> HomeData(failed = true)
        Outcome.Locked -> HomeData()
    }

    companion object {
        const val PEOPLE_FACES = 5
        const val QUIET_MS = 21L * 24 * 3600 * 1000
        const val QUIET_MIN_MENTIONS = 3
        const val QUIET_SHOWN = 2
        const val TODOS_SHOWN = 3
        const val RECENT_SHOWN = 3
        const val EVENTS_SHOWN = 6
        private const val TODO_SCAN = 100

        /**
         * Split open to-dos against the day's bounds: ids of those falling before [startOfToday] (overdue), and those within today
         * ([startOfToday, endOfToday)). A to-do is placed by its due time, or by its reminder time when it has no due — the same key the
         * To-dos card sorts by (`COALESCE(due_at, remind_at)`), so the item a reminder pins to the top also explains itself. A to-do with
         * neither is in neither set. Kept pure so it is tested without a store.
         */
        fun dueBuckets(open: List<LinkTodo>, startOfToday: Long, endOfToday: Long): Pair<Set<String>, Set<String>> {
            val overdue = HashSet<String>()
            val today = HashSet<String>()
            for (t in open) {
                val d = t.due ?: t.remindAt ?: continue
                when {
                    d < startOfToday -> overdue += t.id
                    d < endOfToday -> today += t.id
                }
            }
            return overdue to today
        }
    }
}
