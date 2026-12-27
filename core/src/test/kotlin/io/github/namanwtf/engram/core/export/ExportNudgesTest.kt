package io.github.namanwtf.engram.core.export

import io.github.namanwtf.engram.core.db.count
import io.github.namanwtf.engram.core.nudge.NudgeOutcome
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.core.store.StoreFixture
import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Schema 17 (D458, spec 5, 6.6, 6.9): the reminders Engram worked out go out and come back; only what the store itself writes is read. */
class ExportNudgesTest {
    private val p = Phrase()
    private val nid = "n_" + "A".repeat(26)
    private val sig = "sg_" + "A".repeat(26)
    private val nid2 = "n_" + "B".repeat(26)
    private val sig2 = "sg_" + "B".repeat(26)

    private fun restore(bytes: ByteArray): StoreFixture = fixture().also { Restorer(it.store).restore(ByteArrayInputStream(bytes), p.words) }

    private fun rejected(bytes: ByteArray): ExportException.Reason {
        val b = fixture()
        val e = assertFailsWith<ExportException> { Restorer(b.store).restore(ByteArrayInputStream(bytes), p.words) }
        assertEquals(0, b.db.count("SELECT COUNT(*) FROM nudges"))
        return e.reason
    }

    /** A nudge row in the order of [Table.NUDGES]. */
    private fun nudge(id: String = nid, signal: String = sig, kind: String = "event", day: Long = 20_800L, at: Long = 1L, state: String = "pending",
                      outcome: String? = null, prepared: String? = null, task: String? = null, retry: Long? = null, posted: Long? = null,
                      answered: Long? = null, created: Long = 1L, updated: Long = 1L) =
        listOf(id, signal, kind, day, at, state, outcome, prepared, task, retry, posted, answered, created, updated)

    @Test fun nudgesGoOutAndComeBack() {
        val a = fixture()
        a.store.nudges.record(nid, sig, "event", 20_800L, 5_000L)
        a.store.nudges.markPosted(nid, 6_000L)
        a.store.nudges.record(nid2, sig2, "birthday", 20_801L, 7_000L)
        a.store.nudges.markEnded(nid2, NudgeOutcome.SWIPE, 8_000L)
        val bytes = exportOf(a, p)
        assertEquals(ExportFormat.SCHEMA, ExportFormat.readHeader(ByteArrayInputStream(bytes)).schema)
        val b = restore(bytes)
        assertEquals(a.store.nudges.get(nid), b.store.nudges.get(nid))
        assertEquals(a.store.nudges.get(nid2), b.store.nudges.get(nid2))
        assertEquals(1, b.store.nudges.ignoredStreak("birthday"), "a restored phone counts the same ignored streak, so it does not nudge afresh")
    }

    @Test fun forwardCompatibleStatesAndFieldsComeBackWhole() {
        // a held, cancelled or expired reminder, and Atom's prepared/task ids and a retry time, which later parts write: a backup must
        // carry and restore them even though this part's store does not yet set them.
        val bytes = craft(p, schema = 17) { w ->
            w.row(Table.NUDGES, nudge(id = nid, state = "held", prepared = "p1", task = "t1", retry = 50L))
            w.row(Table.NUDGES, nudge(id = nid2, signal = sig2, kind = "trip", state = "cancelled"))
            w.end()
        }
        val b = restore(bytes)
        val held = b.store.nudges.get(nid)!!
        assertEquals("held", held.state.wire); assertEquals("p1", held.preparedId); assertEquals("t1", held.taskId); assertEquals(50L, held.retryAt)
        assertEquals(null, held.outcome); assertEquals(null, held.postedAt); assertEquals(null, held.answeredAt)
        assertEquals("cancelled", b.store.nudges.get(nid2)!!.state.wire)
    }

    @Test fun anOlderFileHasNoNudgesAndCannotHoldThem() {
        assertEquals(0L, restore(craft(p, schema = 16) { w -> w.end() }).db.count("SELECT COUNT(*) FROM nudges"))
        assertEquals(ExportException.Reason.DAMAGED, rejected(craft(p, schema = 16) { w -> w.row(Table.NUDGES, nudge()); w.end() }))
    }

    @Test fun aSchemaSeventeenFileHoldsOnlyWhatTheStoreWrites() {
        fun file(vararg rows: List<Any?>) = craft(p, schema = 17) { w -> for (v in rows) w.row(Table.NUDGES, v); w.end() }
        assertEquals(2, restore(file(nudge(), nudge(id = nid2, signal = sig2, state = "ended", outcome = "tap", answered = 9L))).db.count("SELECT COUNT(*) FROM nudges"))
        for ((why, bytes) in listOf(
            "a nudge id Engram does not make" to file(nudge(id = "n_SHORT")),
            "a nudge id with odd characters" to file(nudge(id = "n_" + "a".repeat(26))),
            "a signal id Engram does not make" to file(nudge(signal = "sg_SHORT")),
            "no kind" to file(nudge(kind = "")),
            "an unknown state" to file(nudge(state = "lingering")),
            "an outcome without an ending" to file(nudge(state = "posted", outcome = "swipe", posted = 2L)),
            "an ending without an outcome" to file(nudge(state = "ended", answered = 9L)),
            "an ending without an answer time" to file(nudge(state = "ended", outcome = "swipe")),
            "an unknown outcome" to file(nudge(state = "ended", outcome = "meh", answered = 9L)),
            "posted in a state that was never shown" to file(nudge(state = "held", posted = 2L)),
            "posted with no posted time" to file(nudge(state = "posted", posted = null)),
            "a kind that is too long" to file(nudge(kind = "x".repeat(41))),
            "a prepared id too long" to file(nudge(prepared = "x".repeat(MemoryStore.MAX_NAME_CHARS + 1))),
            "a negative time" to file(nudge(at = -1L)),
            "a negative posted time" to file(nudge(state = "posted", posted = -1L)),
            "two nudges with one id" to file(nudge(), nudge()),
        )) assertEquals(ExportException.Reason.DAMAGED, rejected(bytes), why)
    }
}
