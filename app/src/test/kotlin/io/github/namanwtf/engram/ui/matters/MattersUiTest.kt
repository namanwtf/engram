package io.github.namanwtf.engram.ui.matters

import io.github.namanwtf.engram.core.matters.Shown
import io.github.namanwtf.engram.ui.common.Format
import io.github.namanwtf.engram.ui.state.kindRes
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MattersUiTest {
    private val saved = Format.clock

    @AfterTest fun restore() { Format.clock = saved }

    @Test fun everyKindAThingIsShownAsHasItsOwnWords() {
        val ids = Shown.ALL.map(::kindRes)
        assertTrue(ids.all { it != 0 })
        assertEquals(ids.size, ids.toSet().size, "two kinds share one string: ${Shown.ALL.zip(ids)}")
    }

    @Test fun aGoalEndsAtTheEndOfThePickedDayOnThePhonesClock() {
        val zone = ZoneId.of("Asia/Kolkata")
        Format.clock = Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"), zone)
        // the picker gives the UTC midnight of the day picked
        val picked = LocalDate.of(2026, 12, 24).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val end = endOfDay(picked)
        assertEquals(LocalDate.of(2026, 12, 25).atStartOfDay(zone).toInstant().toEpochMilli() - 1, end)
        assertEquals(LocalDate.of(2026, 12, 24), Instant.ofEpochMilli(end).atZone(zone).toLocalDate())
    }
}
