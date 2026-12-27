package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.Sensitivity
import kotlin.test.Test
import kotlin.test.assertEquals

/** The read behind the Home "Today" card (D454): [MemoryStore.eventsBetween]. */
class EventsTodayTest {
    private fun fixture(): StoreFixture = StoreFixture().also {
        it.store.consents.set("calendar", true)
        it.store.consents.set("calendar:1", true)
    }

    private fun StoreFixture.event(title: String, y: Int, mo: Int, d: Int, h: Int, id: Long, allDay: Boolean = false) =
        CalendarInstance("1", id, at(y, mo, d, h), at(y, mo, d, h) + 3_600_000L, allDay, title)

    private fun StoreFixture.syncAll(vararg i: CalendarInstance) =
        CalendarSync(store).sync(i.toList(), setOf("1"), at(2026, 12, 10, 0, 0), at(2026, 12, 10, 0, 0) + 40L * 86_400_000L)

    @Test fun returnsTodaysEventsEarliestFirstAndNothingFromOtherDays() {
        val f = fixture()
        f.syncAll(
            f.event("Afternoon review", 2026, 12, 12, 15, id = 1),
            f.event("Morning standup", 2026, 12, 12, 9, id = 2),
            f.event("Tomorrow kickoff", 2026, 12, 13, 10, id = 3),
            f.event("Yesterday retro", 2026, 12, 11, 16, id = 4),
        )
        val start = f.at(2026, 12, 12, 0, 0)
        val end = f.at(2026, 12, 13, 0, 0)
        val titles = f.store.eventsBetween(start, end, 10).map { it.title }
        assertEquals(listOf("Morning standup", "Afternoon review"), titles, "only today's events, earliest first")
    }

    @Test fun theWindowIncludesStartOfDayAndExcludesTheNextMidnight() {
        val f = fixture()
        f.syncAll(
            f.event("Midnight today", 2026, 12, 12, 0, id = 1),
            f.event("Next midnight", 2026, 12, 13, 0, id = 2),
        )
        val got = f.store.eventsBetween(f.at(2026, 12, 12, 0, 0), f.at(2026, 12, 13, 0, 0), 10).map { it.title }
        // the window is [startOfToday, endOfToday): midnight today is in, the next midnight is out
        assertEquals(listOf("Midnight today"), got)
    }

    @Test fun leavesOutSensitiveEventsAndNonEvents() {
        val f = fixture()
        f.syncAll(
            f.event("Team lunch", 2026, 12, 12, 12, id = 1),
            f.event("Private appointment", 2026, 12, 12, 14, id = 2),
        )
        // a non-event WITH a due time inside today's window must still be excluded by the kind filter (not merely by due_at)
        f.store.capture(NewCapture(CaptureSource.MANUAL, ItemKind.NOTE, "Pay the rent", createdAt = f.at(2026, 12, 12, 8), dueAt = f.at(2026, 12, 12, 8)))
        val priv = f.store.items(source = CaptureSource.CALENDAR).single { it.title == "Private appointment" }
        f.store.updateItem(priv.id, sensitivity = Sensitivity.SENSITIVE)

        val got = f.store.eventsBetween(f.at(2026, 12, 12, 0, 0), f.at(2026, 12, 13, 0, 0), 10).map { it.title }
        assertEquals(listOf("Team lunch"), got, "sensitive events and non-events (even with a due time) are left out")
    }

    @Test fun honoursTheLimit() {
        val f = fixture()
        f.syncAll(
            f.event("One", 2026, 12, 12, 9, id = 1),
            f.event("Two", 2026, 12, 12, 11, id = 2),
            f.event("Three", 2026, 12, 12, 13, id = 3),
        )
        val got = f.store.eventsBetween(f.at(2026, 12, 12, 0, 0), f.at(2026, 12, 13, 0, 0), 2).map { it.title }
        assertEquals(listOf("One", "Two"), got)
    }

    @Test fun aForgottenEventLeavesTheCard() {
        val f = fixture()
        f.syncAll(
            f.event("Keep", 2026, 12, 12, 9, id = 1),
            f.event("Drop", 2026, 12, 12, 11, id = 2),
        )
        val drop = f.store.items(source = CaptureSource.CALENDAR).single { it.title == "Drop" }
        f.store.forgetter.forgetItem(drop.id)
        val got = f.store.eventsBetween(f.at(2026, 12, 12, 0, 0), f.at(2026, 12, 13, 0, 0), 10).map { it.title }
        assertEquals(listOf("Keep"), got)
    }
}
