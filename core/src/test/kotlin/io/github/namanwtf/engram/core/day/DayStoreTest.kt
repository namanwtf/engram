package io.github.namanwtf.engram.core.day

import io.github.namanwtf.engram.core.JdbcSqlDb
import io.github.namanwtf.engram.core.calls.CallLogRow
import io.github.namanwtf.engram.core.calls.CallRules
import io.github.namanwtf.engram.core.db.Schema
import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.EventDetails
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.places.DetectedStay
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.store.LocalSources
import io.github.namanwtf.engram.core.store.PlaceLabel
import io.github.namanwtf.engram.core.store.StoreFixture
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The Day page over a real memory: every source of a day read through an index on time, and every correction made on the page going
 * through the store's own calls (so consent, audit and forget apply), showing at once.
 */
class DayStoreTest {
    private val date = LocalDate.of(2026, 12, 10) // the fixture's clock is 11 December, 10:00 in Kolkata

    private fun fixture() = StoreFixture().also {
        for (k in listOf(CallRules.CONSENT, LocalSources.CONSENT_PLACES, "notification", "notification:com.whatsapp", "screenshot", "calendar", "calendar:1")) {
            it.store.consents.set(k, true, "test")
        }
    }

    private fun StoreFixture.t(h: Int, m: Int = 0, d: LocalDate = date) = at(d.year, d.monthValue, d.dayOfMonth, h, m)

    private fun StoreFixture.id(c: NewCapture): String = (store.capture(c) as CaptureResult.Stored).itemId

    private fun StoreFixture.call(rowId: Long, name: String?, at: Long, type: Int = CallRules.TYPE_OUTGOING, s: Long = 240) =
        id(CallRules.capture(CallLogRow(rowId, "+91 98765 4321$rowId", name, type, at, s))!!)

    private fun StoreFixture.stay(from: Long, to: Long, lat: Double = 28.6139) = id(store.local.capture(DetectedStay(lat, 77.2090, 20.0, from, to, 6)))

    private fun StoreFixture.notification(text: String, sender: String, at: Long) = id(
        NewCapture(CaptureSource.NOTIFICATION, ItemKind.MESSAGE, text, sender, at, direction = Direction.INCOMING, sender = sender, app = "com.whatsapp", thread = sender,
            sourceKey = "notification:com.whatsapp:$at"),
    )

    private fun StoreFixture.event(title: String, start: Long, end: Long, attendees: List<String>) = id(
        NewCapture(CaptureSource.CALENDAR, ItemKind.EVENT, title, title, createdAt = clock - 30L * 86_400_000, dueAt = start, actor = "calendar",
            sourceKey = "calendar:1:$start", event = EventDetails("1", start, start, end, attendees = attendees)),
    )

    /** One of everything on 10 December. */
    private fun StoreFixture.fullDay(): Map<String, String> = mapOf(
        "home" to stay(t(0) - 6 * 3_600_000, t(8, 40)),
        "work" to stay(t(9, 0), t(18, 0), lat = 28.6339),
        "asha" to call(1, "Asha Rao", t(9, 30)),
        "missed" to call(2, null, t(11, 0), CallRules.TYPE_MISSED, 0),
        "standup" to event("Standup", t(10, 0), t(10, 30), listOf("Ravi Kumar", "meera@example.com")),
        "msg" to notification("Are we still on for lunch?", "Ravi Kumar", t(12, 5)),
        "msg2" to notification("Yes, 1pm", "Meera", t(12, 20)),
        "shot" to id(NewCapture(CaptureSource.SCREENSHOT, ItemKind.SCREENSHOT, "", createdAt = t(13, 0), attachments = listOf(NewAttachment("image", "image/png", byteArrayOf(1, 2, 3))))),
        "promise" to id(NewCapture(CaptureSource.MANUAL, ItemKind.NOTE, "I'll send the deck to Ravi tomorrow", createdAt = t(15, 0))),
        "older" to id(NewCapture(CaptureSource.MANUAL, ItemKind.NOTE, "Pay the electricity bill", createdAt = t(9, 0, date.minusDays(20)), dueAt = t(19, 0))),
        "remind" to id(NewCapture(CaptureSource.MANUAL, ItemKind.NOTE, "Call the plumber", createdAt = t(9, 0, date.minusDays(2)))),
    )

    @Test fun everySourceOfADayIsOnThePage() {
        val f = fixture()
        val ids = f.fullDay()
        val day = DayAssembler(f.store).day(date, reminders = mapOf(ids.getValue("remind") to f.t(18, 0), "gone" to f.t(18, 0)))
        val keys = day.entries.map { it.key }.toSet()
        for (k in listOf("s:${ids["home"]}", "s:${ids["work"]}", "c:${ids["asha"]}", "c:${ids["missed"]}", "m:${ids["standup"]}", "i:${ids["shot"]}",
            "r:${ids["remind"]}", "d:${ids["older"]}")) assertTrue(k in keys, "$k in $keys")
        assertEquals(day.entries.map { it.start }.sorted(), day.entries.map { it.start })
        val group = day.entries.filterIsInstance<DayEntry.Notifications>().single()
        assertEquals(2, group.count); assertEquals(listOf("Ravi Kumar", "Meera"), group.senders)
        val meeting = day.entries.filterIsInstance<DayEntry.Meeting>().single()
        assertEquals(listOf("Ravi Kumar", "meera@example.com"), meeting.attendees)
        assertTrue("ravi kumar" in meeting.people)
        val shot = day.entries.filterIsInstance<DayEntry.Capture>().first { it.item.id == ids["shot"] }
        assertEquals(1, shot.item.attachments.size, "the picture is there to show a preview")
        val promise = day.entries.filterIsInstance<DayEntry.Promise>().single()
        assertTrue(promise.made && promise.mine)
        assertTrue(day.people.any { it.name == "Ravi Kumar" && it.entityId != null })
        assertTrue(day.people.any { it.name == "Asha Rao" && it.entityId == null }, "a name only on a call joins no people graph (D142)")
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM entities WHERE name = 'Asha Rao'"))
        val s = day.summary
        assertEquals(listOf("Asha Rao", "Ravi Kumar"), s.met)
        assertEquals(2, s.calls); assertEquals(1, s.missedCalls); assertEquals(1, s.promises)
        assertEquals("At 2 places. Met Asha Rao and Ravi Kumar. 2 calls, 1 missed. 1 promise.", s.sentence())
        // the day before and after hold none of it, but a stay that crosses midnight
        val before = DayAssembler(f.store).day(date.minusDays(1))
        assertEquals(listOf("s:${ids["home"]}"), before.entries.filterIsInstance<DayEntry.Stay>().map { it.key })
        assertTrue(DayAssembler(f.store).day(date.plusDays(1)).entries.none { it is DayEntry.Call || it is DayEntry.Capture })
    }

    @Test fun correctionsOnThePageGoThroughTheStoreAndShowAtOnce() {
        val f = fixture()
        val ids = f.fullDay()
        val days = DayAssembler(f.store)

        // name the place of a stay, then rename it
        val place = f.store.local.nameFromStay(ids.getValue("work"), "Work", PlaceLabel.WORK)
        assertNotNull(place)
        assertEquals("Work", (days.day(date).entries.first { it.key == "s:${ids["work"]}" } as DayEntry.Stay).stay.placeName)
        assertTrue(f.store.local.rename(place.id, "Office"))
        assertTrue(days.day(date).summary.places == listOf("Office"))

        // who a call was with
        assertTrue(f.store.local.correctCallName(ids.getValue("missed"), "Plumber"))
        assertEquals("Plumber", (days.day(date).entries.first { it.key == "c:${ids["missed"]}" } as DayEntry.Call).call.name)

        // an item's title and summary
        f.store.updateItem(ids.getValue("shot"), title = "Flight booking", summary = "Delhi to Pune")
        val shot = (days.day(date).entries.first { it.key == "i:${ids["shot"]}" } as DayEntry.Capture).item
        assertEquals("Flight booking", shot.title); assertEquals("Delhi to Pune", shot.summary)

        // "Not part of my day": forgotten like any item, nothing of it left on the page
        f.store.forgetter.forgetItem(ids.getValue("shot"))
        assertTrue(days.day(date).entries.none { it.key == "i:${ids["shot"]}" })
        assertEquals(0, f.db.count("SELECT COUNT(*) FROM attachments WHERE item_id = ?", listOf(ids.getValue("shot"))))

        // a note about the day: a typed note from the Day page, under the typed notes' switch, at noon of that day
        val note = DayAssembler.note(date, f.zone, "Long day, good standup", f.clock)!!
        val noteId = f.id(note)
        val withNote = days.day(date)
        assertEquals(listOf(noteId), withNote.notes.map { it.id })
        assertEquals(CaptureSource.DAY_PAGE, f.store.getItem(noteId)!!.source)
        assertEquals(f.t(12, 0), f.store.getItem(noteId)!!.createdAt)
        assertTrue(f.store.audit.list().any { it.actor == DayAssembler.ACTOR && it.action == "write" })
        f.store.consents.set(CaptureSource.MANUAL.wire, false)
        assertIs<CaptureResult.Refused>(f.store.capture(note.copy(text = "another")), "typed notes switched off: no day notes either")
        f.store.consents.set(CaptureSource.MANUAL.wire, true)

        // delete an hour of places and calls (part 3's delete): the 9:00 hour
        val from = f.t(9, 0); val to = f.t(10, 0)
        f.store.local.forgetBetween(CaptureSource.CALL_LOG, from, to)
        f.store.local.forgetBetween(CaptureSource.PLACES, from, to)
        val after = days.day(date)
        assertTrue(after.entries.none { it.key == "c:${ids["asha"]}" }, "the 9:30 call is gone")
        val work = after.entries.filterIsInstance<DayEntry.Stay>().first { it.stay.placeName == "Office" }
        assertEquals(to, work.start, "the stay keeps the time after the hour")
        assertTrue(after.entries.any { it.key == "c:${ids["missed"]}" }, "the 11:00 call stays")
    }

    @Test fun eachSourceOfADayIsReadThroughAnIndexOnTime() {
        val f = fixture()
        for (q in DayAssembler.TIMED_QUERIES) {
            val plan = f.db.query("EXPLAIN QUERY PLAN $q", listOf(1L, 2L)) { it.getString(3) }
            // the table read by time is searched with an index; any other table is reached by its key or an index on the item
            assertTrue(plan.none { it.startsWith("SCAN ") && !it.contains("INDEX") }, "$q\n${plan.joinToString("\n")}")
            assertTrue(plan.any { "items_created" in it || "items_due" in it || "commitments_due" in it }, "$q\n${plan.joinToString("\n")}")
        }
        for (q in listOf(DayAssembler.Q_STAY_BEFORE, DayAssembler.Q_STAY_AFTER)) {
            val plan = f.db.query("EXPLAIN QUERY PLAN $q", List(q.count { it == '?' }) { it + 1L }) { it.getString(3) }
            assertTrue(plan.none { it.startsWith("SCAN ") && !it.contains("INDEX") }, "$q\n${plan.joinToString("\n")}")
            assertTrue(plan.any { "stays_arrived" in it }, "$q\n${plan.joinToString("\n")}")
        }
        for ((q, args) in listOf(DayAssembler.Q_PEOPLE_OF to listOf("a", "b"), DayAssembler.Q_EVENT_FACTS to listOf("a", "b", "source:calendar"))) {
            val plan = f.db.query("EXPLAIN QUERY PLAN ${q.replace("%IDS%", "?,?")}", args) { it.getString(3) }
            assertTrue(plan.none { it.startsWith("SCAN ") && !it.contains("INDEX") }, "$q\n${plan.joinToString("\n")}")
        }
    }

    @Test fun aPromiseMadeOnAnEarlierDayKeepsItsPeopleOnTheDayItIsDue() {
        val f = fixture()
        f.fullDay()
        // made to no one known: its people are only those its item names
        f.db.execute("UPDATE commitments SET entity_id = NULL")
        val days = DayAssembler(f.store)
        val made = days.day(date).entries.filterIsInstance<DayEntry.Promise>().single()
        assertNull(made.toName)
        assertTrue(made.people.isNotEmpty(), "the promise's item names Ravi")
        val due = days.day(date.plusDays(1)).entries.filterIsInstance<DayEntry.Promise>().single()
        assertTrue(due.due && !due.made)
        assertEquals(made.people, due.people)
        for (who in due.people) assertTrue(days.day(date.plusDays(1), person = who).entries.any { it.key == due.key }, "filtered to $who")
    }

    @Test fun anAllDayEventSyncedInIndiaIsOnItsDateInCalifornia() {
        val f = fixture()
        val utc = java.time.ZoneOffset.UTC
        val begin = date.atStartOfDay(utc).toInstant().toEpochMilli()
        val instance = io.github.namanwtf.engram.core.store.CalendarInstance("1", 7, begin, date.plusDays(1).atStartOfDay(utc).toInstant().toEpochMilli(), true, "Holiday")
        val id = f.id(io.github.namanwtf.engram.core.store.CalendarMapping.toCapture(instance, f.clock, f.store.zone))
        val la = java.time.ZoneId.of("America/Los_Angeles")
        val shown = (-1L..1L).filter { d -> DayAssembler(f.store).day(date.plusDays(d), la).entries.any { it.key == "m:$id" } }
        assertEquals(listOf(0L), shown)
    }

    @Test fun aReminderOfAnItemPutAwayIsNotPartOfTheDay() {
        val f = fixture()
        val ids = f.fullDay()
        val remind = ids.getValue("remind")
        val reminders = mapOf(remind to f.t(18, 0))
        assertTrue(DayAssembler(f.store).day(date, reminders = reminders).entries.any { it.key == "r:$remind" })
        f.db.execute("UPDATE items SET state = 'archived' WHERE id = ?", listOf(remind))
        assertTrue(DayAssembler(f.store).day(date, reminders = reminders).entries.none { it.key == "r:$remind" })
    }

    @Test fun theGapsAtMidnightSeeTheStaysAcrossIt() {
        val f = fixture()
        f.stay(f.t(14, 0, date.minusDays(1)), f.t(23, 30, date.minusDays(1)))
        f.stay(f.t(0, 40), f.t(22, 0))
        f.stay(f.t(0, 30, date.plusDays(1)), f.t(8, 0, date.plusDays(1)))
        val gaps = DayAssembler(f.store).day(date).entries.filterIsInstance<DayEntry.Gap>()
        assertEquals(2, gaps.size)
        assertTrue(gaps.all { it.moving }, "$gaps")
    }

    @Test fun aMemoryFromAnEarlierBuildGetsTheIndexesAtItsNextOpen() {
        val f = fixture()
        f.db.execute("DROP INDEX items_due"); f.db.execute("DROP INDEX commitments_due")
        Schema.migrate(f.db)
        val names = f.db.query("SELECT name FROM sqlite_master WHERE type = 'index'") { it.getString(0) }
        assertTrue(names.containsAll(listOf("items_due", "commitments_due")))
        assertEquals(Schema.VERSION, f.db.queryOne("PRAGMA user_version") { it.getInt(0) }, "an index needs no new schema version")
        assertNull(Schema.migrate(JdbcSqlDb.migrated())) // twice on a new one is fine
    }

    @Test fun anIndexThatCannotBeMadeNeverStopsTheMemoryFromOpening() {
        val f = fixture()
        f.db.execute("DROP INDEX items_due"); f.db.execute("DROP INDEX commitments_due")
        // as a full phone would: the second statement fails, and the first is rolled back with it
        val failing = "CREATE INDEX IF NOT EXISTS items_due ON items(due_at) WHERE due_at IS NOT NULL;\nCREATE INDEX IF NOT EXISTS broken ON no_such_table(x);"
        val failure = Schema.migrate(f.db, failing)
        assertNotNull(failure)
        val names = f.db.query("SELECT name FROM sqlite_master WHERE type = 'index'") { it.getString(0) }
        assertFalse("items_due" in names)
        assertEquals(Schema.VERSION, f.db.queryOne("PRAGMA user_version") { it.getInt(0) })
        // the memory still works, and the page reads its day without the indexes
        f.fullDay()
        assertTrue(DayAssembler(f.store).day(date).entries.isNotEmpty())
        // the next open makes them
        assertNull(Schema.migrate(f.db))
        assertTrue(f.db.query("SELECT name FROM sqlite_master WHERE type = 'index'") { it.getString(0) }.containsAll(listOf("items_due", "commitments_due")))
    }

    @Test fun thePageKeepsNothing() {
        val f = fixture()
        f.fullDay()
        val tables = f.db.query("SELECT name FROM sqlite_master WHERE type = 'table'") { it.getString(0) }
        val counts = tables.filter { !it.startsWith("items_fts") }.associateWith { f.db.count("SELECT COUNT(*) FROM $it") }
        val days = DayAssembler(f.store)
        repeat(3) { days.day(date.minusDays(it.toLong())) }
        days.day(date, person = "ravi kumar")
        assertEquals(counts, tables.filter { !it.startsWith("items_fts") }.associateWith { f.db.count("SELECT COUNT(*) FROM $it") }, "reading a day writes nothing")
        assertFalse(f.store.forgetter.compactionPending())
    }
}
