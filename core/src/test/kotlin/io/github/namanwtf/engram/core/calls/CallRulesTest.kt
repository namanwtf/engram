package io.github.namanwtf.engram.core.calls

import io.github.namanwtf.engram.core.extract.Direction
import io.github.namanwtf.engram.core.model.CallDetails
import io.github.namanwtf.engram.core.model.CallPresentation
import io.github.namanwtf.engram.core.model.CallType
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.Sensitivity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CallRulesTest {
    private val t = 1_765_000_000_000L
    private val h = 3_600_000L

    @Test fun aCallBecomesACaptureOfWhoAndWhenOnly() {
        val c = assertNotNull(CallRules.capture(CallLogRow(17, "+91 98765 43210", "Asha", CallRules.TYPE_INCOMING, t, 240)))
        assertEquals(CaptureSource.CALL_LOG, c.source)
        assertEquals(ItemKind.CALL, c.kind)
        assertEquals("Asha +91 98765 43210", c.text)
        assertNull(c.sender, "the name stays with the call, out of the people graph (D142)")
        assertEquals(Direction.INCOMING, c.direction)
        assertEquals("call:17:$t", c.sourceKey)
        assertEquals(CallDetails("+91 98765 43210", "Asha", CallType.INCOMING, t, 240), c.call)
        assertEquals(Sensitivity.PERSONAL, c.sensitivity)
        assertTrue(c.attachments.isEmpty(), "never audio")
        val out = assertNotNull(CallRules.capture(CallLogRow(18, "98765", null, CallRules.TYPE_OUTGOING, t, 10)))
        assertEquals(Direction.OUTGOING, out.direction)
        assertNull(out.sender)
    }

    @Test fun blockedAndElsewhereAnsweredCallsAreNotKept() {
        assertNull(CallRules.capture(CallLogRow(1, "1", null, CallRules.TYPE_BLOCKED, t, 0)))
        assertNull(CallRules.capture(CallLogRow(1, "1", null, CallRules.TYPE_ANSWERED_EXTERNALLY, t, 0)))
        assertNull(CallRules.capture(CallLogRow(1, "1", null, 99, t, 0)))
        assertNull(CallRules.capture(CallLogRow(1, "1", null, CallRules.TYPE_INCOMING, 0, 0)), "no time")
        assertEquals(CallType.MISSED, CallRules.capture(CallLogRow(1, "123", null, CallRules.TYPE_MISSED, t, 0))!!.call!!.type)
    }

    @Test fun bankAndCodeNumbersAreSensitive() {
        assertEquals(Sensitivity.SENSITIVE, CallRules.sensitivity("57575", null), "a short code")
        assertEquals(Sensitivity.SENSITIVE, CallRules.sensitivity("1800 123 4567", "HDFC Bank"))
        assertEquals(Sensitivity.SENSITIVE, CallRules.sensitivity("+91 22 1234 5678", "SBI OTP"))
        assertEquals(Sensitivity.PERSONAL, CallRules.sensitivity("+91 98765 43210", "Asha"))
        assertEquals(Sensitivity.PERSONAL, CallRules.sensitivity("", null), "a hidden number")
    }

    @Test fun namesAndNumbersAreBoundedAndCleaned() {
        val c = CallRules.capture(CallLogRow(1, " 98\u0000765 " + "1".repeat(100), "\u0007" + "A".repeat(500), CallRules.TYPE_INCOMING, t, -5))!!
        assertTrue(c.call!!.number.length <= CallRules.MAX_NUMBER_CHARS && '\u0000' !in c.call!!.number)
        assertTrue(c.call!!.name!!.length <= CallRules.MAX_NAME_CHARS && '\u0007' !in c.call!!.name!!)
        assertEquals(0, c.call!!.durationS)
        // a name that only repeats the number is no name
        assertNull(CallRules.capture(CallLogRow(1, "98765 43210", "98765 43210", CallRules.TYPE_INCOMING, t, 1))!!.call!!.name)
    }

    @Test fun twoSpellingsOfANumberMatch() {
        assertEquals(CallRules.matchKey("+91 98765 43210"), CallRules.matchKey("098765-43210"))
    }

    @Test fun theReadStartsAMonthBackThenAtTheCursor() {
        assertEquals(t - 30 * 24 * h, CallRules.readFrom(CallCursor(), t))
        assertEquals(t - CallRules.READ_OVERLAP_MS, CallRules.readFrom(CallCursor(date = t), t + h))
        // after a forget, never before its floor, not even through the overlap
        assertEquals(t, CallRules.readFrom(CallCursor(date = t, floor = t), t + h))
        assertEquals(t, CallRules.readFrom(CallCursor(floor = t), t + h))
    }

    @Test fun theCursorKeepsItsTimeIdAndFloor() {
        val c = CallCursor(date = t, lastId = 42, floor = t - h)
        assertEquals(c, CallCursor.decode(c.encode()))
        assertEquals(CallCursor(date = t), CallCursor.decode(t.toString()), "the first form, the time only")
        assertEquals(CallCursor(), CallCursor.decode(null))
        assertEquals(CallCursor(), CallCursor.decode("x|y|z"))
    }

    @Test fun aWithheldNumberIsNeverKeptAsItsPlaceholder() {
        for ((raw, number, want) in listOf(
            Triple(CallRules.PRESENTATION_RESTRICTED, "", CallPresentation.HIDDEN),
            Triple(CallRules.PRESENTATION_UNKNOWN, "-1", CallPresentation.UNKNOWN),
            Triple(CallRules.PRESENTATION_PAYPHONE, "-3", CallPresentation.PAYPHONE),
            Triple(CallRules.PRESENTATION_ALLOWED, "-2", CallPresentation.HIDDEN), // an older dialer: the placeholder only
            Triple(CallRules.PRESENTATION_ALLOWED, "-1", CallPresentation.UNKNOWN),
            Triple(CallRules.PRESENTATION_ALLOWED, "", CallPresentation.UNKNOWN),
        )) {
            val c = CallRules.capture(CallLogRow(1, number, null, CallRules.TYPE_MISSED, t, 0, raw))!!
            assertEquals(want, c.call!!.presentation, "$raw $number")
            assertEquals("", c.call!!.number, "$raw $number")
            assertEquals("", c.text)
        }
        // a hidden number with a number column anyway (some dialers): the number is still not kept
        assertEquals("", CallRules.capture(CallLogRow(1, "+91 98765 43210", null, CallRules.TYPE_INCOMING, t, 5, CallRules.PRESENTATION_RESTRICTED))!!.call!!.number)
        assertEquals("+91 98765 43210", CallRules.capture(CallLogRow(1, "+91 98765 43210", null, CallRules.TYPE_INCOMING, t, 5))!!.call!!.number)
    }

    @Test fun theCachedNameIsNotTheSender() {
        val c = CallRules.capture(CallLogRow(1, "+91 98765 43210", "Asha Raghunathan", CallRules.TYPE_INCOMING, t, 5))!!
        assertEquals("Asha Raghunathan", c.call!!.name)
        assertEquals(null, c.sender, "a sender would join the people graph, which other apps reach")
        assertTrue(c.people.isEmpty())
    }

    private fun call(id: String, number: String, type: CallType, at: Long, dur: Long = 0, name: String? = null, s: Sensitivity = Sensitivity.PERSONAL) =
        Triple(id, CallDetails(number, name, type, at, dur), s)

    @Test fun aMissedCallIsACallBackUntilAnsweredOrReturned() {
        val now = t + 10 * h
        val calls = listOf(
            call("a1", "+91 98765 43210", CallType.MISSED, t, name = "Asha"),
            call("a2", "098765 43210", CallType.MISSED, t + h),
            call("b1", "+91 99999 11111", CallType.MISSED, t),
            call("b2", "+91 99999 11111", CallType.OUTGOING, t + 2 * h, 60), // called back
            call("c1", "+91 88888 22222", CallType.MISSED, t),
            call("c2", "+91 88888 22222", CallType.INCOMING, t + h, 0), // rang again, not answered: still open
            call("d1", "57575", CallType.MISSED, t, s = Sensitivity.SENSITIVE),
            call("e1", "", CallType.MISSED, t), // hidden number
            call("f1", "+91 77777 33333", CallType.MISSED, t - 8 * 24 * h), // too old
            call("g1", "+91 66666 44444", CallType.MISSED, t),
            call("g2", "+91 66666 44444", CallType.INCOMING, t + h, 30), // they called again and were answered
        )
        val open = CallRules.callBacks(calls, now)
        assertEquals(listOf("a2", "c1"), open.map { it.itemId })
        assertEquals(2, open.first().missedCount)
        assertEquals("Asha", open.first().name)
    }
}
