package io.github.namanwtf.engram.capture

import io.github.namanwtf.engram.core.calls.CallCursor
import io.github.namanwtf.engram.core.calls.CallLogRow
import io.github.namanwtf.engram.core.calls.CallRules
import io.github.namanwtf.engram.core.model.CallPresentation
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

    /** A fake call log: the rows it holds, answering as the provider query does, and what it was last asked for. */
    private class FakeLog(val rows: List<CallLogRow>) : CallLogRows {
        var askedFrom: Long? = null
        var askedAfterId: Long? = null
        var askedFloor: Long? = null
        var askedLimit: Int? = null
        override fun since(from: Long, afterId: Long?, floor: Long?, limit: Int): List<CallLogRow> {
            askedFrom = from; askedAfterId = afterId; askedFloor = floor; askedLimit = limit
            return rows.filter { (it.date >= from || (afterId != null && it.id > afterId)) && (floor == null || it.date >= floor) }.shuffled().take(limit)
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

    private fun row(
        id: Long, at: Long, type: Int = CallRules.TYPE_INCOMING, name: String? = "Asha", number: String = "+91 98765 43210", dur: Long = 240,
        presentation: Int = CallRules.PRESENTATION_ALLOWED,
    ) = CallLogRow(id, number, name, type, at, dur, presentation)

    private val none = CallCursor()

    @Test fun firstReadGoesThirtyDaysBackAndKeepsEveryCall() {
        val log = FakeLog(listOf(row(1, now - 40 * 86_400_000L), row(2, now - 2 * 86_400_000L), row(3, now - 5 * min, CallRules.TYPE_MISSED, dur = 0)))
        val store = FakeStore()
        val r = CallLogReader.read(log, cursor = none, now = now, paused = { false }, capture = store::capture)
        assertEquals(now - 30 * 86_400_000L, log.askedFrom)
        assertEquals(CallLogReader.MAX_ROWS, log.askedLimit)
        assertEquals(2, r.stored)
        assertEquals(now - 5 * min, r.cursor.date)
        assertEquals(3L, r.cursor.lastId)
        val missed = store.kept.values.last()
        assertEquals(CaptureSource.CALL_LOG, missed.source)
        assertEquals(ItemKind.CALL, missed.kind)
        assertEquals(CallType.MISSED, missed.call!!.type)
        assertEquals("Asha", missed.call!!.name)
    }

    @Test fun laterReadsStartJustBeforeTheCursorAndSkipWhatIsKept() {
        val rows = listOf(row(1, now - 60 * min), row(2, now - 20 * min), row(3, now - 2 * min))
        val store = FakeStore()
        val first = CallLogReader.read(FakeLog(rows.take(2)), none, now - 10 * min, { false }, store::capture)
        assertEquals(2, first.stored)
        val log = FakeLog(rows)
        val second = CallLogReader.read(log, first.cursor, now, { false }, store::capture)
        assertEquals(first.cursor.date!! - CallRules.READ_OVERLAP_MS, log.askedFrom)
        assertEquals(2L, log.askedAfterId)
        assertEquals(1, second.stored) // the overlap row was UNCHANGED
        assertEquals(now - 2 * min, second.cursor.date)
        assertEquals(3, store.kept.size)
    }

    @Test fun callsInAPauseAreNotKeptButTheCursorMovesPastThem() {
        val book = PauseBook().pause(now - 30 * min, now - 10 * min)
        val store = FakeStore()
        val r = CallLogReader.read(FakeLog(listOf(row(1, now - 40 * min), row(2, now - 20 * min), row(3, now - 5 * min))), none, now, book::pausedAt, store::capture)
        assertEquals(2, r.stored)
        assertEquals(setOf(CallRules.sourceKey(row(1, now - 40 * min)), CallRules.sourceKey(row(3, now - 5 * min))), store.kept.keys)
        assertEquals(now - 5 * min, r.cursor.date)
    }

    @Test fun aForgottenCallStaysForgottenAndTheReadGoesOn() {
        val gone = row(1, now - 30 * min)
        val store = FakeStore(forgotten = setOf(CallRules.sourceKey(gone)))
        val r = CallLogReader.read(FakeLog(listOf(gone, row(2, now - 3 * min))), none, now, { false }, store::capture)
        assertEquals(1, r.stored)
        assertEquals(now - 3 * min, r.cursor.date)
    }

    @Test fun switchedOffMeanwhileStopsWithoutMovingTheCursor() {
        val store = FakeStore(on = false)
        val cursor = CallCursor(now - 60 * min, 7L)
        val r = CallLogReader.read(FakeLog(listOf(row(1, now - 30 * min))), cursor, now, { false }, store::capture)
        assertEquals(0, r.stored)
        assertEquals(cursor, r.cursor)
        assertTrue(store.kept.isEmpty())
    }

    @Test fun blockedAndOtherDeviceCallsAreNotKept() {
        val store = FakeStore()
        val r = CallLogReader.read(
            FakeLog(listOf(row(1, now - 9 * min, CallRules.TYPE_BLOCKED), row(2, now - 8 * min, CallRules.TYPE_ANSWERED_EXTERNALLY), row(3, now - 7 * min, 99))),
            none, now, { false }, store::capture,
        )
        assertEquals(0, r.stored)
        assertTrue(store.kept.isEmpty())
        assertEquals(now - 7 * min, r.cursor.date) // seen, so not read again
    }

    @Test fun aCallDatedInTheFutureDoesNotPushTheCursor() {
        val store = FakeStore()
        val r = CallLogReader.read(FakeLog(listOf(row(1, now - min), row(2, now + 86_400_000L))), none, now, { false }, store::capture)
        assertEquals(1, r.stored)
        assertEquals(now - min, r.cursor.date)
    }

    @Test fun anEmptyLogLeavesTheCursorAlone() {
        val r = CallLogReader.read(FakeLog(emptyList()), none, now, { false }, FakeStore()::capture)
        assertEquals(0, r.stored)
        assertEquals(none, r.cursor)
    }

    @Test fun nameIsTheCachedNameOnlyAndAHiddenNumberIsKeptBlank() {
        val store = FakeStore()
        CallLogReader.read(FakeLog(listOf(row(1, now - min, name = null, number = ""))), none, now, { false }, store::capture)
        val c = store.kept.values.single().call!!
        assertNull(c.name)
        assertEquals("", c.number)
    }

    @Test fun aLongCallLoggedLateWithAnEarlierTimeIsStillRead() {
        // a short call at -10 min is logged and read; a long call that began at -60 min ends now and is logged with a higher row id
        val store = FakeStore()
        val short = row(5, now - 10 * min, name = "Ravi")
        val first = CallLogReader.read(FakeLog(listOf(short)), none, now - 9 * min, { false }, store::capture)
        assertEquals(CallCursor(now - 10 * min, 5L), first.cursor)
        val long = row(6, now - 60 * min, dur = 3_000)
        val log = FakeLog(listOf(short, long))
        val second = CallLogReader.read(log, first.cursor, now, { false }, store::capture)
        assertTrue(long.date < log.askedFrom!!) // the time cursor alone would have missed it
        assertEquals(1, second.stored)
        assertTrue(CallRules.sourceKey(long) in store.kept)
        assertEquals(CallCursor(now - 10 * min, 6L), second.cursor) // the time does not go back, the id moves on
    }

    @Test fun aRestoredCallLogDoesNotBringBackYearsOfCalls() {
        // a dialer restores the log: every old call gets a new, higher id; only calls from a day before the newest one seen are read
        val store = FakeStore()
        val cursor = CallCursor(now - 10 * min, 50L)
        val old = (0L until 100).map { row(100 + it, now - (2 + it) * 86_400_000L) } // two days to three months back
        val lateLong = row(300, now - 5 * 3_600_000L, dur = 4 * 3_600L) // logged late, began five hours back
        val log = FakeLog(old + lateLong)
        val r = CallLogReader.read(log, cursor, now, { false }, store::capture)
        assertEquals(now - 10 * min - CallRules.LATE_LOG_MS, log.askedFloor)
        assertEquals(1, r.stored)
        assertEquals(setOf(CallRules.sourceKey(lateLong)), store.kept.keys)
        assertEquals(null, r.cursor.floor) // the bound is not kept as a floor
    }

    @Test fun nothingBeforeTheFloorIsReadAgain() {
        // "delete everything" set the floor: rows from before it are never asked for, and never kept if a provider returned them
        val floor = now - 30 * min
        val store = FakeStore()
        val log = object : CallLogRows {
            var asked: Long? = null
            override fun since(from: Long, afterId: Long?, floor: Long?, limit: Int): List<CallLogRow> {
                asked = floor
                return listOf(row(1, now - 40 * min), row(2, now - 20 * min)) // a provider that ignores the floor
            }
        }
        val r = CallLogReader.read(log, CallCursor(floor, null, floor), now, { false }, store::capture)
        assertEquals(floor, log.asked)
        assertEquals(1, r.stored)
        assertEquals(setOf(CallRules.sourceKey(row(2, now - 20 * min))), store.kept.keys)
        assertEquals(floor, r.cursor.floor)
    }

    @Test fun aWithheldNumberIsNeverKeptAsItsPlaceholder() {
        val store = FakeStore()
        CallLogReader.read(
            FakeLog(listOf(
                row(1, now - 3 * min, name = null, number = "-2", presentation = CallRules.PRESENTATION_RESTRICTED),
                row(2, now - 2 * min, name = null, number = "-1", presentation = CallRules.PRESENTATION_UNKNOWN),
            )),
            none, now, { false }, store::capture,
        )
        val calls = store.kept.values.map { it.call!! }
        assertEquals(listOf("", ""), calls.map { it.number })
        assertEquals(listOf(CallPresentation.HIDDEN, CallPresentation.UNKNOWN), calls.map { it.presentation })
        assertTrue(store.kept.values.none { "-1" in it.text || "-2" in it.text })
    }
}
