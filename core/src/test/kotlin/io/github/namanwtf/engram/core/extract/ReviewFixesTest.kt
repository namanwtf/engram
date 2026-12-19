package io.github.namanwtf.engram.core.extract

import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Regression tests for the second review of the rules extractor. The clock is Friday 2026-12-11 10:00 IST (see TestSupport). */
class ReviewFixesTest {

    // ---------- S1: Unicode space separators ----------

    @Test fun narrowNoBreakSpaceBeforePmIsATimeSeparator() {
        assertDate("Dinner on 15 Dec at 10:30 PM", epoch(2026, 12, 15, 22, 30), "time")
    }

    @Test fun otherUnicodeSpacesAreSpaces() {
        for (sp in listOf(" ", " ", "　", " ", " ", " ")) {
            assertDate("Dinner${sp}on${sp}15${sp}Dec${sp}at${sp}10:30${sp}PM", epoch(2026, 12, 15, 22, 30), "time")
        }
    }

    @Test fun unicodeSpacesKeepOffsetsValid() {
        val text = "Call me tomorrow at 5 pm"
        val d = extract(text).dates().single()
        assertEquals(text.substring(d.start, d.end), d.value)
        assertEquals(epoch(2026, 12, 12, 17), d.epochMs)
    }

    // ---------- S2: cancelled and delayed bookings ----------

    @Test fun aCancelledBookingIsNotTrusted() {
        val text = "Your IndiGo flight 6E-512 PNR ABC123 has been cancelled. Refund of Rs 5000 will be credited."
        val b = extract(text, Direction.INCOMING).bookings()
        assertTrue(b.all { it.confidence < 0.6f }, "bookings: ${b.map { it.value to it.confidence }}")
        assertTrue(b.all { it.attrs[BookingExtraAttrs.STATUS] == "cancelled" })
    }

    @Test fun aCancellationInTheNextSentenceCounts() {
        val text = "Hotel booking at Taj Palace for 14 Dec.\nWe regret that your booking has been cancelled."
        val b = extract(text, Direction.INCOMING).bookings()
        assertTrue(b.isNotEmpty())
        assertTrue(b.all { it.confidence < 0.6f })
    }

    @Test fun aDelayedFlightIsFlaggedDelayed() {
        val b = extract("IndiGo 6E-512 DEL to BOM has been delayed to 18:30 on 15 Dec.", Direction.INCOMING).bookings()
        assertTrue(b.isNotEmpty())
        assertTrue(b.all { it.confidence < 0.6f && it.attrs[BookingExtraAttrs.STATUS] == "delayed" })
    }

    @Test fun cancellationPolicyBoilerplateDoesNotSpoilARealBooking() {
        val text = "Your hotel booking is confirmed. Check-in 14 Dec 2026. Free cancellation until 12 Dec. Cancellation policy applies. To cancel, visit the app."
        val b = extract(text, Direction.INCOMING).bookings().single()
        assertTrue(b.confidence >= 0.8f, "confidence ${b.confidence}")
        assertNull(b.attrs[BookingExtraAttrs.STATUS])
    }

    @Test fun cancellationInstructionsOnAnAppointmentAreNotACancellation() {
        for (t in listOf(
            "Reminder: appointment with Dr. Mehta on 15 Dec at 11:30 AM. Please cancel 24 hours in advance if you cannot attend.",
            "Your appointment is on 15 Dec at 11:30 AM. Reply C to cancel.",
            "Appointment with Dr. Mehta on 15 Dec at 11:30 AM. You can reschedule or cancel from the app.",
        )) {
            val b = extract(t, Direction.INCOMING).bookings().single()
            assertTrue(b.confidence >= 0.8f, "$t -> ${b.confidence}")
            assertNull(b.attrs[BookingExtraAttrs.STATUS], t)
        }
    }

    @Test fun aLiveFlightHasNoStatus() {
        val b = extract("Your IndiGo flight 6E-512 DEL to BOM is confirmed. PNR: ABC123. Departure 14 Dec 2026 06:45.", Direction.INCOMING).bookings().single()
        assertNull(b.attrs[BookingExtraAttrs.STATUS])
        assertTrue(b.confidence >= 0.9f)
    }

    // ---------- S3: the start precision travels with the booking ----------

    @Test fun aDateOnlyBookingStartSaysSo() {
        val b = extract("Hotel Taj booked. Check-in 14 Dec, check-out 16 Dec.", Direction.INCOMING).bookings().single()
        assertEquals(epoch(2026, 12, 14), b.epochMs)
        assertEquals(Precision.DAY, b.attrs[DateAttrs.START_PRECISION])
        assertEquals(b.epochMs.toString(), b.attrs[BookingAttrs.START])
    }

    @Test fun aBookingWithATimeSaysTime() {
        val b = extract("Your IndiGo flight 6E-512 DEL to BOM. PNR: ABC123. Departure 14 Dec 2026 06:45.", Direction.INCOMING).bookings().single()
        assertEquals(Precision.TIME, b.attrs[DateAttrs.START_PRECISION])
    }

    // ---------- S4: a time straight after a label ----------

    @Test fun timeAfterAColonLabel() {
        assertDate("Dep:17:00 on 15 Dec", epoch(2026, 12, 15, 17), "time")
        assertDate("Time:09:30 on 15 Dec", epoch(2026, 12, 15, 9, 30), "time")
        assertDate("Departure:17:00 15 Dec 2026", epoch(2026, 12, 15, 17), "time")
        assertDate("Dinner:8pm on 15 Dec", epoch(2026, 12, 15, 20), "time")
    }

    @Test fun secondsAreStillNotMinutes() {
        val d = extract("Logged at 10:30:45 today").dates()
        assertTrue(d.none { it.value.contains("30:45") }, "dates: ${d.map { it.value }}")
    }

    // ---------- S5: time zones ----------

    @Test fun pacificTimeIsConvertedToTheDeviceZone() {
        assertDate("Call at 9am PST on 15 Dec", ZonedDateTime.of(2026, 12, 15, 9, 0, 0, 0, java.time.ZoneOffset.ofHours(-8)).toInstant().toEpochMilli(), "time")
    }

    @Test fun utcAndOffsets() {
        val utc = ZonedDateTime.of(2026, 12, 15, 15, 0, 0, 0, ZoneId.of("UTC")).toInstant().toEpochMilli()
        assertDate("Meeting 15 Dec 2026 15:00 UTC", utc, "time")
        assertDate("Meeting 15 Dec 2026 15:00 GMT", utc, "time")
        assertDate("Meeting 15 Dec 2026 20:30 UTC+5:30", utc, "time")
        assertDate("Meeting 15 Dec 2026 10:00 UTC-05:00", utc, "time")
        assertDate("Meeting 15 Dec 2026 4pm CET", ZonedDateTime.of(2026, 12, 15, 15, 0, 0, 0, ZoneId.of("UTC")).toInstant().toEpochMilli(), "time")
    }

    @Test fun theZoneSuffixIsPartOfTheSpan() {
        val text = "Standup at 9am PST tomorrow"
        val d = extract(text).dates().single()
        assertTrue(d.value.contains("PST"), d.value)
    }

    @Test fun ambiguousAbbreviationsAreFlaggedAndLessSure() {
        val d = singleDate("Call at 5pm CST on 15 Dec")
        assertEquals("true", d.attrs[DateAttrs.AMBIGUOUS])
        assertTrue(d.confidence <= 0.75f)
        assertEquals(ZonedDateTime.of(2026, 12, 15, 17, 0, 0, 0, java.time.ZoneOffset.ofHours(-6)).toInstant().toEpochMilli(), d.epochMs)
    }

    @Test fun istOnAnIndianDeviceIsNotAmbiguous() {
        val d = singleDate("Call at 5pm IST on 15 Dec")
        assertNull(d.attrs[DateAttrs.AMBIGUOUS])
        assertEquals(epoch(2026, 12, 15, 17), d.epochMs)
    }

    @Test fun istOnAnotherDeviceZoneIsFlagged() {
        val ny = ZonedDateTime.of(2026, 12, 11, 10, 0, 0, 0, ZoneId.of("America/New_York"))
        val d = extract("Call at 5pm IST on 15 Dec", now = ny).dates().single()
        assertEquals("true", d.attrs[DateAttrs.AMBIGUOUS])
        assertEquals(epoch(2026, 12, 15, 17, zone = IST), d.epochMs)
    }

    @Test fun twentyFourHourTimeWithZone() {
        assertDate("Departs 15 Dec 2026 at 06:45 IST", epoch(2026, 12, 15, 6, 45), "time")
        assertDate("Departs 15 Dec 2026 at 06:45 hrs", epoch(2026, 12, 15, 6, 45), "time")
    }

    // ---------- S6: quoted replies ----------

    @Test fun greaterThanLinesAreQuotes() {
        val text = "Sounds good.\n> Can you send the deck by Friday?\n> I'll call you tomorrow at 5pm\nThanks"
        val r = extract(text, Direction.INCOMING)
        assertEquals(emptyList(), r.questions())
        assertEquals(emptyList(), r.promises())
        assertEquals(emptyList(), r.dates())
    }

    @Test fun textAfterOnWroteIsQuoted() {
        val text = "I'll send it on Friday.\n\nOn Mon, Dec 7, 2026 at 5:00 PM Asha <asha@example.com> wrote:\nCan you call me tomorrow at 6pm?\nI'll be at Taj Hotel on 20 Dec."
        val r = extract(text)
        assertEquals(1, r.promises().size)
        assertEquals(emptyList(), r.questions())
        assertEquals(1, r.dates().size)
        assertEquals("Friday", r.dates()[0].value)
    }

    @Test fun onWroteHeaderWrappedOverTwoLines() {
        val text = "Will do tomorrow.\nOn Mon, 7 Dec 2026 at 17:00, Asha Rao\n<asha@example.com> wrote:\n> meet on 20 Dec at 5pm"
        val r = extract(text)
        assertEquals(listOf("tomorrow"), r.dates().map { it.value })
    }

    @Test fun originalMessageBlockIsQuoted() {
        val text = "Ok, I'll call you tomorrow.\n\n-----Original Message-----\nFrom: Asha\nSent: Monday, 7 December 2026 5:00 PM\nSubject: Flight 6E-512 on 14 Dec\n\nCan you confirm?"
        val r = extract(text)
        assertEquals(1, r.promises().size)
        assertEquals(emptyList(), r.questions())
        assertEquals(emptyList(), r.bookings())
        assertEquals(listOf("tomorrow"), r.dates().map { it.value })
    }

    @Test fun outlookStyleHeaderBlockIsQuoted() {
        val text = "Thanks!\nFrom: Asha Rao\nSent: Monday, 7 December 2026 5:00 PM\nTo: Naman\nSubject: Lunch\n\nLet's meet on 20 Dec at 1pm. Can you come?"
        val r = extract(text)
        assertEquals(emptyList(), r.dates())
        assertEquals(emptyList(), r.questions())
    }

    @Test fun aForwardedMessageIsKept() {
        val text = "---------- Forwarded message ---------\nFrom: IndiGo\nDate: Mon, 7 Dec 2026\nSubject: Booking\n\nYour IndiGo flight 6E-512 DEL to BOM is confirmed. PNR: ABC123. Departure 14 Dec 2026 06:45."
        assertEquals(1, extract(text, Direction.INCOMING).bookings().size)
    }

    @Test fun quotedTextKeepsSpansOfTheRestValid() {
        val text = "> quoted line\nI'll send it Friday"
        val p = extract(text).promises().single()
        assertEquals("I'll send it Friday", text.substring(p.start, p.end))
    }

    // ---------- S7: "meeting" as a noun ----------

    @Test fun greatMeetingOnMondayIsNotABooking() {
        for (t in listOf(
            "Great meeting on Monday",
            "Nice meeting you yesterday",
            "Good meeting with you on Monday",
            "It was a pleasure meeting you on Friday",
            "Thanks for the meeting on Friday",
            "Enjoyed the dinner on Saturday",
            "Lovely meeting you on Monday at the cafe",
        )) {
            assertEquals(emptyList(), extract(t).bookings(), t)
        }
    }

    @Test fun aScheduledMeetingStillIs() {
        for (t in listOf(
            "Meeting with Asha on Monday at 5pm",
            "The meeting is scheduled for Monday at 5pm",
            "Meeting at 5pm tomorrow",
            "Good, meeting on Monday at 5pm then",
        )) {
            assertEquals(1, extract(t).bookings().size, t)
        }
    }

    @Test fun aPastMeetingIsLessSure() {
        val b = extract("The meeting was on Monday").bookings()
        assertTrue(b.all { it.confidence < 0.6f }, "bookings: ${b.map { it.confidence }}")
    }

    // ---------- S8: "check in" ----------

    @Test fun checkInWithTheTeamIsNotAHotel() {
        for (t in listOf(
            "I'll check in at 3 with the team",
            "Let me check in with you tomorrow",
            "I will check in on Monday",
            "Can we check in at 4pm?",
            "check in with Asha at 5",
        )) {
            assertEquals(emptyList(), extract(t).bookings(), t)
        }
    }

    @Test fun hotelCheckInStillWorks() {
        assertEquals("hotel", extract("Hotel Taj booked. Check-in 14 Dec, check-out 16 Dec.").bookings().single().attrs[BookingAttrs.TYPE])
        assertEquals("hotel", extract("Your stay: check in on 14 Dec 2026 from 2pm").bookings().single().attrs[BookingAttrs.TYPE])
        assertEquals("hotel", extract("Room confirmed, check-in at 2pm").bookings().single().attrs[BookingAttrs.TYPE])
    }

    // ---------- S9, S10: version strings, addresses and ambiguous numeric dates ----------

    @Test fun versionNumbersAndAddressesAreNotDates() {
        for (t in listOf(
            "version 2.5.10 is out",
            "update to v1.2.26",
            "released 1.2.26",
            "ssh 10.2.15.3",
            "ping 192.168.1.1 now",
            "build 3.4.5.6",
            "v10.2.2026.1",
            "App v2.5.10",
        )) {
            assertNoDate(t)
        }
    }

    @Test fun dottedDatesNeedAFourDigitYear() {
        assertDate("due 5.12.2026", epoch(2026, 12, 5))
        assertDate("due 25.12.2026", epoch(2026, 12, 25), "day")
    }

    @Test fun slashAndDashDatesWithTwoDigitYearsStillWork() {
        assertDate("Rs 450 debited on 25-12-26", epoch(2026, 12, 25), "day")
        assertDate("on 25/12/26", epoch(2026, 12, 25), "day")
    }

    @Test fun dayMonthVersusMonthDayIsFlagged() {
        val d = singleDate("Meet on 03/04/2026")
        assertEquals("true", d.attrs[DateAttrs.AMBIGUOUS])
        assertEquals(0.7f, d.confidence)
        assertEquals(epoch(2026, 4, 3), d.epochMs) // dd/mm is the Indian reading
        val e = singleDate("Meet on 11-12-26")
        assertEquals("true", e.attrs[DateAttrs.AMBIGUOUS])
        assertEquals(epoch(2026, 12, 11), e.epochMs)
    }

    @Test fun unambiguousNumericDatesKeepTheirConfidence() {
        for (t in listOf("Meet on 13/04/2026", "Meet on 05/05/2026", "Meet on 25/12/2026", "Meet on 2026-04-03")) {
            val d = singleDate(t)
            assertNull(d.attrs[DateAttrs.AMBIGUOUS], t)
            assertTrue(d.confidence >= 0.9f, t)
        }
        assertEquals(epoch(2026, 4, 13), singleDate("Meet on 04/13/2026").epochMs)
    }

    @Test fun threeSlashTwoDigitsIsAtMostAFlaggedGuess() {
        val d = extract("03/04/05").dates()
        assertTrue(d.all { it.attrs[DateAttrs.AMBIGUOUS] == "true" && it.confidence <= 0.7f }, "dates: ${d.map { it.value to it.confidence }}")
    }

    // ---------- S11: past tense year-less dates ----------

    @Test fun aPastTenseDateWithoutAYearIsTheLastOccurrence() {
        assertDate("paid on 5 Dec", epoch(2026, 12, 5), "day")
        assertDate("Rs 450 debited on 5 Dec", epoch(2026, 12, 5), "day")
        assertDate("I paid the rent on Dec 5", epoch(2026, 12, 5), "day")
        assertDate("We met on 5 Dec", epoch(2026, 12, 5), "day")
    }

    @Test fun aPastTenseDateLaterInTheYearIsLastYear() {
        assertDate("My birthday was on 25 Dec", epoch(2025, 12, 25), "day")
    }

    @Test fun aFutureDateWithoutAYearStillRollsForward() {
        assertDate("flight on 5 Dec", epoch(2027, 12, 5), "day")
        assertDate("due by 5 Dec", epoch(2027, 12, 5), "day")
    }

    @Test fun aDueDateSaidInThePastIsTheOneJustGone() {
        // D316: "was" outweighs "due" for a day of this year a few weeks back
        assertDate("Your electricity bill was due on 2 Dec", epoch(2026, 12, 2), "day")
        assertDate("बिजली का बिल 2 दिसंबर को देय था", epoch(2026, 12, 2), "day")
        assertDate("bijli ka bill 2 dec ko due tha", epoch(2026, 12, 2), "day")
        assertDate("payment 2 dec tak karna thi", epoch(2026, 12, 2), "day")
        assertDate("Your bill was due on 2 Dec. Please pay Rs 500 immediately.", epoch(2026, 12, 2), "day")
        assertDate("Your plan expired on 2 Dec", epoch(2026, 12, 2), "day")
    }

    @Test fun withoutAPastMarkerTheDayIsStillAhead() {
        assertDate("Your electricity bill is due on 2 Dec", epoch(2027, 12, 2), "day")
        assertDate("बिल 2 दिसंबर तक देय है", epoch(2027, 12, 2), "day")
    }

    @Test fun lastYearBesideADayIsTheYearBefore() {
        assertDate("I visited Goa on 20 Dec last year", epoch(2025, 12, 20), "day")
        assertDate("Paid the rent on 5 Dec last year", epoch(2025, 12, 5), "day")
        assertDate("pichhle saal 20 dec ko Goa gaye the", epoch(2025, 12, 20), "day")
        assertDate("पिछले साल 20 दिसंबर को", epoch(2025, 12, 20), "day")
    }

    @Test fun aPastMarkerNeverRollsADayIntoNextYearHoweverFarBack() {
        // D316: months back is still this year's day gone, never next year's
        assertDate("The fee was due by 5 Jan", epoch(2026, 1, 5), "day")
        assertDate("Rent of Rs 15,000 was due on 5 Sep. Pay now to avoid a late fee.", epoch(2026, 9, 5), "day")
        assertDate("kiraya 5 sep ko due tha", epoch(2026, 9, 5), "day")
        assertDate("किराया 5 सितंबर को देय था", epoch(2026, 9, 5), "day")
    }

    @Test fun onlyTheWordsNextToTheDateDecideTheTense() {
        val ds = extract("Paid on 5 Dec; flight on 15 Jan").dates()
        assertEquals(listOf(epoch(2026, 12, 5), epoch(2027, 1, 15)), ds.map { it.epochMs })
    }

    // ---------- S12: Devanagari digits in dates ----------

    @Test fun devanagariDigitsInDates() {
        assertDate("१५ दिसंबर २०२६", epoch(2026, 12, 15), "day")
        assertDate("मीटिंग १५ दिसंबर को", epoch(2026, 12, 15), "day")
        assertDate("तारीख २०२६-१२-१५", epoch(2026, 12, 15), "day")
        assertDate("१५/१२/२०२६", epoch(2026, 12, 15), "day")
        assertDate("दिसंबर १५, २०२६", epoch(2026, 12, 15), "day")
    }

    @Test fun devanagariDigitsInTimeAndDateTogether() {
        assertDate("१५ दिसंबर को ५ बजे", epoch(2026, 12, 15, 17), "time")
    }

    // ---------- S13: a PNR shared by both legs ----------

    @Test fun aRoundTripSharesItsPnr() {
        val text = "PNR ABC123. Flight 6E-512 DEL to BOM on 14 Dec 2026 06:45. Flight 6E-513 BOM to DEL on 20 Dec 2026 18:00."
        val b = extract(text, Direction.INCOMING).bookings()
        assertEquals(2, b.size, b.joinToString { it.value })
        assertEquals(listOf("ABC123", "ABC123"), b.map { it.attrs[BookingAttrs.REF] })
        assertEquals(listOf("6E-512", "6E-513"), b.map { it.attrs[BookingExtraAttrs.NUMBER] })
        assertEquals(listOf(epoch(2026, 12, 14, 6, 45), epoch(2026, 12, 20, 18)), b.map { it.epochMs })
    }

    @Test fun twoPnrsStayWithTheirOwnLegs() {
        val text = "Flight 6E-512 DEL to BOM on 14 Dec 2026 06:45. PNR ABC123.\n\nFlight 6E-513 BOM to DEL on 20 Dec 2026 18:00. PNR XYZ789."
        val b = extract(text, Direction.INCOMING).bookings()
        assertEquals(listOf("ABC123", "XYZ789"), b.map { it.attrs[BookingAttrs.REF] })
    }

    @Test fun aSingleFlightWithoutPnrKeepsTheNumberAsRef() {
        val b = extract("Your IndiGo flight 6E-512 DEL to BOM departs 14 Dec 2026 06:45", Direction.INCOMING).bookings().single()
        assertEquals("6E-512", b.attrs[BookingAttrs.REF])
    }

    // ---------- S14: entity false positives ----------

    @Test fun labelsAreNotPeople() {
        val text = "Passenger: Asha Rao\nCustomer: Priya Nair\nReturn: Delhi to Mumbai on 20 Dec\nDeparture: 5pm today\nArrival: 7pm\nPickup: Gate 4"
        val names = extract(text).people().map { it.value }
        for (bad in listOf("Passenger", "Customer", "Return", "Departure", "Arrival", "Pickup")) {
            assertTrue(names.none { it.contains(bad) }, "$bad was taken for a person: $names")
        }
    }

    @Test fun placeWordsAreNotPeople() {
        for (t in listOf(
            "We stayed at the Taj Palace hotel last week",
            "Meet me at Park Avenue at 5",
            "Booked Hotel Taj Palace for you",
            "dinner at Grand Palace tomorrow",
            "I live on Sunset Avenue near the mall",
        )) {
            val names = extract(t).people().map { it.value }
            assertTrue(names.none { it.contains("Palace") || it.contains("Avenue") || it.contains("Park") }, "$t -> $names")
        }
    }

    @Test fun senderLinesNeedAChatLine() {
        val labels = extract("Fare: 500\nSeat: 12A\nGate: 4\nBalance: 1200\nTotal Amount: Rs 500").people()
        assertEquals(emptyList(), labels.map { it.value })
        val chat = extract("Asha: ok will do\nRahul: see you at 5").people().map { it.value }
        assertTrue("Asha" in chat && "Rahul" in chat, "people: $chat")
    }

    // ---------- S15: questions to a group, OTP and promo text ----------

    @Test fun questionsToAGroupAreLessSure() {
        for (t in listOf("Can anyone send the deck?", "Hey guys, who is coming tonight?", "Did everyone get the email?", "Can you all review this?")) {
            val q = extract(t, Direction.INCOMING).questions().single()
            assertTrue(q.confidence < 0.6f, "$t -> ${q.confidence}")
        }
    }

    @Test fun otpAndPromoQuestionsAreLessSure() {
        for (t in listOf(
            "Your OTP is 123456. Did you not request this? Call 1800 123 456",
            "Use code SAVE50 today. Want 50% off your next order?",
            "Flat 30% off on shoes! Ready to shop?",
            "Verification code 4821. Is this you?",
        )) {
            val q = extract(t, Direction.INCOMING).questions()
            assertTrue(q.isNotEmpty(), t)
            assertTrue(q.all { it.confidence < 0.6f }, "$t -> ${q.map { it.confidence }}")
        }
    }

    @Test fun anOrdinaryQuestionKeepsItsConfidence() {
        val q = extract("Can you send the deck by Friday?", Direction.INCOMING).questions().single()
        assertTrue(q.confidence >= 0.8f)
    }

    // ---------- nits ----------

    @Test fun midnightIsTheComingMidnight() {
        assertDate("Let's meet at midnight", epoch(2026, 12, 12, 0), "time")
        assertDate("Party tomorrow at midnight", epoch(2026, 12, 12, 0), "time")
        assertDate("12 baje raat ko milte hain", epoch(2026, 12, 12, 0), "time")
    }

    @Test fun hrsMakesAClockTimeExplicit() {
        val d = singleDate("Report at 9:30 hrs")
        assertEquals(epoch(2026, 12, 11, 9, 30), d.epochMs)
        assertTrue(d.confidence >= 0.9f)
        assertNotNull(d.epochMs)
    }

    @Test fun duplicateLexiconEntriesAreGone() {
        assertEquals(1, Lexicon.MONTHS.map.keys.count { it == "october" })
        assertDate("on 5 october 2026", epoch(2026, 10, 5))
    }
}
