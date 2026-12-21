package io.github.namanwtf.engram.core.retention

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * D427, the storage budget: past it, the oldest unpinned originals that pass every check but the age go, down to the floor; if too few
 * qualify to reach the floor, none goes. Each original here is 40 000 bytes; [RetentionFixture.small] is 100 000, floor 90 000.
 */
class RetentionBudgetTest {
    private fun RetentionFixture.young(vararg days: Int) = days.map { ready(daysAgo = it.toDouble()) }

    @Test fun theOldestGoFirstDownToTheFloor() {
        val r = RetentionFixture()
        val (d40, d30, d20, d10) = r.young(40, 30, 20, 10)
        assertEquals(emptyList(), r.planned(), "under the default budget: the window only, and none is old enough")
        val plan = r.plan(r.small)
        assertEquals(160_000, plan.heldBytes)
        // 160 000 → 120 000 (still past the floor) → 80 000: two go, the oldest
        assertEquals(listOf(d40, d30), plan.candidates.map { it.itemId })
        assertTrue(plan.candidates.all { it.byBudget })
        assertFalse(plan.budgetUnmet)
        assertTrue(d20 !in plan.candidates.map { it.itemId } && d10 !in plan.candidates.map { it.itemId })
        assertEquals(plan.candidates, r.retention.run(plan, r.now, r.small).candidates)
    }

    @Test fun theWindowCountsFirstThenTheBudgetTakesOnlyWhatIsStillNeeded() {
        val r = RetentionFixture()
        val old = r.ready(daysAgo = 120.0)
        val (d30, d20, d10) = r.young(30, 20, 10)
        val plan = r.plan(r.small)
        // 160 000, the window's 40 000 → 120 000, past the budget; the oldest young one → 80 000
        assertEquals(listOf(old to false, d30 to true), plan.candidates.map { it.itemId to it.byBudget })
        assertTrue(d20 !in plan.candidates.map { it.itemId } && d10 !in plan.candidates.map { it.itemId })
        // the window alone brings it under the budget: the budget takes none
        val two = RetentionFixture()
        val old2 = two.ready(daysAgo = 120.0)
        two.young(30, 20)
        assertEquals(listOf(old2), two.planned(two.small))
    }

    @Test fun itStopsAtTheFloorAndNotBefore() {
        val r = RetentionFixture()
        val (d30, d20, _) = r.young(30, 20, 10)
        // floor 80 000: 120 000 → 80 000, exactly the floor: one goes
        assertEquals(listOf(d30), r.planned(RetentionPolicy(budgetBytes = 100_000, floorPercent = 80)))
        // floor 79 999: one more
        assertEquals(listOf(d30, d20), r.planned(RetentionPolicy(budgetBytes = 99_999, floorPercent = 80)))
        // exactly at the budget: nothing; a byte under it: the budget acts
        assertEquals(emptyList(), r.planned(RetentionPolicy(budgetBytes = 120_000, floorPercent = 90)))
        assertEquals(listOf(d30), r.planned(RetentionPolicy(budgetBytes = 119_999, floorPercent = 90)))
    }

    @Test fun tooFewQualifyAndTheBudgetTakesNone() {
        val r = RetentionFixture()
        val old = r.ready(daysAgo = 120.0)
        val (d40, d30, d20, d10) = r.young(40, 30, 20, 10)
        listOf(d40, d30, d20).forEach { r.store.setPinned(it, true) }
        // 200 000, the window's 40 000 → 160 000; only d10 may go (→ 120 000, still past the floor): the budget takes none
        val plan = r.plan(r.small)
        assertEquals(listOf(old), plan.candidates.map { it.itemId }, "the window stands")
        assertTrue(plan.budgetUnmet)
        assertTrue(d10 !in plan.candidates.map { it.itemId })
        val ran = r.retention.run(plan, r.now, r.small)
        assertEquals(listOf(old), ran.candidates.map { it.itemId })
        assertTrue(ran.budgetUnmet)
        // nothing qualifies at all
        val none = RetentionFixture()
        none.young(40, 30, 20).forEach { none.store.setPinned(it, true) }
        val p = none.plan(none.small)
        assertEquals(emptyList(), p.candidates)
        assertTrue(p.budgetUnmet)
    }

    @Test fun itSkipsOnlyTheAgeAndPassesOverWhatMustStay() {
        val r = RetentionFixture()
        val (d40, d30, d20, d10) = r.young(40, 30, 20, 10)
        r.store.setPinned(d40, true)
        val d50 = r.ready(daysAgo = 50.0).also { r.s.blobs.delete(r.thumbBlob(it)) } // its preview's file is gone
        // 200 000: d50 and d40 must stay; d30 → 160 000, d20 → 120 000, d10 → 80 000
        assertEquals(listOf(d30, d20, d10), r.planned(r.small))
    }

    @Test fun atTheRunTheBudgetsNotesGoAllTogetherOrNone() {
        val r = RetentionFixture()
        val (d40, d30, _, _) = r.young(40, 30, 20, 10)
        val plan = r.plan(r.small)
        assertEquals(listOf(d40, d30), plan.candidates.map { it.itemId })
        r.store.setPinned(d30, true)
        // d40 alone would leave 120 000, past the floor: none goes
        val ran = r.retention.run(plan, r.now, r.small)
        assertEquals(emptyList(), ran.candidates)
        assertTrue(ran.budgetUnmet)
    }

    @Test fun atTheRunTheBudgetTakesNoneWhenItIsNoLongerNeeded() {
        val r = RetentionFixture()
        val (d40, d30, d20, d10) = r.young(40, 30, 20, 10)
        val plan = r.plan(r.small)
        assertEquals(listOf(d40, d30), plan.candidates.map { it.itemId })
        // the person forgets two notes meanwhile: 80 000 held, under the budget
        r.store.forgetter.forgetItems(listOf(d20, d10))
        val ran = r.retention.run(plan, r.now, r.small)
        assertEquals(emptyList(), ran.candidates)
        assertFalse(ran.budgetUnmet)
        assertEquals(80_000, ran.heldBytes)
    }

    private fun RetentionFixture.resize(id: String, size: Long) =
        db.execute("UPDATE attachments SET size = ? WHERE item_id = ? AND kind = 'image'", listOf(size, id))

    @Test fun atTheRunAMemoryExactlyAtTheBudgetLosesNothingForSpace() {
        val r = RetentionFixture()
        val (d30, d20, _) = r.young(30, 20, 10)
        val plan = r.plan(r.small)
        assertEquals(listOf(d30), plan.candidates.map { it.itemId }, "120 000 → 80 000")
        // meanwhile one original shrinks: 40 000 + 20 000 + 40 000 = 100 000, exactly the budget, not past it
        r.resize(d20, 20_000)
        val ran = r.retention.run(plan, r.now, r.small)
        assertEquals(100_000, ran.heldBytes)
        assertEquals(emptyList(), ran.candidates)
        assertFalse(ran.budgetUnmet)
    }

    @Test fun atTheRunReachingTheFloorExactlyIsEnough() {
        val r = RetentionFixture()
        val (d30, d20, _) = r.young(30, 20, 10)
        val plan = r.plan(r.small)
        assertEquals(listOf(d30), plan.candidates.map { it.itemId })
        // meanwhile one original grows: 130 000, and the oldest's 40 000 leaves 90 000, exactly the floor: it still goes
        r.resize(d20, 50_000)
        val ran = r.retention.run(plan, r.now, r.small)
        assertEquals(130_000, ran.heldBytes)
        assertEquals(listOf(d30), ran.candidates.map { it.itemId })
        assertFalse(ran.budgetUnmet)
    }

    @Test fun theRunCountsWhatTheOriginalsTakeAtTheRun() {
        val r = RetentionFixture()
        val old = r.ready(daysAgo = 120.0)
        val plan = r.plan()
        assertEquals(40_000, plan.candidates.single().bytes)
        r.resize(old, 35_000)
        val ran = r.retention.run(plan, r.now)
        assertEquals(RetentionCandidate(old, plan.candidates.single().createdAt, 35_000, 1, byBudget = false), ran.candidates.single())
        assertEquals(35_000, ran.bytes)
    }

    @Test fun aRunRefusesANoteTwice() {
        val r = RetentionFixture()
        r.ready(daysAgo = 120.0)
        val plan = r.plan()
        val twice = plan.copy(candidates = plan.candidates + plan.candidates.single().copy(byBudget = true))
        kotlin.test.assertFailsWith<IllegalArgumentException> { r.retention.run(twice, r.now) }
    }

    @Test fun oldestFirstAndTiesByNote() {
        val r = RetentionFixture()
        val a = r.ready(daysAgo = 200.0)
        val b = r.ready(daysAgo = 150.0)
        val c = r.ready(daysAgo = 150.0)
        val at = r.store.getItem(b)!!.createdAt
        r.db.execute("UPDATE items SET created_at = ? WHERE id = ?", listOf(at, c))
        val voice = r.voice(daysAgo = 175.0)
        // kept 300 days ago, but its time says 110: its place is by its time, not by when its id was made
        val late = r.ready(daysAgo = 300.0).also { r.db.execute("UPDATE items SET created_at = ? WHERE id = ?", listOf(r.now - 110 * io.github.namanwtf.engram.core.shots.DAY, it)) }
        assertTrue(late < a, "its id sorts first")
        assertEquals(listOf(a, voice) + listOf(b, c).sorted() + late, r.planned())
        assertEquals(r.planned(), r.retention.dryRun(r.now).candidates.map { it.itemId })
    }
}
