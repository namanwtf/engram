package io.github.namanwtf.engram.core.day

import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.extract.EventAttrs
import io.github.namanwtf.engram.core.model.Attachment
import io.github.namanwtf.engram.core.model.CallType
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Commitment
import io.github.namanwtf.engram.core.model.CommitmentOrigin
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.core.places.Geo
import io.github.namanwtf.engram.core.places.StayConfig
import io.github.namanwtf.engram.core.search.Text
import io.github.namanwtf.engram.core.store.CalendarMapping
import io.github.namanwtf.engram.core.store.CommitmentFacts
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.store.TimelineEntry
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/** A person named on an entry: by the people graph ([entityId]) or only by a name (an attendee, a call). */
data class PersonRef(val entityId: String?, val name: String)

/**
 * A calendar event as the Day page reads it: when it starts and ends, where, and who was invited. [calendarBegin]: for an all-day
 * event, its begin as the calendar keeps it (midnight UTC of its first date, from its source key), which names its dates in any zone.
 */
data class EventRow(
    val item: Item, val start: Long, val end: Long, val allDay: Boolean, val location: String, val attendees: List<String>, val people: List<PersonRef>,
    val calendarBegin: Long? = null,
)

/** A promise with when the item that holds it was kept ([madeAt]) and the name of whom it was made to. */
data class PromiseRow(val commitment: Commitment, val madeAt: Long, val toName: String?)

/**
 * What one day is made of, as read from the memory: one indexed query per source over the day's time ([DayAssembler.read]). Plain data,
 * so [DayAssembler.assemble] is tested without a database.
 */
data class DayInput(
    /** Kept in the day (not calls, stays or calendar events), oldest first, with their pictures and people. */
    val items: List<Item> = emptyList(),
    /** The people of each item of [items], [events] and [due], by item id. */
    val itemPeople: Map<String, List<PersonRef>> = emptyMap(),
    /** Calendar events that overlap the day. */
    val events: List<EventRow> = emptyList(),
    /** Calls that began in the day and stays that overlap it ([io.github.namanwtf.engram.core.store.LocalSources.between]). */
    val local: List<TimelineEntry> = emptyList(),
    /** Promises made in the day or due in it. */
    val promises: List<PromiseRow> = emptyList(),
    /** Items kept on another day and due in this one (not calendar events). */
    val due: List<Item> = emptyList(),
    /** "Remind me" times that fall in the day, with their items. */
    val reminders: List<Pair<Item, Long>> = emptyList(),
    /** When the last stay that ended before the day ended (within a stay's longest length), so the first gap is told from it. */
    val stayBefore: Long? = null,
    /** When the first stay after the day began, if within [DayAssembler.MOVING_MAX_MS] of its end, so the last gap is told from it. */
    val stayAfter: Long? = null,
)

/**
 * The Day page (D150): any date as one timeline. [day] reads each source once over the day's window, through an index on time, under
 * the store's lock, and [assemble] (pure) merges, orders and groups them and writes the header. Nothing is stored or cached: the page
 * shows what the memory holds now, so a forget or a correction shows at once and leaves nothing behind.
 *
 * Calls and stays appear here because this is Engram's own screen (D142); nothing here hands them to another app or an AI.
 */
class DayAssembler(private val store: MemoryStore) {
    private val db get() = store.db

    /**
     * The day [date] in [zone]. [reminders]: item id to time of the reminders the person set (kept outside the memory, D104). [person]:
     * a [DayPerson.key] to filter the timeline to. [now]: a stay is not said to be followed by an unknown gap that has not happened yet.
     */
    fun day(
        date: LocalDate, zone: ZoneId = store.zone, reminders: Map<String, Long> = emptyMap(), person: String? = null, now: Long = store.now(),
    ): Day = synchronized(store.lock) {
        val w = DayWindow(date, zone)
        assemble(read(w, reminders), w, now, person)
    }

    /** Every source of the day, each read once through its time index. */
    fun read(w: DayWindow, reminders: Map<String, Long> = emptyMap()): DayInput = synchronized(store.lock) {
        val attachments = db.query(Q_ATTACHMENTS, listOf(w.from, w.to)) {
            Attachment(it.getString(0), it.getString(1), it.getString(2), it.getString(3), it.getLong(4), it.getLong(5))
        }.groupBy { it.itemId }
        val people = HashMap<String, MutableList<PersonRef>>()
        db.query(Q_PEOPLE, listOf(w.from, w.to)) { Triple(it.getString(0), it.getString(1), it.getString(2)) }
            .forEach { (item, id, name) -> people.getOrPut(item) { ArrayList() } += PersonRef(id, name) }
        val items = db.query(Q_ITEMS, listOf(w.from, w.to)) { store.toItem(it) }
            .map { it.copy(attachments = attachments[it.id].orEmpty(), people = people[it.id].orEmpty().map(PersonRef::name)) }

        // calendar events start at their due time (CalendarSync); one that began up to EVENT_LOOKBACK_MS before may still be going on,
        // and an all-day event synced in a zone far behind this one is stored up to a day after this day's start
        val keys = HashMap<String, String>()
        val dueRows = db.query(Q_DUE, listOf(w.from - EVENT_LOOKBACK_MS, w.to + DAY_MS)) { r ->
            store.toItem(r).also { item -> r.getStringOrNull(ITEM_COL_COUNT)?.let { keys[item.id] = it } }
        }
        val (eventItems, otherDue) = dueRows.partition { isCalendarEvent(it) }
        val due = otherDue.filter { (it.dueAt ?: 0) >= w.from && (it.dueAt ?: 0) < w.to }
        // a reminder of an item that was put away is not part of the day
        val reminderItems = reminders.filterValues { it in w }.let { r ->
            store.itemsByIdsLight(r.keys.toList()).filter { it.state != "archived" }.map { it to r.getValue(it.id) }
        }
        val promises = LinkedHashMap<String, PromiseRow>()
        for (q in listOf(Q_PROMISES_MADE, Q_PROMISES_DUE)) {
            db.query(q, listOf(w.from, w.to)) {
                PromiseRow(
                    Commitment(it.getString(0), it.getString(1), it.getString(2), it.getStringOrNull(3), it.getString(4), it.getLongOrNull(5), it.getString(6),
                        it.getDouble(7).toFloat(), UserState.parse(it.getString(8)), dueDayOnly = it.getInt(11) == 1,
                        origin = CommitmentOrigin.parse(it.getString(12))),
                    it.getLong(9), it.getStringOrNull(10),
                )
            }.forEach { promises.putIfAbsent(it.commitment.id, it) }
        }
        // the people of what was kept on another day: events, things due, reminders, and the items that hold a promise made before
        val extraIds = (eventItems.map { it.id } + due.map { it.id } + reminderItems.map { it.first.id } + promises.values.map { it.commitment.itemId })
            .distinct().filter { it !in people }
        peopleOf(extraIds).forEach { (item, refs) -> people.getOrPut(item) { ArrayList() }.addAll(refs) }
        val facts = factsOf(eventItems.map { it.id })
        // which of these lie in the day is decided by [assemble] ([inDay]): an all-day event by its dates, not its instants
        val events = eventItems.mapNotNull { item ->
            val a = facts[item.id].orEmpty()
            val start = item.dueAt ?: return@mapNotNull null
            val end = a[EventAttrs.END]?.toLongOrNull()?.coerceAtLeast(start) ?: start
            val attendees = a[EventAttrs.ATTENDEES].orEmpty().split("; ").map { it.trim() }.filter { it.isNotEmpty() }
            EventRow(
                item.copy(people = people[item.id].orEmpty().map(PersonRef::name)), start, end, a[EventAttrs.ALL_DAY] == "true",
                a[EventAttrs.LOCATION].orEmpty(), attendees, people[item.id].orEmpty(),
                calendarBegin = keys[item.id]?.let { CalendarMapping.beginOf(it) },
            )
        }
        val stayBefore = db.queryOne(Q_STAY_BEFORE, listOf(w.from - StayConfig.MAX_STAY_MS, w.from, w.from)) { it.getLongOrNull(0) }
        val stayAfter = db.queryOne(Q_STAY_AFTER, listOf(w.to, w.to + MOVING_MAX_MS)) { it.getLongOrNull(0) }
        DayInput(
            items = items,
            itemPeople = people,
            events = events,
            local = store.local.between(w.from, w.to),
            promises = promises.values.toList(),
            due = due.map { it.copy(people = people[it.id].orEmpty().map(PersonRef::name)) },
            reminders = reminderItems.map { (i, at) -> i.copy(people = people[i.id].orEmpty().map(PersonRef::name)) to at },
            stayBefore = stayBefore,
            stayAfter = stayAfter,
        )
    }

    /** The people linked to each of [ids] (by the item's own links). */
    private fun peopleOf(ids: List<String>): Map<String, List<PersonRef>> {
        if (ids.isEmpty()) return emptyMap()
        val out = HashMap<String, MutableList<PersonRef>>()
        for (chunk in ids.chunked(400)) {
            db.query(Q_PEOPLE_OF.replace("%IDS%", chunk.joinToString(",") { "?" }), chunk) { Triple(it.getString(0), it.getString(1), it.getString(2)) }
                .forEach { (item, id, name) -> out.getOrPut(item) { ArrayList() } += PersonRef(id, name) }
        }
        return out
    }

    /** What the calendar said about each event (start, end, place, attendees), by item id. */
    private fun factsOf(ids: List<String>): Map<String, Map<String, String>> {
        if (ids.isEmpty()) return emptyMap()
        val out = HashMap<String, Map<String, String>>()
        for (chunk in ids.chunked(400)) {
            db.query(Q_EVENT_FACTS.replace("%IDS%", chunk.joinToString(",") { "?" }), chunk + MemoryStore.SOURCE_CALENDAR) { it.getString(0) to it.getString(1) }
                .forEach { (item, attrs) -> out.putIfAbsent(item, parseAttrs(attrs)) }
        }
        return out
    }

    companion object {
        /** Who asked for a day note, in the audit log. */
        const val ACTOR = "day_page"
        /** How far back an event may have started and still be going on in a day (a trip, a conference). */
        const val EVENT_LOOKBACK_MS = 14 * 24 * 3_600_000L
        /** Between two stays, a gap at most this long reads "moving"; a longer one "unknown". */
        const val MOVING_MAX_MS = 3 * 3_600_000L
        /** Gaps shorter than this between stays are not shown. */
        const val MIN_GAP_MS = 5 * 60_000L
        /** Unnamed stays this close count as one place in the header. */
        const val SAME_SPOT_M = 150.0
        /** A note about a past day is kept at noon of that day (there is no better time to give it, and noon always exists). */
        val PAST_NOTE_TIME: LocalTime = LocalTime.NOON

        private const val ITEM_COLS = MemoryStore.ITEM_COLS
        /** The index of the first column after [ITEM_COLS]. */
        private val ITEM_COL_COUNT = ITEM_COLS.split(',').size
        private const val DAY_MS = 86_400_000L

        // Each query starts from the table read by time and reaches the others by key ("CROSS JOIN" keeps SQLite from starting
        // elsewhere: with no statistics it would rather walk every link to an entity than the items of one day).

        /** Kept in the day: by `items_created`. Calls and stays come from their own tables, calendar events by their start. */
        internal const val Q_ITEMS = "SELECT $ITEM_COLS FROM items WHERE created_at >= ? AND created_at < ? AND state != 'archived' " +
            "AND kind NOT IN ('call','stay') AND NOT (kind = 'event' AND source = 'calendar') ORDER BY created_at, rid"

        internal const val Q_ATTACHMENTS = "SELECT a.id, a.item_id, a.kind, a.mime, a.size, a.created_at FROM items i CROSS JOIN attachments a ON a.item_id = i.id " +
            "WHERE i.created_at >= ? AND i.created_at < ? ORDER BY a.created_at"

        private const val PERSON_LINK = "l.src_type = 'item' AND l.src_id = l.item_id AND l.rel = 'mentions' AND l.dst_type = 'entity' " +
            "AND e.type = 'person' AND l.user_state != 'rejected' AND e.user_state != 'rejected'"

        internal const val Q_PEOPLE = "SELECT l.item_id, e.id, e.name FROM items i CROSS JOIN links l ON l.item_id = i.id CROSS JOIN entities e ON e.id = l.dst_id " +
            "WHERE i.created_at >= ? AND i.created_at < ? AND $PERSON_LINK ORDER BY l.confidence DESC, e.name"

        internal const val Q_PEOPLE_OF = "SELECT l.item_id, e.id, e.name FROM links l JOIN entities e ON e.id = l.dst_id " +
            "WHERE l.item_id IN (%IDS%) AND $PERSON_LINK ORDER BY l.confidence DESC, e.name"

        /** Calendar events by their start, and anything else due: by `items_due`. */
        /** [ITEM_COLS], then the source key (for a calendar event, its begin as the calendar keeps it). */
        internal const val Q_DUE = "SELECT $ITEM_COLS, source_key FROM items WHERE due_at >= ? AND due_at < ? AND state != 'archived' ORDER BY due_at, rid"

        internal const val Q_EVENT_FACTS = "SELECT item_id, attrs FROM extractions WHERE item_id IN (%IDS%) AND extractor = ? AND user_state != 'rejected' ORDER BY created_at DESC"

        private const val PROMISE_COLS = "c.id, c.item_id, c.direction, c.entity_id, c.what, c.due_at, c.state, c.confidence, c.user_state, i.created_at, e.name, " +
            CommitmentFacts.DAY_ONLY + ", c.origin"
        private const val PROMISE_KEPT = "c.user_state != 'rejected' AND c.state != 'dropped' AND i.state != 'archived'"

        /** Promises in what was kept in the day: by `items_created`, then `commitments_item`. */
        internal const val Q_PROMISES_MADE = "SELECT $PROMISE_COLS FROM items i CROSS JOIN commitments c ON c.item_id = i.id LEFT JOIN entities e ON e.id = c.entity_id ${CommitmentFacts.JOIN} " +
            "WHERE i.created_at >= ? AND i.created_at < ? AND $PROMISE_KEPT"

        /** Promises due in the day: by `commitments_due`. */
        internal const val Q_PROMISES_DUE = "SELECT $PROMISE_COLS FROM commitments c CROSS JOIN items i ON i.id = c.item_id LEFT JOIN entities e ON e.id = c.entity_id ${CommitmentFacts.JOIN} " +
            "WHERE c.due_at >= ? AND c.due_at < ? AND $PROMISE_KEPT"

        /** The queries [read] runs with a time range (the Day page's speed rests on each using an index on time). */
        /** The end of the last stay before the day (args: the earliest arrival a stay could have, the day's start twice). */
        internal const val Q_STAY_BEFORE = "SELECT MAX(s.left_at) FROM stays s CROSS JOIN items i ON i.id = s.item_id " +
            "WHERE s.arrived_at >= ? AND s.arrived_at < ? AND s.left_at <= ? AND i.state != 'archived'"
        /** The start of the first stay after the day, if soon after it (args: the day's end, and [MOVING_MAX_MS] after it). */
        internal const val Q_STAY_AFTER = "SELECT MIN(s.arrived_at) FROM stays s CROSS JOIN items i ON i.id = s.item_id " +
            "WHERE s.arrived_at >= ? AND s.arrived_at < ? AND i.state != 'archived'"

        internal val TIMED_QUERIES = listOf(Q_ITEMS, Q_ATTACHMENTS, Q_PEOPLE, Q_DUE, Q_PROMISES_MADE, Q_PROMISES_DUE)

        private fun isCalendarEvent(i: Item) = i.kind == ItemKind.EVENT && i.source == CaptureSource.CALENDAR

        private fun parseAttrs(s: String): Map<String, String> = try {
            (Json.parseToJsonElement(s) as JsonObject).mapValues { it.value.jsonPrimitive.content }
        } catch (e: Exception) { emptyMap() }

        /**
         * A note typed on the Day page about [date] (D152): a typed note from the source "Day page", kept at a time of that day: now for
         * today, noon for a day before. Null for a day still to come (nothing has happened in it to write about) or blank text.
         */
        fun note(date: LocalDate, zone: ZoneId, text: String, now: Long): NewCapture? {
            val clean = text.trim().ifEmpty { return null }
            val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            val at = when {
                date == today -> now
                date.isBefore(today) -> date.atTime(PAST_NOTE_TIME).atZone(zone).toInstant().toEpochMilli()
                else -> return null
            }
            return NewCapture(source = CaptureSource.DAY_PAGE, kind = ItemKind.NOTE, text = clean, createdAt = at, actor = ACTOR)
        }

        /** Merges, orders and groups what [input] holds into the day of [w]; filters the timeline to [person] when set. Pure. */
        fun assemble(input: DayInput, w: DayWindow, now: Long, person: String? = null): Day {
            val reg = People()
            fun keysOf(itemId: String): Set<String> = input.itemPeople[itemId].orEmpty().mapNotNullTo(LinkedHashSet()) { reg.add(it) }

            val entries = ArrayList<DayEntry>()
            val notes = ArrayList<Item>()
            // notifications by app and by hour of the clock (a repeated hour when the clock goes back is its own group)
            val groups = LinkedHashMap<Pair<String, Long>, MutableList<Item>>()
            for (item in input.items) {
                when (item.source) {
                    CaptureSource.DAY_PAGE -> notes += item
                    CaptureSource.NOTIFICATION -> {
                        val hour = Instant.ofEpochMilli(item.createdAt).atZone(w.zone).truncatedTo(ChronoUnit.HOURS).toInstant().toEpochMilli()
                        groups.getOrPut((item.app ?: "") to hour) { ArrayList() } += item
                    }
                    else -> entries += DayEntry.Capture(item, keysOf(item.id))
                }
            }
            for ((k, items) in groups) {
                val keys = items.flatMapTo(LinkedHashSet()) { keysOf(it.id) }
                val senders = items.mapNotNull { it.sender?.trim()?.takeIf(String::isNotEmpty) }.distinctBy { Text.normName(it) }
                entries += DayEntry.Notifications(k.first, k.second, items.first().createdAt, items, senders, keys)
            }
            for (e in input.events) {
                if (!inDay(e, w)) continue
                val keys = LinkedHashSet<String>()
                e.people.forEach { reg.add(it)?.let(keys::add) }
                e.attendees.forEach { reg.add(PersonRef(null, it))?.let(keys::add) }
                val before = if (e.allDay) allDayDates(e, w.zone).first < w.date else e.start < w.from
                val start = if (e.allDay) w.from else e.start.coerceAtLeast(w.from)
                val end = if (e.allDay) w.to else e.end.coerceAtMost(w.to)
                entries += DayEntry.Meeting(e.item, start, end, e.allDay, e.location, e.attendees, keys, startsBefore = before)
            }
            val stays = ArrayList<DayEntry.Stay>()
            for (t in input.local) {
                when {
                    t.call != null -> entries += DayEntry.Call(t.itemId, t.start, t.call, setOfNotNull(t.call.name?.let { reg.add(PersonRef(null, it)) }))
                    t.stay != null -> stays += DayEntry.Stay(t.itemId, t.start.coerceAtLeast(w.from), t.end.coerceAtMost(w.to), t.stay, startsBefore = (t.start < w.from), endsAfter = (t.end > w.to))
                }
            }
            entries += stays
            entries += gaps(stays.sortedBy { it.start }, w, now, input.stayBefore, input.stayAfter)
            for (p in input.promises) {
                val c = p.commitment
                val made = p.madeAt in w
                val due = c.dueAt?.let { it in w } ?: false
                val keys = LinkedHashSet<String>()
                if (p.toName != null) reg.add(PersonRef(c.entityId, p.toName))?.let(keys::add)
                keys += keysOf(c.itemId)
                entries += DayEntry.Promise(c, if (made) p.madeAt else c.dueAt!!, made, due, p.toName, keys)
            }
            for ((item, at) in input.reminders) entries += DayEntry.Reminder(item, at, keysOf(item.id))
            // something kept on this day is already on it: its due time does not show it twice
            for (item in input.due) if (item.createdAt !in w) entries += DayEntry.Due(item, item.dueAt!!, keysOf(item.id))

            val all = entries.sortedWith(ORDER)
            val summary = summarize(all, input.items.size)
            val filtered = if (person == null) all else filter(all, person, input.itemPeople, reg)
            return Day(w, filtered, notes, reg.list(all), summary, person)
        }

        /** Tie-break when two entries start at the same moment: where the person was, then what happened there. */
        private fun rank(e: DayEntry): Int = when (e) {
            is DayEntry.Gap -> 0
            is DayEntry.Stay -> 1
            is DayEntry.Meeting -> if (e.allDay) -1 else 2
            is DayEntry.Call -> 3
            is DayEntry.Promise -> 4
            is DayEntry.Reminder -> 5
            is DayEntry.Due -> 6
            is DayEntry.Notifications -> 7
            is DayEntry.Capture -> 8
        }

        private val ORDER: Comparator<DayEntry> = compareBy<DayEntry>({ it.start }, { rank(it) }, { it.key })

        /**
         * The time between stays: "moving" when it is at most [MOVING_MAX_MS] from the end of one stay to the start of the next, even
         * when one of them is on the day before ([stayBefore]) or after ([stayAfter]); "unknown" when it is longer or has no stay on
         * one side (the last gap of today, up to now). A day with no stays has no gaps: without places there is nothing to say about
         * where the person was.
         */
        private fun gaps(stays: List<DayEntry.Stay>, w: DayWindow, now: Long, stayBefore: Long?, stayAfter: Long?): List<DayEntry.Gap> {
            if (stays.isEmpty()) return emptyList()
            val out = ArrayList<DayEntry.Gap>()
            var cursor = w.from
            var lastEnd: Long? = stayBefore
            for (s in stays) {
                val len = s.start - cursor
                if (len >= MIN_GAP_MS) out += DayEntry.Gap(cursor, s.start, moving = lastEnd != null && s.start - lastEnd <= MOVING_MAX_MS)
                cursor = maxOf(cursor, s.end)
                lastEnd = cursor
            }
            val end = minOf(w.to, now)
            if (end - cursor >= MIN_GAP_MS) out += DayEntry.Gap(cursor, end, moving = stayAfter != null && stayAfter - cursor <= MOVING_MAX_MS)
            return out
        }

        /**
         * Whether a calendar event lies in the day of [w]. A timed event by its instants (one that ends exactly at midnight belongs to the
         * day before; one with no length to the day it starts). An all-day event by its dates ([allDayDates]): it was stored at the
         * midnights of the zone it was synced in, and seen from another zone it must still cover its own dates, not spill onto another.
         */
        internal fun inDay(e: EventRow, w: DayWindow): Boolean {
            if (e.allDay) {
                val (first, endExclusive) = allDayDates(e, w.zone)
                return !w.date.isBefore(first) && w.date.isBefore(endExclusive)
            }
            return !(e.start >= w.to || (e.end <= w.from && !(e.end == e.start && e.start >= w.from)))
        }

        /**
         * The dates of an all-day event, first and the day after the last. Its first date is the calendar's own: midnight UTC of that
         * date ([EventRow.calendarBegin]), right whatever the zones; its length is the stored length in whole days (a change of clock
         * time inside it makes that 23 or 25 hours). Without the calendar's begin (an older row), the stored start and end are rounded to
         * the nearest midnight in [zone], right while the two zones are less than 12 hours apart.
         */
        internal fun allDayDates(e: EventRow, zone: ZoneId): Pair<LocalDate, LocalDate> {
            val begin = e.calendarBegin
            if (begin != null) {
                val first = Instant.ofEpochMilli(begin).atZone(ZoneOffset.UTC).toLocalDate()
                val days = Math.round((e.end - e.start).toDouble() / DAY_MS).coerceAtLeast(1)
                return first to first.plusDays(days)
            }
            fun nearest(t: Long): LocalDate = Instant.ofEpochMilli(t).atZone(zone).let { if (it.hour >= 12) it.toLocalDate().plusDays(1) else it.toLocalDate() }
            val first = nearest(e.start)
            val last = nearest(e.end).let { if (it.isAfter(first)) it else first.plusDays(1) }
            return first to last
        }

        private fun summarize(all: List<DayEntry>, kept: Int): DaySummary {
            val stays = all.filterIsInstance<DayEntry.Stay>()
            val named = LinkedHashMap<String, Long>()
            for (s in stays) s.stay.placeName?.let { named.merge(it, s.end - s.start, Long::plus) }
            val places = named.entries.sortedByDescending { it.value }.map { it.key }
            // unnamed stays at one spot are one place
            val spots = ArrayList<Pair<Double, Double>>()
            for (s in stays.filter { it.stay.placeName == null }) {
                if (spots.none { Geo.distanceM(it.first, it.second, s.stay.lat, s.stay.lon) <= SAME_SPOT_M }) spots += s.stay.lat to s.stay.lon
            }
            val met = LinkedHashMap<String, String>()
            for (e in all) {
                when (e) {
                    is DayEntry.Meeting -> for (a in e.attendees) Text.normName(a).takeIf { it.isNotEmpty() && '@' !in a }?.let { met.putIfAbsent(it, a) }
                    is DayEntry.Call -> if (e.call.durationS > 0 && (e.call.type == CallType.INCOMING || e.call.type == CallType.OUTGOING)) {
                        e.call.name?.let { n -> Text.normName(n).takeIf { it.isNotEmpty() }?.let { met.putIfAbsent(it, n) } }
                    }
                    else -> Unit
                }
            }
            val calls = all.filterIsInstance<DayEntry.Call>()
            return DaySummary(
                places = places.take(DaySummary.MAX_PLACES),
                otherPlaces = (places.size - DaySummary.MAX_PLACES).coerceAtLeast(0) + spots.size,
                met = met.values.take(DaySummary.MAX_MET),
                metMore = (met.size - DaySummary.MAX_MET).coerceAtLeast(0),
                calls = calls.size,
                missedCalls = calls.count { it.call.missed },
                promises = all.count { it is DayEntry.Promise },
                kept = kept,
            )
        }

        /**
         * The timeline of [person] only: what involves them, the notifications of theirs within a group, and the stays they fall in (so
         * it still says where). Gaps go: they say nothing about a person.
         */
        private fun filter(all: List<DayEntry>, person: String, itemPeople: Map<String, List<PersonRef>>, reg: People): List<DayEntry> {
            val kept = ArrayList<DayEntry>()
            for (e in all) {
                when (e) {
                    is DayEntry.Stay, is DayEntry.Gap -> Unit
                    is DayEntry.Notifications -> {
                        val mine = e.items.filter { i -> itemPeople[i.id].orEmpty().any { reg.keyOf(it) == person } }
                        if (mine.isNotEmpty()) {
                            val senders = mine.mapNotNull { it.sender?.trim()?.takeIf(String::isNotEmpty) }.distinctBy { Text.normName(it) }
                            kept += e.copy(start = mine.first().createdAt, items = mine, senders = senders)
                        }
                    }
                    else -> if (person in e.people) kept += e
                }
            }
            val stays = all.filterIsInstance<DayEntry.Stay>().filter { s -> kept.any { it.start >= s.start && it.start < s.end } }
            return (kept + stays).sortedWith(ORDER)
        }
    }

    /** The people of a day, merged by normalised name; a person of the graph gives the name and the id. */
    private class People {
        private val byKey = LinkedHashMap<String, Triple<String, String?, Int>>()
        private val counted = HashMap<String, Int>()

        fun keyOf(r: PersonRef): String = Text.normName(r.name)

        /** Records [r] (not counted: [list] counts entries) and returns its key, or null for a blank name or an address. */
        fun add(r: PersonRef): String? {
            val name = r.name.trim()
            if (name.isEmpty() || '@' in name) return null
            val key = keyOf(r).ifEmpty { return null }
            val old = byKey[key]
            if (old == null || (old.second == null && r.entityId != null)) byKey[key] = Triple(if (r.entityId != null || old == null) name else old.first, r.entityId ?: old?.second, 0)
            return key
        }

        /** Everyone, with the number of [entries] that involve them, most first. */
        fun list(entries: List<DayEntry>): List<DayPerson> {
            counted.clear()
            for (e in entries) for (k in e.people) counted.merge(k, 1, Int::plus)
            return byKey.entries.filter { (counted[it.key] ?: 0) > 0 }
                .map { (k, v) -> DayPerson(k, v.first, v.second, counted[k] ?: 0) }
                .sortedWith(compareByDescending<DayPerson> { it.count }.thenBy { it.name.lowercase() })
        }
    }
}
