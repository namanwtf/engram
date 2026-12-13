package io.github.namanwtf.engram.core.brief

import io.github.namanwtf.engram.core.Ids
import io.github.namanwtf.engram.core.backup.SnapshotFormat
import io.github.namanwtf.engram.core.day.DaySummary
import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.store.StoreFixture
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BriefCorrectionsTest {
    private val f = StoreFixture().also { it.clock = it.at(2026, 12, 14, 7, 0) }

    private fun promise(itemId: String, what: String, due: Long?): String {
        val id = Ids.new(f.clock)
        f.db.execute(
            "INSERT INTO commitments(id, item_id, direction, what, due_at, confidence, created_at) VALUES(?,?,'mine',?,?,0.9,?)",
            listOf(id, itemId, what, due, f.clock),
        )
        return id
    }

    private fun morning() = BriefAssembler(f.store, BriefFeeds(loops = { _, _ -> emptyList() })).assemble(
        BriefKind.MORNING, BriefContext(f.clock, f.zone, LocalDate.of(2026, 12, 14), includeLocal = false),
    )

    @Test fun doneAndNotAPromiseTakeALineOutOfTheBrief() {
        val a = f.note("Book notes", createdAt = f.at(2026, 12, 13))
        val b = f.note("Rent notes", createdAt = f.at(2026, 12, 13))
        val ca = promise(a, "return the book", f.at(2026, 12, 14, 18))
        val cb = promise(b, "pay the rent", f.at(2026, 12, 14, 19))
        assertEquals(2, morning().of(LineKind.PROMISE_DUE).size)
        assertTrue(PromiseFixes.done(f.store, ca))
        assertFalse(PromiseFixes.done(f.store, ca)) // once
        assertTrue(PromiseFixes.notAPromise(f.store, cb))
        assertTrue(morning().of(LineKind.PROMISE_DUE).isEmpty())
        assertEquals("dropped", f.db.queryOne("SELECT state FROM commitments WHERE id = ?", listOf(cb)) { it.getString(0) })
        assertFalse(PromiseFixes.notAPromise(f.store, "nothing"))
    }

    @Test fun theDaySentenceTheNotificationMayCarryHasNoCallsPlacesOrPeople() {
        val s = DaySummary(listOf("Home", "Office"), 2, listOf("Ravi"), 1, calls = 3, missedCalls = 1, promises = 2, kept = 9)
        val shareable = assertNotNull(DayHeadlines.shareable(s))
        val words = shareable.sentence()
        for (w in listOf("Home", "Office", "Ravi", "call")) assertFalse(w in words, words)
        assertNull(DayHeadlines.shareable(DaySummary(listOf("Home"), 0, listOf("Ravi"), 0, 2, 0, 0, 0)))
        f.note("A thought", createdAt = f.at(2026, 12, 14, 6))
        assertNotNull(DayHeadlines(f.store).header(LocalDate.of(2026, 12, 14), f.zone))
        assertNull(DayHeadlines(f.store).header(LocalDate.of(2026, 12, 10), f.zone))
    }

    @Test fun theDigestFileIsNeverInASnapshot() {
        for (p in listOf("brief/digest.sealed", "brief/digest.sealed.tmp", "brief")) assertFalse(SnapshotFormat.allowed(p), p)
    }
}
