package io.github.namanwtf.engram.core.extract

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Whole messages as they arrive: SMS, WhatsApp, e-mail, in English, Hindi and Hinglish. */
class RealisticSamplesTest {

    @Test fun airlineConfirmationSms() {
        val text = "Dear Mr. Kumar, your IndiGo flight 6E-512 DEL to BOM on 14-Dec-2026 at 06:45 is confirmed. PNR ABC123. Fare Rs 5,432.00. Web check-in opens 48 hrs before departure."
        val r = extract(text, Direction.INCOMING)
        val b = r.bookings().single()
        assertEquals("Flight 6E-512 DEL→BOM", b.value)
        assertEquals("ABC123", b.attrs[BookingAttrs.REF])
        assertEquals(epoch(2026, 12, 14, 6, 45).toString(), b.attrs[BookingAttrs.START])
        assertEquals(listOf("INR 5432.00"), r.amounts().map { it.value })
        assertEquals(listOf("Mr. Kumar"), r.people().map { it.value })
        assertTrue(r.questions().isEmpty() && r.promises().isEmpty())
    }

    @Test fun appointmentReminderSms() {
        val text = "Reminder: your appointment with Dr. Mehta is on 15-Dec at 11:30 AM. Reply YES to confirm."
        val r = extract(text, Direction.INCOMING)
        assertEquals(1, r.bookings().size)
        assertEquals(epoch(2026, 12, 15, 11, 30), r.dates().single().epochMs)
        assertEquals(listOf("Dr. Mehta"), r.people().map { it.value })
    }

    @Test fun upiDebitSms() {
        val text = "Rs 450.00 debited from A/c XX1234 on 11-12-26 to ABC Store. UPI Ref 123456789012. Not you? Call 1800-123-4567."
        val r = extract(text, Direction.INCOMING)
        assertEquals(listOf("INR 450.00"), r.amounts().map { it.value })
        assertEquals(epoch(2026, 12, 11), r.dates().single().epochMs)
        assertTrue(r.bookings().isEmpty())
        assertTrue(r.people().isEmpty())
    }

    @Test fun otpSmsHasNothingToRemember() {
        val r = extract("Your OTP is 482913. Do not share it with anyone. Valid for 10 minutes.", Direction.INCOMING)
        assertTrue(r.isEmpty(), "got ${r.map { "${it.kind}:${it.value}" }}")
    }

    @Test fun foodDeliverySms() {
        val r = extract("Your order #1234 from Dominos will arrive in 25 mins. Total ₹349", Direction.INCOMING)
        assertEquals(epoch(2026, 12, 11, 10, 25), r.dates().single().epochMs)
        assertEquals(listOf("INR 349"), r.amounts().map { it.value })
    }

    @Test fun hinglishChat() {
        val text = "bhai kal tak deck bhej dena, aur parso meeting hai 5 baje"
        val r = extract(text, Direction.INCOMING, sender = "Rahul")
        assertEquals(
            listOf(epoch(2026, 12, 12), epoch(2026, 12, 13), epoch(2026, 12, 11, 17)),
            r.dates().map { it.epochMs },
        )
        assertTrue(r.dates().take(2).all { it.attrs[DateAttrs.AMBIGUOUS] == "true" })
        val meeting = r.bookings().single()
        assertEquals("event", meeting.attrs[BookingAttrs.TYPE])
        assertEquals(epoch(2026, 12, 13, 17).toString(), meeting.attrs[BookingAttrs.START])
        assertTrue(r.promises().isEmpty())
        assertTrue(r.questions().isEmpty())
    }

    @Test fun hindiChat() {
        val r = extract("कल शाम 5 बजे मीटिंग है। क्या आप आ सकते हैं?", Direction.INCOMING, sender = "Asha")
        assertEquals(epoch(2026, 12, 12, 17), r.dates().first().epochMs)
        val q = r.questions().single()
        assertEquals("क्या आप आ सकते हैं?", q.value)
        assertEquals("me", q.attrs[QuestionAttrs.ASKED_OF])
        assertEquals(epoch(2026, 12, 12, 17).toString(), r.bookings().single().attrs[BookingAttrs.START])
    }

    @Test fun whatsappConversation() {
        val text = """
            12/12/2026, 10:30 - Asha: hey, can you send the deck by Friday?
            12/12/2026, 10:31 - Rahul: sure, I'll send it Friday morning
            12/12/2026, 10:32 - Asha: great, thanks!
        """.trimIndent()
        val r = extract(text, Direction.INCOMING)
        assertEquals(listOf("Asha", "Rahul", "Asha"), r.people().filter { it.confidence == 0.8f }.map { it.value })
        assertEquals(1, r.questions().size)
        val p = r.promises().single()
        assertEquals("them", p.attrs[PromiseAttrs.WHO])
        assertEquals(epoch(2026, 12, 18, 9).toString(), p.attrs[PromiseAttrs.DUE])
    }

    @Test fun emailWithQuestionAndPromise() {
        val text = "Hi Asha,\n\nCould you share the deck by EOD tomorrow? I'll review it on Monday.\n\nThanks,\nRahul"
        val r = extract(text, Direction.INCOMING, sender = "Rahul")
        val q = r.questions().single()
        assertEquals("Could you share the deck by EOD tomorrow?", q.value)
        assertEquals("me", q.attrs[QuestionAttrs.ASKED_OF])
        assertEquals("Rahul", q.attrs[QuestionAttrs.ASKER])
        val p = r.promises().single()
        assertEquals("review it", p.attrs[PromiseAttrs.WHAT])
        assertEquals(epoch(2026, 12, 14).toString(), p.attrs[PromiseAttrs.DUE])
        assertEquals(listOf("Asha", "Rahul"), r.people().map { it.value })
        assertEquals(epoch(2026, 12, 12, 18), r.dates().first().epochMs)
    }

    @Test fun selfNoteWithSeveralKinds() {
        val r = extract("Pay rent ₹15,000 by 5th. I'll call the dentist tomorrow to book an appointment", Direction.SELF)
        assertEquals(listOf("INR 15000"), r.amounts().map { it.value })
        assertEquals("me", r.promises().single().attrs[PromiseAttrs.WHO])
        assertEquals(epoch(2026, 12, 12).toString(), r.promises().single().attrs[PromiseAttrs.DUE])
    }

    @Test fun cabAndHotelDigest() {
        val text = "Trip: Hotel Hyatt booked, check-in 20 Dec. Your Ola ride is booked for 20 Dec at 3 pm."
        val r = extract(text, Direction.INCOMING)
        assertEquals(listOf("hotel", "cab"), r.bookings().map { it.attrs[BookingAttrs.TYPE] })
        assertEquals(epoch(2026, 12, 20).toString(), r.bookings()[0].attrs[BookingAttrs.START])
        assertEquals(epoch(2026, 12, 20, 15).toString(), r.bookings()[1].attrs[BookingAttrs.START])
    }
}
