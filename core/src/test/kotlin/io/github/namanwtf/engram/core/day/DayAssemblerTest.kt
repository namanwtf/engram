package io.github.namanwtf.engram.core.day

import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.Attachment
import io.github.namanwtf.engram.core.model.CallDetails
import io.github.namanwtf.engram.core.model.CallType
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.Commitment
import io.github.namanwtf.engram.core.model.Item
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.Sensitivity
import io.github.namanwtf.engram.core.model.StayDetails
import io.github.namanwtf.engram.core.model.UserState
import io.github.namanwtf.engram.core.store.TimelineEntry
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** [DayAssembler.assemble] without a database: order, groups, the header, people, time zones, changes of clock time, empty days. */
class DayAssemblerTest {
    private val kolkata = ZoneId.of("Asia/Kolkata")
    private val date = LocalDate.of(2026, 12, 11)
    private val w = DayWindow(date, kolkata)
    private val endOfDay = w.to

    private fun at(h: Int, m: Int = 0, d: LocalDate = date, zone: ZoneId = kolkata): Long = ZonedDateTime.of(d.atTime(h, m), zone).toInstant().toEpochMilli()

    private fun item(
        id: String, at: Long, kind: ItemKind = ItemKind.NOTE, source: CaptureSource = CaptureSource.MANUAL, title: String = "", app: String? = null,
        sender: String? = null, dueAt: Long? = null, attachments: List<Attachment> = emptyList(),
    ) = Item(id, kind, source, at, at, title, "", dueAt, Sensitivity.PERSONAL, Direction.INCOMING, sender, app, null, "active", attachments = attachments)

    private fun notif(id: String, at: Long, app: String, sender: String) = item(id, at, ItemKind.MESSAGE, CaptureSource.NOTIFICATION, app = app, sender = sender)

    private fun call(id: String, at: Long, name: String?, type: CallType = CallType.OUTGOING, s: Long = 240) =
        TimelineEntry(id, ItemKind.CALL, at, at + s * 1000, CallDetails("+91 98765 0000$id".take(20), name, type, at, s), null)

    private fun stay(id: String, from: Long, to: Long, place: String? = null, lat: Double = 28.6, lon: Double = 77.2, near: String? = null, nearM: Double? = null) =
        TimelineEntry(id, ItemKind.STAY, from, to, null, StayDetails(lat, lon, 20.0, from, to, placeId = place?.let { "p-$it" }, placeName = place, nearName = near, nearM = nearM))

    private fun promise(id: String, itemId: String, madeAt: Long, due: Long?, to: String?, entity: String? = null, mine: Boolean = true) =
        PromiseRow(Commitment(id, itemId, if (mine) "mine" else "theirs", entity, "send the deck", due, "open", 0.9f, UserState.AUTO), madeAt, to)

    @Test fun anEmptyDaySaysSo() {
        val day = DayAssembler.assemble(DayInput(), w, now = endOfDay + 1)
        assertTrue(day.isEmpty)
        assertTrue(day.entries.isEmpty())
        assertTrue(day.people.isEmpty())
        assertTrue(day.summary.isEmpty)
        assertEquals("Nothing kept on this day.", day.summary.sentence())
    }

    @Test fun everythingIsInTimeOrderAndAStayComesBeforeWhatHappenedThere() {
        val input = DayInput(
            items = listOf(item("shot", at(13, 5), ItemKind.SCREENSHOT, CaptureSource.SCREENSHOT), item("note", at(9, 0))),
            local = listOf(stay("work", at(9, 0), at(13, 0), "Work"), call("1", at(9, 0), "Asha"), stay("home", at(0, 0) - 3_600_000, at(8, 40), "Home")),
            events = listOf(EventRow(item("ev", at(7, 0), ItemKind.EVENT, CaptureSource.CALENDAR, "Standup", dueAt = at(10, 0)), at(10, 0), at(10, 30), false, "Room 4", listOf("Ravi"), emptyList())),
            promises = listOf(promise("c1", "note", at(9, 0), at(17, 0), "Asha")),
            reminders = listOf(item("old", at(8, 0, date.minusDays(3))) to at(18, 0)),
            due = listOf(item("bill", at(8, 0, date.minusDays(10)), dueAt = at(20, 0))),
        )
        val day = DayAssembler.assemble(input, w, now = endOfDay + 1)
        val keys = day.entries.map { it.key }
        assertEquals(
            listOf("s:home", "g:${at(8, 40)}", "s:work", "c:1", "p:c1", "i:note", "m:ev", "g:${at(13, 0)}", "i:shot", "r:old", "d:bill"),
            keys,
        )
        assertEquals(day.entries.map { it.start }.sorted(), day.entries.map { it.start })
        val home = day.entries.first() as DayEntry.Stay
        assertEquals(w.from, home.start, "a stay that began the day before is cut at midnight")
        assertTrue(home.startsBefore)
        val moving = day.entries[1] as DayEntry.Gap
        assertTrue(moving.moving, "20 minutes between two stays reads moving")
        val after = day.entries.first { it.key == "g:${at(13, 0)}" } as DayEntry.Gap
        assertFalse(after.moving, "after the last stay of the day: not known")
        assertEquals(endOfDay, after.end)
        val p = day.entries.first { it is DayEntry.Promise } as DayEntry.Promise
        assertTrue(p.made); assertTrue(p.due, "made in the morning, due at five")
    }

    @Test fun notificationsAreGroupedByAppAndHour() {
        val items = listOf(
            notif("a1", at(9, 5), "com.whatsapp", "Asha"), notif("a2", at(9, 40), "com.whatsapp", "Ravi"), notif("a3", at(9, 59), "com.whatsapp", "asha"),
            notif("b1", at(9, 30), "com.slack", "Meera"),
            notif("a4", at(10, 0), "com.whatsapp", "Asha"),
        )
        val day = DayAssembler.assemble(DayInput(items = items), w, now = endOfDay)
        val groups = day.entries.filterIsInstance<DayEntry.Notifications>()
        assertEquals(3, groups.size)
        val first = groups.first()
        assertEquals("com.whatsapp", first.app)
        assertEquals(at(9, 0), first.hour)
        assertEquals(at(9, 5), first.start)
        assertEquals(3, first.count)
        assertEquals(listOf("Asha", "Ravi"), first.senders, "one sender is one person, whatever the case")
        assertEquals(listOf("com.slack", "com.whatsapp"), groups.drop(1).map { it.app })
        assertEquals(1, groups.last().count)
        assertEquals("5 things kept.", day.summary.sentence(), "only notifications: the count of things kept")
    }

    @Test fun theHeaderSaysWhereWhoCallsAndPromises() {
        val input = DayInput(
            items = listOf(item("n1", at(11, 0))),
            local = listOf(
                stay("h", at(0, 0), at(9, 0), "Home"), stay("w", at(9, 30), at(18, 0), "Work"), stay("x", at(18, 30), at(19, 0), lat = 28.7),
                stay("h2", at(20, 0), endOfDay + 3_600_000, "Home"),
                call("1", at(10, 0), "Asha"), call("2", at(12, 0), "Ravi", CallType.INCOMING), call("3", at(15, 0), "Meera", CallType.MISSED, 0),
            ),
            events = listOf(EventRow(item("ev", at(7, 0), ItemKind.EVENT, CaptureSource.CALENDAR, "Review", dueAt = at(14, 0)), at(14, 0), at(15, 0), false, "", listOf("asha", "ravi@example.com"), emptyList())),
            promises = listOf(promise("c1", "n1", at(11, 0), null, "Asha"), promise("c2", "zz", at(9, 0, date.minusDays(2)), at(17, 0), null)),
        )
        val day = DayAssembler.assemble(input, w, now = endOfDay + 1)
        assertEquals(listOf("Home", "Work"), day.summary.places, "longest first")
        assertEquals(1, day.summary.otherPlaces)
        assertEquals(listOf("Asha", "Ravi"), day.summary.met, "answered calls and attendees; a missed call and an address are not met")
        assertEquals("At Home, Work and 1 other place. Met Asha and Ravi. 3 calls, 1 missed. 2 promises.", day.summary.sentence())
        assertTrue(day.entries.none { it is DayEntry.Gap && it.start >= at(20, 0) }, "the last stay runs to midnight")
    }

    @Test fun theHeaderIsTemplated() {
        val s = DaySummary(listOf("Home"), 0, listOf("Asha", "Ravi", "Meera"), 2, 1, 0, 1, 0)
        assertEquals("At Home. Met Asha, Ravi, Meera and 2 others. 1 call. 1 promise.", s.sentence())
        val other = object : DayPhrases by DayPhrases.English { override fun calls(n: Int, missed: Int) = "$n कॉल।" }
        assertEquals("At Home. Met Asha, Ravi, Meera and 2 others. 1 कॉल। 1 promise.", s.sentence(other))
        assertEquals("At 2 places.", DaySummary(emptyList(), 2, emptyList(), 0, 0, 0, 0, 0).sentence())
    }

    @Test fun aDayWithOnlyStays() {
        val input = DayInput(
            local = listOf(
                stay("h", at(0, 0) - 5 * 3_600_000, at(9, 10), "Home"),
                stay("u", at(13, 0), at(13, 40), near = "Work", nearM = 1_200.0, lat = 28.65),
                stay("w", at(14, 0), at(17, 0), "Work"),
            ),
        )
        val now = at(19, 0)
        val day = DayAssembler.assemble(input, w, now)
        val kinds = day.entries.map { it::class.simpleName }
        assertEquals(listOf("Stay", "Gap", "Stay", "Gap", "Stay", "Gap"), kinds)
        val gaps = day.entries.filterIsInstance<DayEntry.Gap>()
        assertFalse(gaps[0].moving, "3 h 50 between two stays is too long to say")
        assertTrue(gaps[1].moving)
        assertEquals(now, gaps[2].end, "today: up to now, not to midnight")
        assertEquals("At Home, Work and 1 other place.", day.summary.sentence())
        assertTrue(day.people.isEmpty())
    }

    @Test fun aDayWithNoStaysHasNoGaps() {
        val day = DayAssembler.assemble(DayInput(items = listOf(item("n", at(10, 0)))), w, now = endOfDay)
        assertTrue(day.entries.none { it is DayEntry.Gap })
    }

    @Test fun peopleComeFromItemsAttendeesAndCallsAndFilterTheDay() {
        val input = DayInput(
            items = listOf(notif("a1", at(9, 5), "com.whatsapp", "Asha"), notif("r1", at(9, 10), "com.whatsapp", "Ravi"), item("note", at(11, 0))),
            itemPeople = mapOf(
                "a1" to listOf(PersonRef("e-asha", "Asha Rao")), "r1" to listOf(PersonRef("e-ravi", "Ravi")), "note" to listOf(PersonRef("e-asha", "Asha Rao")),
            ),
            events = listOf(EventRow(item("ev", at(7, 0), ItemKind.EVENT, CaptureSource.CALENDAR, "Lunch", dueAt = at(13, 0)), at(13, 0), at(14, 0), false, "", listOf("Ravi", "Meera"), listOf(PersonRef("e-ravi", "Ravi")))),
            local = listOf(stay("w", at(9, 0), at(18, 0), "Work"), call("1", at(16, 0), "asha rao"), call("2", at(20, 0), null)),
        )
        val day = DayAssembler.assemble(input, w, now = endOfDay)
        assertEquals(listOf("Asha Rao", "Ravi", "Meera"), day.people.map { it.name })
        assertEquals(listOf(3, 2, 1), day.people.map { it.count })
        assertEquals("e-asha", day.people[0].entityId, "the call's name is the same person by name; the id comes from the graph")
        assertNull(day.people[2].entityId, "an attendee named nowhere else has no page")

        val asha = DayAssembler.assemble(input, w, now = endOfDay, person = "asha rao")
        assertEquals("asha rao", asha.person)
        assertEquals(listOf("s:w", "n:com.whatsapp:${at(9, 0)}", "i:note", "c:1"), asha.entries.map { it.key })
        val group = asha.entries[1] as DayEntry.Notifications
        assertEquals(listOf("a1"), group.items.map { it.id }, "only her messages in the group")
        assertEquals(day.summary, asha.summary, "the header stays the whole day's")
        assertEquals(day.people, asha.people)
    }

    @Test fun aChangeOfClockTimeMakesA23Or25HourDay() {
        val ny = ZoneId.of("America/New_York")
        val spring = DayWindow(LocalDate.of(2026, 3, 8), ny)
        assertEquals(Duration.ofHours(23).toMillis(), spring.to - spring.from)
        val fall = DayWindow(LocalDate.of(2026, 11, 1), ny)
        assertEquals(Duration.ofHours(25).toMillis(), fall.to - fall.from)
        // 01:30 happens twice on 1 November: once in daylight time, once an hour later in standard time
        val first = ZonedDateTime.of(2026, 11, 1, 1, 30, 0, 0, ny).withEarlierOffsetAtOverlap().toInstant().toEpochMilli()
        val second = ZonedDateTime.of(2026, 11, 1, 1, 30, 0, 0, ny).withLaterOffsetAtOverlap().toInstant().toEpochMilli()
        val late = ZonedDateTime.of(2026, 11, 1, 23, 30, 0, 0, ny).toInstant().toEpochMilli()
        assertEquals(3_600_000, second - first)
        val day = DayAssembler.assemble(
            DayInput(items = listOf(notif("x", first, "com.whatsapp", "Asha"), notif("y", second, "com.whatsapp", "Asha"), notif("z", late, "com.whatsapp", "Asha"))),
            fall, now = fall.to,
        )
        val groups = day.entries.filterIsInstance<DayEntry.Notifications>()
        assertEquals(3, groups.size, "the repeated hour is a group of its own")
        assertEquals(listOf(first, second, late), groups.map { it.start })
        assertTrue(late in fall)
        // a stay over the change is cut at the day's own midnight
        val stay = DayAssembler.assemble(DayInput(local = listOf(stay("s", fall.from - 3_600_000, fall.to + 3_600_000, "Home"))), fall, now = fall.to)
        val s = stay.entries.single() as DayEntry.Stay
        assertEquals(fall.from, s.start); assertEquals(fall.to, s.end)
    }

    @Test fun theSameMomentFallsOnTheDayOfTheZone() {
        val t = ZonedDateTime.of(2026, 12, 11, 2, 0, 0, 0, kolkata).toInstant().toEpochMilli() // 20:30 UTC on 10 December
        assertTrue(t in DayWindow(date, kolkata))
        assertFalse(t in DayWindow(date, ZoneId.of("UTC")))
        assertTrue(t in DayWindow(date.minusDays(1), ZoneId.of("UTC")))
        assertEquals(DayWindow(date, kolkata), DayWindow.of(t, kolkata))
        val day = DayAssembler.assemble(DayInput(items = listOf(item("n", t))), DayWindow(date.minusDays(1), ZoneId.of("UTC")), now = t)
        assertEquals(listOf("i:n"), day.entries.map { it.key })
    }

    @Test fun meetingsAllDayComeFirstAndKeepTheirAttendees() {
        val input = DayInput(
            events = listOf(
                EventRow(item("a", at(7, 0), ItemKind.EVENT, CaptureSource.CALENDAR, "Holiday", dueAt = w.from), w.from, w.to, true, "", emptyList(), emptyList()),
                EventRow(item("b", at(7, 0), ItemKind.EVENT, CaptureSource.CALENDAR, "Night shift", dueAt = w.from - 3_600_000), w.from - 3_600_000, at(2, 0), false, "", listOf("Ravi"), emptyList()),
            ),
            local = listOf(stay("h", w.from, at(8, 0), "Home")),
        )
        val day = DayAssembler.assemble(input, w, now = endOfDay)
        assertEquals(listOf("m:a", "s:h", "m:b", "g:${at(8, 0)}"), day.entries.map { it.key })
        val night = day.entries[2] as DayEntry.Meeting
        assertEquals(w.from, night.start, "begun the day before: from midnight")
        assertEquals(setOf("ravi"), night.people)
        assertTrue(night.startsBefore, "said to have begun the day before, as a stay is")
        assertFalse((day.entries[0] as DayEntry.Meeting).startsBefore)
        assertIs<DayEntry.Meeting>(day.entries.first())
    }

    /** An all-day event of [days] days from [first], as CalendarSync keeps it when synced in [synced]: the calendar's begin and local midnights. */
    private fun allDay(id: String, first: LocalDate, days: Long, synced: ZoneId, withBegin: Boolean = true): EventRow {
        val start = first.atStartOfDay(synced).toInstant().toEpochMilli()
        val end = first.plusDays(days).atStartOfDay(synced).toInstant().toEpochMilli()
        val begin = first.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
        return EventRow(
            item(id, at(7, 0, date.minusDays(30)), ItemKind.EVENT, CaptureSource.CALENDAR, id, dueAt = start), start, end, true, "", emptyList(), emptyList(),
            calendarBegin = if (withBegin) begin else null,
        )
    }

    /** The offsets from [first] of the days, of the five around it, on which [e] shows when seen in [zone]. */
    private fun shownOn(e: EventRow, first: LocalDate, zone: ZoneId): List<Long> = (-2L..3L).filter { d ->
        val win = DayWindow(first.plusDays(d), zone)
        DayAssembler.assemble(DayInput(events = listOf(e)), win, now = win.to + 1).entries.any { it.key == "m:${e.item.id}" }
    }

    @Test fun anAllDayEventKeepsItsDatesInAnotherZone() {
        val la = ZoneId.of("America/Los_Angeles")
        val pairs = listOf(
            kolkata to la, kolkata to ZoneId.of("Pacific/Honolulu"), la to kolkata, la to ZoneId.of("Pacific/Auckland"),
            ZoneId.of("Asia/Tokyo") to ZoneId.of("America/New_York"), kolkata to ZoneId.of("Europe/London"), kolkata to kolkata,
        )
        for ((synced, seen) in pairs) {
            assertEquals(listOf(0L), shownOn(allDay("hol", date, 1, synced), date, seen), "10 December only: synced in $synced, seen in $seen")
            assertEquals(listOf(0L, 1L), shownOn(allDay("trip", date, 2, synced), date, seen), "two days: synced in $synced, seen in $seen")
        }
        // across a change of clock time the stored length is 23 or 25 hours, still whole days
        val ny = ZoneId.of("America/New_York")
        assertEquals(listOf(0L, 1L), shownOn(allDay("dst", LocalDate.of(2026, 3, 8), 2, ny), LocalDate.of(2026, 3, 8), kolkata))
        val second = DayAssembler.assemble(DayInput(events = listOf(allDay("trip", date, 2, kolkata))), DayWindow(date.plusDays(1), la), 0)
            .entries.single() as DayEntry.Meeting
        assertTrue(second.startsBefore)
        // an older row without the calendar's begin: rounded to the nearest midnight, right while the zones are under 12 hours apart
        assertEquals(listOf(0L), shownOn(allDay("old", date, 1, kolkata, withBegin = false), date, ZoneId.of("Europe/London")))
        assertEquals(listOf(0L, 1L), shownOn(allDay("old2", date, 2, ny, withBegin = false), date, kolkata))
    }

    @Test fun somethingKeptAndDueOnTheSameDayShowsOnce() {
        val same = item("same", at(9, 0), dueAt = at(18, 0))
        val old = item("old", at(9, 0, date.minusDays(4)), dueAt = at(18, 0))
        val day = DayAssembler.assemble(DayInput(items = listOf(same), due = listOf(same, old)), w, now = endOfDay)
        assertEquals(listOf("i:same", "d:old"), day.entries.map { it.key })
    }

    @Test fun theGapsAtMidnightAreToldFromTheStaysOfTheNextDayAndTheDayBefore() {
        // the last stay of the day before ended at 23:30, this day's first begins at 00:40: 70 minutes on the way
        val stays = listOf(stay("a", at(0, 40), at(22, 0), "Home"))
        val before = at(23, 30, date.minusDays(1))
        val day = DayAssembler.assemble(DayInput(local = stays, stayBefore = before, stayAfter = at(0, 30, date.plusDays(1))), w, now = endOfDay + 1)
        val gaps = day.entries.filterIsInstance<DayEntry.Gap>()
        assertEquals(listOf(w.from, at(22, 0)), gaps.map { it.start })
        assertTrue(gaps.all { it.moving }, "both within 3 hours of a stay on the other side of midnight")
        // without a stay on the other side, or one too far, they are not known
        val far = DayAssembler.assemble(DayInput(local = stays, stayBefore = before - 4 * 3_600_000, stayAfter = null), w, now = endOfDay + 1)
        assertTrue(far.entries.filterIsInstance<DayEntry.Gap>().none { it.moving })
    }

    @Test fun notesWrittenOnTheDayPageAreApart() {
        val note = item("dn", at(12, 0), source = CaptureSource.DAY_PAGE)
        val day = DayAssembler.assemble(DayInput(items = listOf(note, item("n", at(10, 0)))), w, now = endOfDay)
        assertEquals(listOf("dn"), day.notes.map { it.id })
        assertEquals(listOf("i:n"), day.entries.map { it.key })
        assertFalse(day.isEmpty)
    }

    @Test fun aNoteIsKeptAtATimeOfItsDay() {
        val now = at(15, 20)
        val today = DayAssembler.note(date, kolkata, "  Lunch with the team  ", now)!!
        assertEquals(CaptureSource.DAY_PAGE, today.source)
        assertEquals(ItemKind.NOTE, today.kind)
        assertEquals("Lunch with the team", today.text)
        assertEquals(now, today.createdAt)
        assertEquals(DayAssembler.ACTOR, today.actor)
        val past = DayAssembler.note(date.minusDays(400), kolkata, "Diwali at home", now)!!
        assertEquals(at(12, 0, date.minusDays(400)), past.createdAt)
        assertNull(DayAssembler.note(date.plusDays(1), kolkata, "later", now), "no note about a day still to come")
        assertNull(DayAssembler.note(date, kolkata, "   ", now))
    }
}
