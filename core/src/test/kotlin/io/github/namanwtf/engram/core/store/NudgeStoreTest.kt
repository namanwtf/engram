package io.github.namanwtf.engram.core.store

import io.github.namanwtf.engram.core.nudge.NudgeOutcome
import io.github.namanwtf.engram.core.nudge.NudgeState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** D458, spec sections 5, 6.6 and 6.9: the store of reminders Engram worked out and what became of them. */
class NudgeStoreTest {
    private val f = StoreFixture()
    private val day = 20_800L

    private fun rec(id: String, kind: String = "birthday", at: Long = f.clock) = f.store.nudges.record(id, "sg_$id", kind, day, at)
    private fun end(id: String, outcome: NudgeOutcome, at: Long) = f.store.nudges.markEnded(id, outcome, at)

    @Test fun recordThenReadItBack() {
        assertTrue(rec("n_1", at = 5_000L))
        val n = assertNotNull(f.store.nudges.get("n_1"))
        assertEquals("n_1", n.id)
        assertEquals("sg_n_1", n.signalId)
        assertEquals("birthday", n.kind)
        assertEquals(day, n.occurrenceDay)
        assertEquals(5_000L, n.at)
        assertEquals(NudgeState.PENDING, n.state)
        assertNull(n.outcome)
        assertNull(n.postedAt)
        assertNull(n.answeredAt)
    }

    @Test fun recordingTheSameIdAgainChangesNothing() {
        assertTrue(rec("n_1", at = 5_000L))
        assertFalse(rec("n_1", at = 9_000L), "the stable id means one reminder is one row")
        assertEquals(5_000L, f.store.nudges.get("n_1")!!.at, "the first write stands")
    }

    @Test fun missingIsNull() = assertNull(f.store.nudges.get("n_nope"))

    @Test fun markPreparedStoresAtomsPreparedId() {
        rec("n_1"); f.store.nudges.markPosted("n_1", 100L)
        assertTrue(f.store.nudges.markPrepared("n_1", "p-1"))
        assertEquals("p-1", f.store.nudges.get("n_1")!!.preparedId)
    }

    @Test fun markPreparedDoesNothingOnceEnded() {
        rec("n_1"); end("n_1", NudgeOutcome.TAP, 100L)
        assertFalse(f.store.nudges.markPrepared("n_1", "p-1"), "an ended reminder is not prepared afresh")
        assertNull(f.store.nudges.get("n_1")!!.preparedId)
    }

    @Test fun markHandedOverStoresTaskIdAndRetryAt() {
        rec("n_1"); f.store.nudges.markPosted("n_1", 100L)
        assertTrue(f.store.nudges.markHandedOver("n_1", "t-1", 500L))
        val n = f.store.nudges.get("n_1")!!
        assertEquals("t-1", n.taskId)
        assertEquals(500L, n.retryAt)
    }

    @Test fun markHandedOverCarriesEitherFieldAlone() {
        rec("n_1")
        assertTrue(f.store.nudges.markHandedOver("n_1", "t-1", null), "a started task with no retry")
        assertEquals("t-1", f.store.nudges.get("n_1")!!.taskId)
        assertNull(f.store.nudges.get("n_1")!!.retryAt)
        assertTrue(f.store.nudges.markHandedOver("n_1", null, 900L), "an early failure asks to retry")
        assertEquals(900L, f.store.nudges.get("n_1")!!.retryAt)
    }

    @Test fun markHandedOverDoesNothingOnceEnded() {
        rec("n_1"); end("n_1", NudgeOutcome.TAP, 100L)
        assertFalse(f.store.nudges.markHandedOver("n_1", "t-1", null))
        assertNull(f.store.nudges.get("n_1")!!.taskId)
    }

    @Test fun postedOnceKeepsTheFirstTime() {
        rec("n_1")
        assertTrue(f.store.nudges.markPosted("n_1", 100L))
        assertFalse(f.store.nudges.markPosted("n_1", 200L), "posting twice does nothing")
        val n = f.store.nudges.get("n_1")!!
        assertEquals(NudgeState.POSTED, n.state)
        assertEquals(100L, n.postedAt)
    }

    @Test fun theFirstEndingWins() {
        rec("n_1"); f.store.nudges.markPosted("n_1", 100L)
        assertTrue(end("n_1", NudgeOutcome.TAP, 150L), "the tap ends it")
        assertFalse(end("n_1", NudgeOutcome.SWIPE, 200L), "a later swipe cannot undo the tap")
        val n = f.store.nudges.get("n_1")!!
        assertEquals(NudgeState.ENDED, n.state)
        assertEquals(NudgeOutcome.TAP, n.outcome)
        assertEquals(150L, n.answeredAt)
    }

    @Test fun anEndedNudgeCannotBePostedAgain() {
        rec("n_1"); end("n_1", NudgeOutcome.TAP, 150L)
        assertFalse(f.store.nudges.markPosted("n_1", 300L), "an ended reminder is not posted afresh")
        assertEquals(NudgeState.ENDED, f.store.nudges.get("n_1")!!.state)
    }

    @Test fun aSweepDoesNotOverrideARealAnswer() {
        rec("n_1"); end("n_1", NudgeOutcome.DONE, 150L)
        assertFalse(end("n_1", NudgeOutcome.NONE, 999L), "marking it unanswered later cannot undo the done")
        assertEquals(NudgeOutcome.DONE, f.store.nudges.get("n_1")!!.outcome)
    }

    @Test fun ignoredStreakCountsConsecutiveIgnoredMostRecentFirst() {
        rec("a"); end("a", NudgeOutcome.SWIPE, 1L)
        rec("b"); end("b", NudgeOutcome.NONE, 2L)
        rec("c"); end("c", NudgeOutcome.DISMISSED, 3L)
        assertEquals(3, f.store.nudges.ignoredStreak("birthday"))
    }

    @Test fun ignoredStreakStopsAtTheLastAnswer() {
        rec("a"); end("a", NudgeOutcome.SWIPE, 1L)
        rec("b"); end("b", NudgeOutcome.TAP, 2L) // answered: the streak before this does not count
        rec("c"); end("c", NudgeOutcome.SWIPE, 3L)
        rec("d"); end("d", NudgeOutcome.NONE, 4L)
        assertEquals(2, f.store.nudges.ignoredStreak("birthday"), "only the two since the tap")
    }

    @Test fun ignoredStreakPassesOverNotNow() {
        rec("a"); end("a", NudgeOutcome.SWIPE, 1L)
        rec("b"); end("b", NudgeOutcome.NOT_NOW, 2L) // neither resets nor counts
        rec("c"); end("c", NudgeOutcome.SWIPE, 3L)
        assertEquals(2, f.store.nudges.ignoredStreak("birthday"))
    }

    @Test fun ignoredStreakIsPerKind() {
        rec("a", kind = "birthday"); end("a", NudgeOutcome.SWIPE, 1L)
        rec("b", kind = "event"); end("b", NudgeOutcome.SWIPE, 2L)
        assertEquals(1, f.store.nudges.ignoredStreak("birthday"))
        assertEquals(1, f.store.nudges.ignoredStreak("event"))
        assertEquals(0, f.store.nudges.ignoredStreak("trip"))
    }

    @Test fun countPostedIsHalfOpenOnTheWindow() {
        rec("a"); f.store.nudges.markPosted("a", 100L)
        rec("b"); f.store.nudges.markPosted("b", 200L)
        rec("c"); f.store.nudges.markPosted("c", 300L)
        rec("d") // never posted, never counted
        assertEquals(2, f.store.nudges.countPosted(100L, 300L), "start is in, end is out")
        assertEquals(3, f.store.nudges.countPosted(100L, 301L))
        assertEquals(0, f.store.nudges.countPosted(301L, 400L))
    }

    @Test fun countPostedLeavesOutTheExemptKinds() {
        rec("a", kind = "event"); f.store.nudges.markPosted("a", 100L)
        rec("b", kind = "followup"); f.store.nudges.markPosted("b", 110L)
        rec("c", kind = "birthday"); f.store.nudges.markPosted("c", 120L)
        assertEquals(3, f.store.nudges.countPosted(0L, 1000L), "every kind by default")
        assertEquals(2, f.store.nudges.countPosted(0L, 1000L, setOf("event")), "the exempt event is left out")
        assertEquals(1, f.store.nudges.countPosted(0L, 1000L, setOf("event", "trip", "booking", "birthday")))
    }
}
