package io.github.namanwtf.engram.ui.state

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

class LoopsModelTest {
    private val zone = ZoneId.of("Asia/Kolkata")

    @Test fun aSnoozeEndsOnTheMorningOfTheDayPicked() {
        val until = LoopsModel.snoozeUntil(LocalDate.of(2026, 12, 20), zone)
        assertEquals(ZonedDateTime.of(2026, 12, 20, 6, 0, 0, 0, zone).toInstant().toEpochMilli(), until)
    }

    @Test fun theQuickChoicesCountFromTodayInThePhonesZone() {
        // 23:30 on the 13th in India is still the 13th there (18:00 UTC)
        val now = ZonedDateTime.of(2026, 12, 13, 23, 30, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals(listOf(LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 16), LocalDate.of(2026, 12, 20)), LoopsModel.quickDays(now, zone))
    }
}
