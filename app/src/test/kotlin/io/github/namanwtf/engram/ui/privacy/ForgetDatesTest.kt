package io.github.namanwtf.engram.ui.privacy

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

/** The moments Forget by date covers (D423): both days whole, by the phone's clock, and never past the moment of the count. */
class ForgetDatesTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun at(y: Int, m: Int, d: Int, h: Int = 0, mi: Int = 0) = ZonedDateTime.of(y, m, d, h, mi, 0, 0, zone).toInstant().toEpochMilli()
    private val now = at(2026, 12, 11, 11, 30)

    @Test fun bothDaysAreIncludedInFull() {
        val (from, until) = keptRange(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30), zone, now)
        assertEquals(at(2026, 11, 1), from, "from midnight at the start of the first day")
        assertEquals(at(2026, 12, 1), until, "until midnight at the end of the last day, not included")
    }

    @Test fun oneDayIsThatWholeDay() {
        val (from, until) = keptRange(LocalDate.of(2026, 12, 9), LocalDate.of(2026, 12, 9), zone, now)
        assertEquals(at(2026, 12, 9), from)
        assertEquals(at(2026, 12, 10), until)
    }

    @Test fun theBeginningHasNoStart() {
        assertEquals(Long.MIN_VALUE, keptRange(null, LocalDate.of(2026, 12, 1), zone, now).first)
    }

    @Test fun todayStopsAtTheCountNotAtMidnight() {
        // what is kept after the count is not forgotten uncounted; what was kept at the very moment of the count is
        assertEquals(now + 1, keptRange(LocalDate.of(2026, 12, 11), LocalDate.of(2026, 12, 11), zone, now).second)
    }

    @Test fun theDaysFollowThePhonesClock() {
        val utc = ZoneId.of("UTC")
        val (from, until) = keptRange(LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 1), utc, now)
        assertEquals(at(2026, 11, 1, 5, 30), from, "midnight in UTC is 5:30 in India")
        assertEquals(at(2026, 11, 2, 5, 30), until)
    }
}
