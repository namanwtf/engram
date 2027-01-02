package io.github.namanwtf.engram.core.contacts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ContactRulesTest {

    @Test fun parsesAFullDate() {
        val d = ContactRules.parseEventDate("1990-04-20")
        assertEquals(EventDate(4, 20, 1990), d)
    }

    @Test fun parsesANoYearBirthday() {
        assertEquals(EventDate(4, 20, null), ContactRules.parseEventDate("--04-20"))
    }

    @Test fun rejectsRubbishAndOutOfRangeDates() {
        assertNull(ContactRules.parseEventDate(null))
        assertNull(ContactRules.parseEventDate(""))
        assertNull(ContactRules.parseEventDate("not a date"))
        assertNull(ContactRules.parseEventDate("1990-13-20")) // month 13
        assertNull(ContactRules.parseEventDate("1990-04-40")) // day 40
        assertNull(ContactRules.parseEventDate("2020/04/20")) // wrong separator
    }

    @Test fun nextOccurrenceIsThisYearWhenItHasNotPassed() {
        val today = LocalDate.of(2027, 1, 2)
        assertEquals(LocalDate.of(2027, 4, 20), ContactRules.nextOccurrence(4, 20, today))
    }

    @Test fun nextOccurrenceRollsToNextYearWhenItHasPassed() {
        val today = LocalDate.of(2027, 5, 1)
        assertEquals(LocalDate.of(2028, 4, 20), ContactRules.nextOccurrence(4, 20, today))
    }

    @Test fun todayItselfCountsAsTheNextOccurrence() {
        val today = LocalDate.of(2027, 4, 20)
        assertEquals(today, ContactRules.nextOccurrence(4, 20, today))
    }

    @Test fun leapDayBirthdayIsClampedInACommonYear() {
        // 2027 is not a leap year: Feb 29 clamps to Feb 28 so the reminder still lands once a year
        val today = LocalDate.of(2027, 1, 1)
        assertEquals(LocalDate.of(2027, 2, 28), ContactRules.nextOccurrence(2, 29, today))
        // 2028 is a leap year: it lands on the real day
        assertEquals(LocalDate.of(2028, 2, 29), ContactRules.nextOccurrence(2, 29, LocalDate.of(2028, 1, 1)))
    }

    @Test fun upcomingKeepsOnlyWhatFallsInTheWindowSoonestFirst() {
        val today = LocalDate.of(2027, 1, 2)
        val events = listOf(
            ContactEvent("Asha", ContactEventKind.BIRTHDAY, 1, 10, 1990, "111"),    // 8 days out — in
            ContactEvent("Ben", ContactEventKind.ANNIVERSARY, 1, 5, null, "222"),   // 3 days out — in
            ContactEvent("Cara", ContactEventKind.BIRTHDAY, 6, 1, 1985, "333"),     // months out — out
        )
        val got = ContactRules.upcoming(events, today, horizonDays = 14)
        assertEquals(listOf("Ben", "Asha"), got.map { it.event.name })
        assertEquals(2027, got[0].occurrenceYear)
        assertEquals(1, got[0].occurrenceMonth)
        assertEquals(5, got[0].occurrenceDay)
    }

    @Test fun upcomingIncludesTheHorizonDayAndDropsBadDates() {
        val today = LocalDate.of(2027, 1, 2)
        val events = listOf(
            ContactEvent("Edge", ContactEventKind.BIRTHDAY, 1, 9, null),            // exactly 7 days out — in (inclusive)
            ContactEvent("Bad", ContactEventKind.BIRTHDAY, 13, 40, null),           // out of range — dropped
        )
        val got = ContactRules.upcoming(events, today, horizonDays = 7)
        assertEquals(listOf("Edge"), got.map { it.event.name })
    }

    @Test fun normalizeNameTrimsCollapsesAndLowercases() {
        assertEquals("asha menon", ContactRules.normalizeName("  Asha   Menon "))
        assertEquals(ContactRules.normalizeName("ASHA menon"), ContactRules.normalizeName("asha   MENON"))
    }

    @Test fun aContactWithNoReachIsNotSendable() {
        assertTrue(Contact("Asha", phone = "111").sendable)
        assertTrue(!Contact("Asha").sendable)
    }
}
