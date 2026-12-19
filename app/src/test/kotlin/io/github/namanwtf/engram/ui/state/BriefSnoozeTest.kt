package io.github.namanwtf.engram.ui.state

import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

/** "Tomorrow" on a loop of the brief (D164): the snooze ends on the morning of the day picked. */
class BriefSnoozeTest {
    private val zone = ZoneId.of("Asia/Kolkata")

    @Test fun aSnoozeEndsOnTheMorningOfTheDayPicked() {
        val until = BriefModel.snoozeUntil(LocalDate.of(2026, 12, 20), zone)
        assertEquals(ZonedDateTime.of(2026, 12, 20, 6, 0, 0, 0, zone).toInstant().toEpochMilli(), until)
    }
}
