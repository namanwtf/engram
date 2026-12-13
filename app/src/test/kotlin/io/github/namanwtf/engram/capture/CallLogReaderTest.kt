package io.github.namanwtf.engram.capture

import io.github.namanwtf.engram.core.calls.CallLogRow
import io.github.namanwtf.engram.core.calls.CallRules
import io.github.namanwtf.engram.core.model.CallType
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.store.MemoryStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The call-log reader against a fake provider and a fake store: what it asks for, what it keeps, and where the cursor ends. */
class CallLogReaderTest {
    private val now = 1_800_000_000_000L
    private val min = 60_000L

    /** A fake call log: the rows it holds, and the last "from" it was asked for. */
    private class FakeLog(val rows: List<CallLogRow>) : CallLogRows {
        var askedFrom: Long? = null
        var askedLimit: Int? = null
        override fun since(from: Long, limit: Int): List<CallLogRow> {
            askedFrom = from; askedLimit = limit
            return rows.filter { it.date >= from }.shuffled().take(limit)
        }
    }

    /** A fake store: keeps what it is given, refuses a key in [forgotten], says UNCHANGED for a key seen before, or refuses all when off. */
    private class FakeStore(val forgotten: Set<String> = emptySet(), var on: Boolean = true) {
        val kept = LinkedHashMap<String, NewCapture>()
        fun capture(c: NewCapture): CaptureResult = when {
            !on -> CaptureResult.Refused("off")
            c.sourceKey in forgotten -> CaptureResult.Refused(MemoryStore.FORGOTTEN)
            c.sourceKey in kept -> CaptureResult.Stored("i-" + c.sourceKey, "e", CaptureResult.Change.UNCHANGED)
            else -> { kept[c.sourceKey!!] = c; CaptureResult.Stored("i-" + c.sourceKey, "e") }
        }
    }

    private fun row(id: Long, at: Long, type: Int = CallRules.TYPE_INCOMING, name: String? = "Asha", number: String = "+91 98765 43210", dur: Long = 240) =
        CallLogRow(id, number, name, type, at, dur)

    @Test fun firstReadGoesThirtyDaysBackAndKeepsEveryCall() {
        val log = FakeLog(listOf(row(1, now - 40 * 86_400_000L), row(2, now - 2 * 86_400_000L), row(3, now - 5 * min, CallRules.TYPE_MISSED, dur = 0)))
        val store = FakeStore()
        val r = CallLogReader.read(log, cursor = null, now = now, paused = { false }, capture = store::capture)
        assertEquals(now - 30 * 86_400_000L, log.askedFrom)
        assertEquals(CallLogReader.MAX_ROWS, log.askedLimit)
        assertEquals(2, r.stored)
        assertEquals(now - 5 * min, r.cursor)
        val missed = store.kept.values.last()
        assertEquals(CaptureSource.CALL_LOG, missed.source)
        assertEquals(ItemKind.CALL, missed.kind)
        assertEquals(CallType.MISSED, missed.call!!.type)
        assertEquals("Asha", missed.call!!.name)
    }

    @Test fun laterReadsStartJustBeforeTheCursorAndSkipWhatIsKept() {
        val rows = listOf(row(1, now - 60 * min), row(2, now - 20 * min), row(3, now - 2 * min))
        val store = FakeStore()
        val first = CallLogReader.read(FakeLog(rows.take(2)), null, now - 10 * min, { false }, store::capture)
        assertEquals(2, first.stored)
        val log = FakeLog(rows)
        val second = CallLogReader.read(log, first.cursor, now, { false }, store::capture)
        assertEquals(first.cursor!! - CallRules.READ_OVERLAP_MS, log.askedFrom)
        assertEquals(1, second.stored) // the overlap row was UNCHANGED
        assertEquals(now - 2 * min, second.cursor)
        assertEquals(3, store.kept.size)
    }

    @Test fun callsInAPauseAreNotKeptButTheCursorMovesPastThem() {
        val book = PauseBook().pause(now - 30 * min, now - 10 * min)
        val store = FakeStore()
        val r = CallLogReader.read(FakeLog(listOf(row(1, now - 40 * min), row(2, now - 20 * min), row(3, now - 5 * min))), null, now, book::pausedAt, store::capture)
        assertEquals(2, r.stored)
        assertEquals(setOf(CallRules.sourceKey(row(1, now - 40 * min)), CallRules.sourceKey(row(3, now - 5 * min))), store.kept.keys)
        assertEquals(now - 5 * min, r.cursor)
    }

    @Test fun aForgottenCallStaysForgottenAndTheReadGoesOn() {
        val gone = row(1, now - 30 * min)
        val store = FakeStore(forgotten = setOf(CallRules.sourceKey(gone)))
        val r = CallLogReader.read(FakeLog(listOf(gone, row(2, now - 3 * min))), null, now, { false }, store::capture)
        assertEquals(1, r.stored)
        assertEquals(now - 3 * min, r.cursor)
    }

    @Test fun switchedOffMeanwhileStopsWithoutMovingTheCursor() {
        val store = FakeStore(on = false)
        val cursor = now - 60 * min
        val r = CallLogReader.read(FakeLog(listOf(row(1, now - 30 * min))), cursor, now, { false }, store::capture)
        assertEquals(0, r.stored)
        assertEquals(cursor, r.cursor)
        assertTrue(store.kept.isEmpty())
    }

    @Test fun blockedAndOtherDeviceCallsAreNotKept() {
        val store = FakeStore()
        val r = CallLogReader.read(
            FakeLog(listOf(row(1, now - 9 * min, CallRules.TYPE_BLOCKED), row(2, now - 8 * min, CallRules.TYPE_ANSWERED_EXTERNALLY), row(3, now - 7 * min, 99))),
            null, now, { false }, store::capture,
        )
        assertEquals(0, r.stored)
        assertTrue(store.kept.isEmpty())
        assertEquals(now - 7 * min, r.cursor) // seen, so not read again
    }

    @Test fun aCallDatedInTheFutureDoesNotPushTheCursor() {
        val store = FakeStore()
        val r = CallLogReader.read(FakeLog(listOf(row(1, now - min), row(2, now + 86_400_000L))), null, now, { false }, store::capture)
        assertEquals(1, r.stored)
        assertEquals(now - min, r.cursor)
    }

    @Test fun anEmptyLogLeavesTheCursorAlone() {
        val r = CallLogReader.read(FakeLog(emptyList()), null, now, { false }, FakeStore()::capture)
        assertEquals(0, r.stored)
        assertNull(r.cursor)
    }

    @Test fun nameIsTheCachedNameOnlyAndAHiddenNumberIsKeptBlank() {
        val store = FakeStore()
        CallLogReader.read(FakeLog(listOf(row(1, now - min, name = null, number = ""))), null, now, { false }, store::capture)
        val c = store.kept.values.single().call!!
        assertNull(c.name)
        assertEquals("", c.number)
    }
}
