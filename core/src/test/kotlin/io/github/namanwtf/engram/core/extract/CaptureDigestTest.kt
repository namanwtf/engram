package io.github.namanwtf.engram.core.extract

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The rules' digest of a capture (D310 to D313): a title, up to three fact lines and up to five to-dos, in English, Hindi and Hinglish.
 * The clock is Saturday 12 December 2026, 10:00 IST.
 */
class CaptureDigestTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = ZonedDateTime.of(2026, 12, 12, 10, 0, 0, 0, zone).toInstant().toEpochMilli()

    private fun digest(text: String, direction: Direction = Direction.SELF, sender: String? = null, localOnly: Boolean = false): CaptureDigest =
        RuleExtractor.digest(text, ExtractionContext(now, zone, direction, sender), localOnly = localOnly)

    private fun at(epochMs: Long?): LocalDateTime? = epochMs?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDateTime() }
    private fun day(m: Int, d: Int, h: Int = 0, min: Int = 0) = LocalDateTime.of(2026, m, d, h, min)

    // ---- bookings ------------------------------------------------------------------------------------------------------------

    @Test fun aFlightSaysItsFactsAndOpensItsWebCheckIn() {
        val d = digest("Your IndiGo flight 6E 2134 from Bengaluru to Delhi departs Fri 18 Dec at 09:40. Booking code ABX12K.")
        assertEquals("Flight to Delhi · Fri 9:40", d.title)
        assertEquals(listOf("Flight 6E 2134, Bengaluru to Delhi, Fri 18 Dec 9:40. Booking code ABX12K."), d.summary)
        val t = d.todos.single()
        assertEquals("Web check-in for 6E 2134", t.text)
        assertEquals(TodoKind.CHECK_IN, t.kind)
        assertEquals(day(12, 16, 9, 40), at(t.dueAt), "48 hours before departure")
    }

    @Test fun aFlightLessThanTwoDaysAwayIsOpenForCheckInNow() {
        val t = digest("Flight AI 865 Mumbai to Delhi departs Mon 14 Dec at 09:40, PNR ABC123").todos.single { it.kind == TodoKind.CHECK_IN }
        assertEquals(now, t.dueAt)
    }

    @Test fun webCheckInNeedsAClockTimeAndAFlightThatIsStillOn() {
        assertTrue(digest("Train 12951 Mumbai to Delhi on 20 Dec, PNR 4521367890").todos.none { it.kind == TodoKind.CHECK_IN })
        assertTrue(digest("Flight AI 865 Mumbai to Delhi on 20 Dec, PNR ABC123").todos.none { it.kind == TodoKind.CHECK_IN }, "a day, no time")
        assertTrue(digest("Your flight AI 865 Mumbai to Delhi on 20 Dec at 9:40 has been cancelled. Refund initiated.").todos.isEmpty())
        val attrs = mapOf(BookingAttrs.TYPE to "flight", BookingAttrs.START to (now - 1).toString(), DateAttrs.START_PRECISION to Precision.TIME)
        assertNull(BookingRules.webCheckInAt(attrs, null, now), "already flown")
    }

    @Test fun anAppointmentWithATimeAndAPlaceSaysWhenToLeave() {
        val d = digest("Dentist appointment at Apollo Clinic on Thursday 4pm")
        assertEquals("Dentist at Apollo Clinic · Thu 4 pm", d.title)
        assertEquals(listOf("Dentist at Apollo Clinic, Thu 17 Dec 4 pm."), d.summary)
        val t = d.todos.single()
        assertEquals("Leave for Apollo Clinic", t.text)
        assertEquals(day(12, 17, 15, 30), at(t.dueAt))
        assertEquals("Leave for WeWork Galaxy", digest("Meeting with Ravi on Monday at 3pm at WeWork Galaxy").todos.single().text)
        assertTrue(digest("Dentist appointment on Thursday 4pm").todos.isEmpty(), "no place: nothing to leave for")
    }

    // ---- bills and deadlines -------------------------------------------------------------------------------------------------

    @Test fun aBillIsPaidByItsDate() {
        val d = digest("Your electricity bill of Rs. 1,240 is due on 18 Dec. Pay by 18 Dec to avoid late fee.")
        assertEquals("Pay ₹1,240 · Fri", d.title)
        assertEquals(listOf("₹1,240 due by Fri 18 Dec."), d.summary)
        val t = d.todos.single()
        assertEquals("Pay ₹1,240", t.text)
        assertEquals(TodoKind.PAY, t.kind)
        assertEquals(day(12, 18), at(t.dueAt))
        assertTrue(t.dueDayOnly)
    }

    @Test fun aHindiBillUsesHindiWords() {
        val d = digest("बिजली का बिल ₹1,240 है। 18 दिसंबर तक भुगतान करें।")
        assertEquals("₹1,240 का भुगतान करें · शुक्र", d.title)
        assertEquals(1, d.summary.size)
        assertTrue(d.summary.single().startsWith("₹1,240, शुक्र 18 "), d.summary.toString())
        assertEquals("₹1,240 का भुगतान करें", d.todos.single().text)
        assertEquals(day(12, 18), at(d.todos.single().dueAt))
    }

    @Test fun aHinglishBillReadsInEnglish() {
        val d = digest("bhai 18 dec tak bill bharna hai, 1240 rupees")
        assertEquals("Pay ₹1,240", d.todos.single().text)
        assertEquals(day(12, 18), at(d.todos.single().dueAt))
        assertEquals(listOf("₹1,240 due by Fri 18 Dec."), d.summary)
    }

    @Test fun aLastDateIsAhead() {
        // "last date" is a deadline, not the past: 20 Dec this year
        val d = digest("Exam form: last date 20 Dec. Submit the form online.")
        assertEquals("Submit the form", d.todos.single().text)
        assertEquals(day(12, 20), at(d.todos.single().dueAt))
        val hi = digest("अंतिम तिथि 20 दिसंबर। फॉर्म जमा करें।")
        assertEquals("फॉर्म जमा करें", hi.todos.single().text)
        assertEquals(day(12, 20), at(hi.todos.single().dueAt))
    }

    @Test fun aRenewalSaidTwiceIsOneToDo() {
        val d = digest("Your car insurance policy expires on 20 Dec. Renew before 20 Dec.")
        assertEquals(listOf("Renew the insurance"), d.todos.map { it.text })
        assertEquals("Renew the insurance · Sun 20 Dec", d.title)
    }

    @Test fun aBillAlreadyPastWhenCapturedIsNoToDo() {
        val d = digest("Your electricity bill of Rs. 900 was due on 2 Dec 2026.")
        assertTrue(d.todos.isEmpty(), d.todos.toString())
        assertEquals(listOf("₹900 due by Wed 2 Dec."), d.summary, "the fact is still said")
    }

    @Test fun aPromiseWithADateIsOneToDo() {
        val d = digest("I will pay you back by 18 Dec.", Direction.OUTGOING)
        assertEquals(listOf(TodoKind.PROMISE), d.todos.map { it.kind })
        assertTrue(digest("I will send the renewal papers by 15 March 2027.", Direction.INCOMING, "Ravi").todos.isEmpty(), "theirs to do")
    }

    @Test fun eachToDoSaysTheFactItCameFrom() {
        assertEquals("date", digest("Your electricity bill of Rs. 1,240 is due on 18 Dec.").todos.single().fact?.kind)
        assertEquals("booking", digest("Flight AI 865 Mumbai to Delhi departs Mon 14 Dec at 09:40, PNR ABC123").todos.single().fact?.kind)
        assertEquals("question", digest("Are we still on for dinner on Friday?", Direction.INCOMING, "Riya").todos.single().fact?.kind)
    }

    @Test fun aDateWithoutAnythingToDoIsNoDeadline() {
        assertTrue(digest("Let's meet by Friday evening").todos.isEmpty())
        assertTrue(digest("The museum is open till 20 Dec").todos.isEmpty())
    }

    // ---- codes ---------------------------------------------------------------------------------------------------------------

    @Test fun aCouponIsUsedBeforeItRunsOut() {
        val d = digest("Use code SAVE20 to get 20% off. Valid till 20 Dec.")
        assertEquals(listOf("Code SAVE20, valid till Sun 20 Dec."), d.summary)
        assertEquals("Use code SAVE20", d.todos.single().text)
        assertEquals(TodoKind.CODE, d.todos.single().kind)
        assertEquals("Use code WELCOME100", digest("Coupon WELCOME100 valid till 31 Dec on orders above Rs 499").todos.single().text)
        val hi = digest("आपका कूपन कोड DIWALI50 31 दिसंबर तक मान्य है।")
        assertEquals("कोड DIWALI50 इस्तेमाल करें", hi.todos.single().text)
        assertEquals("Use code DIWALI50", digest("code DIWALI50 31 dec tak valid hai").todos.single().text)
    }

    @Test fun aOneTimePasswordIsNeverAToDo() {
        assertTrue(digest("Your OTP is AB1234, valid till 12 Dec.").todos.isEmpty())
        assertTrue(digest("AB1234 is your verification code. Do not share it. Valid till 12 Dec.").todos.isEmpty())
    }

    // ---- chats ---------------------------------------------------------------------------------------------------------------

    @Test fun aQuestionToThePersonOwesAReply() {
        val d = digest("Are we still on for dinner on Friday?", Direction.INCOMING, "Riya")
        assertEquals("Riya asked about Friday", d.title)
        assertEquals(listOf("Riya asked: Are we still on for dinner on Friday?"), d.summary)
        assertEquals(listOf("Reply to Riya"), d.todos.map { it.text })
        assertNull(d.todos.single().dueAt)
        val hinglish = digest("kya tum Friday ko dinner pe aa rahe ho?", Direction.INCOMING, "Riya")
        assertEquals(listOf("Reply to Riya"), hinglish.todos.map { it.text })
        val hindi = digest("क्या तुम शुक्रवार को खाने पर आ रहे हो?", Direction.INCOMING, "रिया")
        assertEquals(listOf("रिया को जवाब दें"), hindi.todos.map { it.text })
    }

    @Test fun myOwnPromiseIsAToDoAndSomeoneElsesIsNot() {
        val mine = digest("I'll send the deck to Riya tomorrow", Direction.OUTGOING)
        assertEquals(listOf("Send the deck to Riya"), mine.todos.map { it.text })
        assertEquals(day(12, 13), at(mine.todos.single().dueAt))
        assertEquals(listOf("Deck bhej dunga"), digest("main kal deck bhej dunga", Direction.OUTGOING).todos.map { it.text })
        assertEquals(listOf("रिपोर्ट भेज दूँगा"), digest("मैं कल रिपोर्ट भेज दूँगा", Direction.OUTGOING).todos.map { it.text })
        assertTrue(digest("I'll send the deck tomorrow", Direction.INCOMING, "Riya").todos.none { it.kind == TodoKind.PROMISE })
    }

    // ---- plain notes ---------------------------------------------------------------------------------------------------------

    @Test fun aPlainNoteSummarisesItsFirstLines() {
        val d = digest("Buy milk\nCall the plumber about the leak\nBook the car service\nWater the plants")
        assertEquals("Buy milk", d.title)
        assertEquals(listOf("Call the plumber about the leak", "Book the car service"), d.summary)
        assertTrue(d.todos.isEmpty(), "a list is the person's own: the rules do not guess to-dos from it")
        assertEquals(listOf("दूध लाना है"), digest("बाज़ार जाना है\nदूध लाना है").summary)
    }

    // ---- what never makes a to-do ----------------------------------------------------------------------------------------------

    @Test fun aQuotedReplyIsNotThePersonsOwn() {
        val d = digest("Thanks!\n\nOn Mon, 7 Dec Riya wrote:\n> Can you pay the bill by 18 Dec?\n> I'll send the deck Friday")
        assertTrue(d.todos.isEmpty(), d.todos.toString())
        assertTrue(d.summary.none { "bill" in it || "deck" in it }, d.summary.toString())
    }

    @Test fun aForwardedMessageIsSaidButMakesNoToDo() {
        val d = digest(
            "Fwd: trip\n\n---------- Forwarded message ---------\nFrom: Asha\nPlease pay Rs 500 by 18 Dec\n" +
                "Flight AI 865 Mumbai to Delhi on 20 Dec 9:40, PNR XYZ123",
        )
        assertTrue(d.todos.isEmpty(), d.todos.toString())
        assertTrue(d.summary.any { it.startsWith("Flight AI 865") }, d.summary.toString())
        assertTrue(digest("Forwarded\nUse code SAVE20. Valid till 20 Dec.").todos.isEmpty())
    }

    @Test fun callsAndPlacesGetNothing() {
        assertEquals(CaptureDigest.EMPTY, digest("Missed call from Ravi. Pay Rs 500 by 18 Dec", localOnly = true))
    }

    @Test fun atMostFiveToDosSoonestFirst() {
        val text = (1..7).joinToString("\n") { "Pay Rs ${it}00 for bill $it by ${20 - it} Dec." }
        val d = digest(text)
        assertEquals(CaptureDigestRules.MAX_TODOS, d.todos.size)
        assertEquals(listOf(13, 14, 15, 16, 17), d.todos.map { at(it.dueAt)!!.dayOfMonth })
        assertTrue(d.summary.size <= CaptureDigestRules.MAX_LINES)
    }

    @Test fun lowConfidenceFactsMakeNothing() {
        val ctx = ExtractionContext(now, zone, Direction.OUTGOING)
        val weak = GistFact("promise", "send it", 0, 10, 0.5f, null, mapOf(PromiseAttrs.WHO to "me", PromiseAttrs.WHAT to "send it"))
        assertTrue(CaptureDigestRules.of("I'll send it", listOf(weak), ctx).todos.isEmpty())
    }

    // ---- determinism ---------------------------------------------------------------------------------------------------------

    @Test fun theSameTextGivesTheSameDigest() {
        val samples = listOf(
            "Your IndiGo flight 6E 2134 from Bengaluru to Delhi departs Fri 18 Dec at 09:40. Booking code ABX12K.",
            "बिजली का बिल ₹1,240 है। 18 दिसंबर तक भुगतान करें।",
            "bhai 18 dec tak bill bharna hai, 1240 rupees",
            "Use code SAVE20 to get 20% off. Valid till 20 Dec.",
            "Buy milk\nCall the plumber about the leak",
        )
        for (s in samples) {
            val first = digest(s, Direction.INCOMING, "Riya")
            repeat(5) { assertEquals(first, digest(s, Direction.INCOMING, "Riya"), s) }
        }
        // the clock and the locale of the phone change nothing: only the capture's own time does
        val before = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("hi-IN"))
            assertEquals(digest(samples[0]), digest(samples[0]))
            assertEquals("Flight to Delhi · Fri 9:40", digest(samples[0]).title)
        } finally {
            java.util.Locale.setDefault(before)
        }
    }

    @Test fun moneyReadsAsWritten() {
        assertEquals("₹1,240", CaptureDigestRules.money("INR 1240"))
        assertEquals("₹1,25,000", CaptureDigestRules.money("INR 125000"))
        assertEquals("₹99.50", CaptureDigestRules.money("INR 99.5"))
        assertEquals("$1,200", CaptureDigestRules.money("USD 1200"))
        assertEquals("AED 300", CaptureDigestRules.money("AED 300"))
    }
}
