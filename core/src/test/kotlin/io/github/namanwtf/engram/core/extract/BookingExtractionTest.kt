package io.github.namanwtf.engram.core.extract

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BookingExtractionTest {

    private fun booking(text: String): Extraction =
        extract(text).bookings().let {
            assertEquals(1, it.size, "expected one BOOKING in \"$text\" but got ${it.map { b -> b.value }}")
            it[0]
        }

    private fun assertNoBooking(text: String) {
        val b = extract(text).bookings()
        assertTrue(b.isEmpty(), "unexpected BOOKING in \"$text\": ${b.map { it.value }}")
    }

    // ---- flights ----

    @Test fun indigoFlightWithRoute() {
        val b = booking("IndiGo 6E 512 DEL to BOM on 14 Dec at 06:45")
        assertEquals("flight", b.attrs[BookingAttrs.TYPE])
        assertEquals("Flight 6E-512 DEL→BOM", b.value)
        assertEquals("6E-512", b.attrs[BookingExtraAttrs.NUMBER])
        assertEquals("DEL", b.attrs[BookingAttrs.FROM])
        assertEquals("BOM", b.attrs[BookingAttrs.TO])
        assertEquals(epoch(2026, 12, 14, 6, 45).toString(), b.attrs[BookingAttrs.START])
        assertEquals(epoch(2026, 12, 14, 6, 45), b.epochMs)
    }

    @Test fun flightNumberAndPnrAreSeparate() {
        val b = booking("Your IndiGo flight 6E-512 DEL to BOM is confirmed. PNR: ABC123. Departure 14 Dec 2026 06:45.")
        assertEquals("ABC123", b.attrs[BookingAttrs.REF])
        assertEquals("6E-512", b.attrs[BookingExtraAttrs.NUMBER])
        assertEquals(epoch(2026, 12, 14, 6, 45).toString(), b.attrs[BookingAttrs.START])
        assertEquals(Precision.TIME, b.attrs[DateAttrs.START_PRECISION])
    }

    @Test fun flightWithoutPnrUsesTheNumberAsRef() {
        val b = booking("flight AI101 BLR-DEL tomorrow 9:15 am")
        assertEquals("AI-101", b.attrs[BookingAttrs.REF])
        assertEquals("BLR", b.attrs[BookingAttrs.FROM])
        assertEquals(epoch(2026, 12, 12, 9, 15).toString(), b.attrs[BookingAttrs.START])
    }

    @Test fun arrowRoutes() {
        val b = booking("Booking ID XYZ12345 confirmed for AI 101 BLR->DEL")
        assertEquals("Flight AI-101 BLR→DEL", b.value)
        assertEquals("XYZ12345", b.attrs[BookingAttrs.REF])
        assertNull(b.attrs[BookingAttrs.START])
    }

    @Test fun cityNamesInTheRoute() {
        val b = booking("Your flight AI 101 from Delhi to Mumbai departs on 20 Dec 2026 at 14:35.")
        assertEquals("Delhi", b.attrs[BookingAttrs.FROM])
        assertEquals("Mumbai", b.attrs[BookingAttrs.TO])
        assertEquals(epoch(2026, 12, 20, 14, 35).toString(), b.attrs[BookingAttrs.START])
    }

    @Test fun pipeSeparatedAirlineSms() {
        val b = booking("SpiceJet SG 8169 | BOM-GOI | 22 Dec 2026 | 07:10 | PNR Z9X8Y7")
        assertEquals("Flight SG-8169 BOM→GOI", b.value)
        assertEquals("Z9X8Y7", b.attrs[BookingAttrs.REF])
        assertEquals(epoch(2026, 12, 22, 7, 10).toString(), b.attrs[BookingAttrs.START])
    }

    @Test fun twoLegsAreTwoBookings() {
        val bs = extract("Outbound: flight 6E-512 DEL-BOM 14 Dec 06:45\nReturn: flight 6E-513 BOM-DEL 18 Dec 21:10").bookings()
        assertEquals(2, bs.size)
        assertEquals(listOf("6E-512", "6E-513"), bs.map { it.attrs[BookingExtraAttrs.NUMBER] })
        assertEquals(epoch(2026, 12, 18, 21, 10).toString(), bs[1].attrs[BookingAttrs.START])
    }

    @Test fun bookedOnDateIsNotTheStart() {
        val b = booking("Booked on 10 Dec. Flight 6E-512 DEL-BOM departs 14 Dec")
        assertEquals(epoch(2026, 12, 14).toString(), b.attrs[BookingAttrs.START])
    }

    @Test fun airlineCodeAloneIsNotEnough() {
        assertNoBooking("I am taking AI 101 this semester")
        assertNoBooking("flight is delayed again")
        assertNoBooking("the flight on 12 Dec was great")
    }

    // ---- references ----

    @Test fun pnrOnlyIsAWeakGuess() {
        val b = booking("PNR: ABC123")
        assertEquals("ABC123", b.attrs[BookingAttrs.REF])
        assertEquals("flight", b.attrs[BookingAttrs.TYPE])
        assertTrue(b.confidence < 0.7f)
    }

    @Test fun confirmationCode() = assertEquals("Q7W8E9", booking("Your confirmation code is Q7W8E9, flight departs 3 Jan").attrs[BookingAttrs.REF])

    @Test fun ordinaryWordsAreNotReferences() = assertNoBooking("Booking ID is pending approval")

    // ---- trains and buses ----

    @Test fun trainWithPnr() {
        val b = booking("Train 12951 Mumbai Rajdhani. PNR 4521896321. Journey date 15-Dec-2026")
        assertEquals("train", b.attrs[BookingAttrs.TYPE])
        assertEquals("4521896321", b.attrs[BookingAttrs.REF])
        assertEquals("12951", b.attrs[BookingExtraAttrs.NUMBER])
        assertEquals(epoch(2026, 12, 15).toString(), b.attrs[BookingAttrs.START])
    }

    @Test fun tenDigitPnrIsATrain() {
        val b = booking("PNR 4521896321 confirmed")
        assertEquals("train", b.attrs[BookingAttrs.TYPE])
    }

    @Test fun busTicket() {
        val b = booking("Your bus ticket is confirmed. Departs 25 Dec at 9:30 PM from Bangalore to Chennai")
        assertEquals("bus", b.attrs[BookingAttrs.TYPE])
        assertEquals("Bangalore", b.attrs[BookingAttrs.FROM])
        assertEquals("Chennai", b.attrs[BookingAttrs.TO])
        assertEquals(epoch(2026, 12, 25, 21, 30).toString(), b.attrs[BookingAttrs.START])
    }

    // ---- hotels and cabs ----

    @Test fun hotelCheckIn() {
        val b = booking("Hotel Taj booked. Check-in 14 Dec, check-out 16 Dec.")
        assertEquals("hotel", b.attrs[BookingAttrs.TYPE])
        assertEquals("Hotel Taj check-in 2026-12-14", b.value)
        assertEquals(epoch(2026, 12, 14).toString(), b.attrs[BookingAttrs.START])
        assertEquals(Precision.DAY, b.attrs[DateAttrs.START_PRECISION])
    }

    @Test fun hotelBookedWithoutADate() {
        val b = booking("Your hotel booking at Hyatt is confirmed")
        assertEquals("hotel", b.attrs[BookingAttrs.TYPE])
        assertNull(b.attrs[BookingAttrs.START])
    }

    @Test fun webCheckInIsNotAHotel() {
        val types = extract("Web check-in is open for AI 101 DEL-BOM on 14 Dec").bookings().map { it.attrs[BookingAttrs.TYPE] }
        assertEquals(listOf("flight"), types)
    }

    @Test fun uberRide() {
        val b = booking("Your Uber ride is arriving at 9:30 am")
        assertEquals("cab", b.attrs[BookingAttrs.TYPE])
        assertEquals("Cab (Uber)", b.value)
        assertEquals(epoch(2026, 12, 11, 9, 30).toString(), b.attrs[BookingAttrs.START])
    }

    @Test fun olaRideBooked() = assertEquals("Cab (Ola)", booking("Dear Customer, your Ola ride is booked.").value)

    // ---- appointments and events ----

    @Test fun appointmentWithDoctor() {
        val b = booking("appointment with Dr. Rao on 3 Jan at 4 pm")
        assertEquals("appointment", b.attrs[BookingAttrs.TYPE])
        assertEquals("Appointment with Dr. Rao", b.value)
        assertEquals(epoch(2027, 1, 3, 16).toString(), b.attrs[BookingAttrs.START])
    }

    @Test fun dentistTomorrow() {
        val b = booking("dentist tomorrow 5pm")
        assertEquals("appointment", b.attrs[BookingAttrs.TYPE])
        assertEquals("Dentist appointment", b.value)
        assertEquals(epoch(2026, 12, 12, 17).toString(), b.attrs[BookingAttrs.START])
    }

    @Test fun reminderSms() {
        val text = "Reminder: your appointment with Dr. Mehta is on 15-Dec at 11:30 AM"
        val b = booking(text)
        assertEquals("Appointment with Dr. Mehta", b.value)
        assertEquals(epoch(2026, 12, 15, 11, 30).toString(), b.attrs[BookingAttrs.START])
        assertEquals("appointment", b.span(text))
    }

    @Test fun appointmentWithoutADateIsStillAppointmentButWeaker() {
        val b = booking("Your appointment is confirmed")
        assertEquals("appointment", b.attrs[BookingAttrs.TYPE])
        assertNull(b.attrs[BookingAttrs.START])
        assertTrue(b.confidence < 0.7f)
    }

    @Test fun meetingAtThreePm() {
        val b = booking("meeting at 3pm")
        assertEquals("event", b.attrs[BookingAttrs.TYPE])
        assertEquals(epoch(2026, 12, 11, 15).toString(), b.attrs[BookingAttrs.START])
    }

    @Test fun meetingWithAPerson() {
        val b = booking("I have a meeting with Priya next Tuesday at 3 pm")
        assertEquals("Meeting with Priya", b.value)
        assertEquals(epoch(2026, 12, 15, 15).toString(), b.attrs[BookingAttrs.START])
    }

    @Test fun meetingWithoutADateIsNotABooking() {
        assertNoBooking("great meeting you")
        assertNoBooking("the meeting went well")
    }

    @Test fun hinglishMeetingBorrowsTheDayFromTheDateWord() {
        val b = booking("parso meeting hai 5 baje")
        assertEquals(epoch(2026, 12, 13, 17).toString(), b.attrs[BookingAttrs.START])
    }

    @Test fun devanagariMeeting() {
        val b = booking("सोमवार को मीटिंग है")
        assertEquals("event", b.attrs[BookingAttrs.TYPE])
        assertEquals(epoch(2026, 12, 14).toString(), b.attrs[BookingAttrs.START])
    }

    @Test fun questionedMeetingIsWeaker() {
        val asked = extract("meeting tomorrow at 5?").bookings().single().confidence
        val said = extract("meeting tomorrow at 5").bookings().single().confidence
        assertTrue(asked < said)
    }
}
