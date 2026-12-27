package io.github.namanwtf.engram.core.nudge

import io.github.namanwtf.engram.core.store.CalendarInstance
import io.github.namanwtf.engram.core.store.CalendarSync
import io.github.namanwtf.engram.core.store.StoreFixture
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The worker that turns upcoming calendar events into recorded reminders (spec 5, 6). */
class NudgeWorkerTest {
    private val f = StoreFixture().also { it.store.consents.set("calendar", true); it.store.consents.set("calendar:1", true) }
    private val worker = NudgeWorker(f.store)

    private val from = f.at(2026, 12, 1, 0, 0)
    private val to = f.at(2027, 1, 1, 0, 0)

    private fun event(id: Long, y: Int, mo: Int, d: Int, h: Int, title: String = "Meeting") =
        CalendarInstance("1", id, f.at(y, mo, d, h), f.at(y, mo, d, h) + 3_600_000L, false, title)

    private fun sync(vararg i: CalendarInstance) =
        CalendarSync(f.store).sync(i.toList(), setOf("1"), f.at(2026, 12, 1, 0, 0), f.at(2026, 12, 1, 0, 0) + 60L * 86_400_000L)

    @Test fun eachUpcomingEventBecomesAPendingReminderWithAMatchingId() {
        sync(event(10, 2026, 12, 12, 9), event(11, 2026, 12, 20, 14))
        val plan = worker.workOut(from, to)
        assertEquals(2, plan.size)
        assertTrue(plan.all { it.verdict == NudgeVerdict.POST && it.kind == "event" && it.exempt })
        // each reminder carries the shared signal id, and now sits pending in the store under its own nudge id
        val wantSignals = f.store.eventsBetween(from, to, 500).map { Signals.id(it.id, "event", Signals.dayOf(it.dueAt!!)) }.toSet()
        assertEquals(wantSignals, plan.map { it.signalId }.toSet())
        for (n in plan) {
            val row = f.store.nudges.get(n.id)
            assertNotNull(row, "a reminder was recorded under ${n.id}")
            assertEquals(NudgeState.PENDING, row.state)
            assertEquals(n.signalId, row.signalId)
            assertEquals(n.occurrenceDay, row.occurrenceDay)
            assertEquals(n.at, row.at)
        }
    }

    @Test fun eventsOutsideTheWindowAreLeftOut() {
        sync(event(10, 2026, 12, 12, 9), event(20, 2027, 1, 15, 9)) // the second is synced but past the workOut window
        val plan = worker.workOut(from, to)
        assertEquals(1, plan.size)
    }

    @Test fun runningAgainOverTheSameWindowKeepsTheOneRecord() {
        sync(event(10, 2026, 12, 12, 9))
        val first = worker.workOut(from, to).single()
        val second = worker.workOut(from, to).single()
        assertEquals(first.id, second.id)
        assertEquals(NudgeState.PENDING, f.store.nudges.get(first.id)!!.state) // still one, untouched
    }

    @Test fun manyMeetingsAllPostDespiteTheDailyCapBecauseEventsAreExempt() {
        sync(*(1..8L).map { event(it, 2026, 12, 12, (8 + it).toInt()) }.toTypedArray())
        val plan = worker.workOut(from, to, cap = 4)
        assertEquals(8, plan.size)
        assertTrue(plan.all { it.verdict == NudgeVerdict.POST }, "a meeting is never held by the cap (6.6)")
    }

    @Test fun aKindTurnedOffYieldsNothing() {
        sync(event(10, 2026, 12, 12, 9))
        assertTrue(worker.workOut(from, to, kindsOff = setOf("event")).isEmpty())
    }
}
