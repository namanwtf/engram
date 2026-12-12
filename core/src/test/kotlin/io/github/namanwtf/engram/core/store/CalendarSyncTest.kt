package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.extract.BookingAttrs
import io.github.namanwtf.engram.core.extract.EventAttrs
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.CardKind
import io.github.namanwtf.engram.core.model.ItemKind
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CalendarSyncTest {
    private fun fixture(): StoreFixture = StoreFixture().also {
        it.store.consents.set("calendar", true)
        it.store.consents.set("calendar:1", true)
    }

    private fun StoreFixture.window() = at(2026, 12, 11, 0, 0) to at(2026, 12, 11, 0, 0) + 30L * 86_400_000L

    private fun StoreFixture.meeting(title: String = "Design review", h: Int = 15, location: String = "Room 4, Koramangala office", cal: String = "1", id: Long = 7) =
        CalendarInstance(cal, id, at(2026, 12, 12, h), at(2026, 12, 12, h + 1), false, title, location, "Bring the deck", listOf("Asha Sharma", "ravi@example.org"))

    private fun StoreFixture.sync(vararg i: CalendarInstance, read: Set<String> = setOf("1")): CalendarSyncReport {
        val (from, to) = window()
        return CalendarSync(store).sync(i.toList(), read, from, to)
    }

    private fun StoreFixture.calendarItems() = store.items(source = CaptureSource.CALENDAR)

    @Test fun anInstanceBecomesAnEventItemWithItsFacts() {
        val f = fixture()
        val m = f.meeting()
        val c = CalendarMapping.toCapture(m, f.clock, f.zone)
        assertEquals(ItemKind.EVENT, c.kind)
        assertEquals("Design review", c.title)
        assertEquals(m.begin, c.dueAt)
        assertEquals("calendar:1:7:${m.begin}", c.sourceKey)
        assertTrue("Room 4" in c.text && "Asha Sharma" in c.text && "Bring the deck" in c.text)

        assertEquals(CalendarSyncReport(added = 1), f.sync(m))
        val item = f.calendarItems().single()
        assertEquals(m.begin, item.dueAt)
        val fact = f.store.graph.extractionsOf(item.id).single { it.extractor == MemoryStore.SOURCE_CALENDAR }
        assertEquals("booking", fact.kind)
        assertEquals(m.begin.toString(), fact.attrs[BookingAttrs.START])
        assertEquals(m.end.toString(), fact.attrs[EventAttrs.END])
        assertEquals("Room 4, Koramangala office", fact.attrs[EventAttrs.LOCATION])
        assertEquals("Asha Sharma; ravi@example.org", fact.attrs[EventAttrs.ATTENDEES])
        // a named attendee is a person, an address alone is not
        assertTrue("Asha Sharma" in item.people)
        assertTrue(item.people.none { '@' in it })
        // the facts survive the rules running again
        f.store.analyze(item.id)
        assertNotNull(f.store.graph.extractionsOf(item.id).singleOrNull { it.extractor == MemoryStore.SOURCE_CALENDAR })
    }

    @Test fun allDayEventsStartAtLocalMidnight() {
        val f = fixture()
        val utcMidnight = LocalDate.of(2026, 12, 14).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val i = CalendarInstance("1", 9, utcMidnight, utcMidnight + 86_400_000L, true, "Diwali leave")
        val c = CalendarMapping.toCapture(i, f.clock, f.zone)
        assertEquals(f.at(2026, 12, 14, 0, 0), c.dueAt)
        assertEquals(f.at(2026, 12, 15, 0, 0), c.event!!.end)
    }

    @Test fun reImportUpdatesTheSameItemAndAnUnchangedOneDoesNothing() {
        val f = fixture()
        f.sync(f.meeting())
        val id = f.calendarItems().single().id
        val events = f.db.count("SELECT COUNT(*) FROM events")
        assertEquals(CalendarSyncReport(unchanged = 1), f.sync(f.meeting()))
        assertEquals(events, f.db.count("SELECT COUNT(*) FROM events"), "an unchanged re-import writes nothing")

        assertEquals(CalendarSyncReport(updated = 1), f.sync(f.meeting(title = "Design review (moved to Room 9)", location = "Room 9")))
        val item = f.calendarItems().single()
        assertEquals(id, item.id)
        assertEquals("Design review (moved to Room 9)", item.title)
        assertEquals("Room 9", f.store.graph.extractionsOf(id).single { it.extractor == MemoryStore.SOURCE_CALENDAR }.attrs[EventAttrs.LOCATION])
        assertEquals(1, f.store.search.search("Room 9").size)
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM items_fts WHERE items_fts MATCH ?", listOf("Koramangala")), "the old text left the index")
        assertEquals(1, f.db.count("SELECT COUNT(*) FROM events WHERE kind = 'update'"))
    }

    @Test fun removedEventsDisappearAndOthersStay() {
        val f = fixture()
        val keep = f.meeting(title = "Standup", h = 9, id = 1)
        val gone = f.meeting(title = "Cancelled lunch", h = 13, id = 2)
        f.sync(keep, gone)
        assertEquals(2, f.calendarItems().size)
        // a past event outside the window, and one of a calendar that was not read this time, are left alone
        f.store.consents.set("calendar:2", true)
        CalendarSync(f.store).sync(listOf(f.meeting(title = "Other calendar", cal = "2", id = 3)), setOf("2"), f.window().first, f.window().second)
        val past = CalendarInstance("1", 4, f.at(2026, 12, 1, 10), f.at(2026, 12, 1, 11), false, "Last week")
        CalendarSync(f.store).sync(listOf(past), setOf("1"), f.at(2026, 11, 25, 0, 0), f.at(2026, 12, 5, 0, 0))

        val r = f.sync(keep)
        assertEquals(1, r.removed)
        val titles = f.calendarItems().map { it.title }.toSet()
        assertEquals(setOf("Standup", "Other calendar", "Last week"), titles)
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM items_fts WHERE items_fts MATCH ?", listOf("Cancelled")))
    }

    @Test fun aCalendarThatIsOffIsNotReadAndNotEmptied() {
        val f = fixture()
        f.sync(f.meeting())
        f.store.consents.set("calendar:1", false)
        assertEquals(CalendarSyncReport(refused = 1), f.sync(f.meeting(title = "New title")))
        assertEquals("Design review", f.calendarItems().single().title)
        // switching the source off refuses everything
        f.store.consents.set("calendar:1", true)
        f.store.consents.set("calendar", false)
        assertEquals(CalendarSyncReport(refused = 1), f.sync(f.meeting(title = "New title")))
        assertEquals(1, f.calendarItems().size)
        // a calendar never switched on is off
        f.store.consents.set("calendar", true)
        assertEquals(CalendarSyncReport(refused = 1), f.sync(f.meeting(cal = "5"), read = setOf("5")))
    }

    @Test fun eventsWithAPlaceMakeTravelCardsAndAllAreOnToday() {
        val f = fixture()
        f.sync(f.meeting(), f.meeting(title = "Online sync", location = "", id = 8, h = 17))
        val travel = f.store.cards.list().filter { it.kind == CardKind.TRAVEL }
        assertEquals(listOf("Design review"), travel.map { it.title })
        assertTrue(travel.single().actions.none { it.id == "add_to_calendar" }, "it is in the calendar already")
        assertTrue("calendar" in travel.single().reason)
        // Today lists items by their due time: both are there
        val due = f.db.query("SELECT title FROM items WHERE due_at IS NOT NULL ORDER BY due_at") { it.getString(0) }
        assertEquals(listOf("Design review", "Online sync"), due)
    }

    @Test fun forgettingTheCalendarSourceDeletesEverythingItMade() {
        val f = fixture()
        val note = f.note("lunch with Asha Sharma next week")
        f.sync(f.meeting(), f.meeting(title = "Dentist", location = "Indiranagar clinic", id = 9, h = 11))
        f.store.cards.refresh()
        val ids = f.calendarItems().map { it.id }
        assertEquals(2, ids.size)
        assertTrue(f.store.cards.list().any { it.sourceRef in ids })

        val r = f.store.forgetter.forgetSource(CaptureSource.CALENDAR)
        assertEquals(2, r.items)
        for (id in ids) {
            assertNull(f.store.getItem(id))
            for (t in listOf("extractions", "cards", "embeddings", "links", "commitments")) assertEquals(0, f.db.count("SELECT COUNT(*) FROM $t WHERE item_id = ?", listOf(id)), t)
            assertEquals(0, f.db.count("SELECT COUNT(*) FROM events WHERE item_id = ?", listOf(id)))
        }
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM items_fts WHERE items_fts MATCH ?", listOf("\"Koramangala\"")))
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM items WHERE source = 'calendar'"))
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM items_fts WHERE items_fts MATCH ?", listOf("Dentist")))
        assertNotNull(f.store.getItem(note), "other sources stay")
        assertTrue(f.store.graph.entities().any { it.name == "Asha Sharma" }, "still named in the note")
        // the next sync brings them back only because the calendar is still on: forgetting is not switching off
        assertEquals(2, f.sync(f.meeting(), f.meeting(title = "Dentist", location = "Indiranagar clinic", id = 9, h = 11)).added)
    }

    @Test fun lastCapturedIsKeptPerSourceAndPerCalendar() {
        val f = fixture()
        f.sync(f.meeting())
        f.clock += 60_000
        f.note("a typed note")
        val last = f.store.lastCaptured()
        assertEquals(f.clock - 60_000, last["calendar"])
        assertEquals(f.clock - 60_000, last["calendar:1"])
        assertEquals(f.clock, last["manual"])
        assertNull(last["screenshot"])
    }
}
