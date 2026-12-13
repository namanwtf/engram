package io.github.namanwtf.engram.ui.day

import io.github.namanwtf.engram.core.day.Day
import io.github.namanwtf.engram.core.day.DayEntry
import io.github.namanwtf.engram.core.day.DaySummary
import io.github.namanwtf.engram.core.day.DayWindow
import io.github.namanwtf.engram.core.model.CallDetails
import io.github.namanwtf.engram.core.model.CallType
import io.github.namanwtf.engram.core.model.StayDetails
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals

/** "Delete an hour of places and calls" on the Day page offers the hours that hold one, up to now. */
class DayHoursTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val w = DayWindow(LocalDate.of(2026, 12, 11), zone)
    private fun at(h: Int, m: Int = 0) = w.from + h * 3_600_000L + m * 60_000L
    private val none = DaySummary(emptyList(), 0, emptyList(), 0, 0, 0, 0, 0)
    private fun day(vararg e: DayEntry) = Day(w, e.toList(), emptyList(), emptyList(), none)

    private fun stay(from: Long, to: Long) = DayEntry.Stay("s$from", from, to, StayDetails(0.0, 0.0, 20.0, from, to), false, false)
    private fun call(t: Long) = DayEntry.Call("c$t", t, CallDetails("1", "Asha", CallType.INCOMING, t, 60), emptySet())

    @Test fun onlyHoursWithACallOrAStayUpToNow() {
        val d = day(stay(at(9, 10), at(10, 40)), call(at(13, 5)), call(at(22, 0)))
        val hours = hoursOf(d, now = at(20))
        assertEquals(listOf(at(9), at(10), at(13)), hours.map { it.from })
        assertEquals(listOf(true, true, false), hours.map { it.places })
        assertEquals(listOf(false, false, true), hours.map { it.calls })
        assertEquals(hours.map { it.from + 3_600_000L }, hours.map { it.to })
    }

    @Test fun noDayNoHours() {
        assertEquals(emptyList(), hoursOf(null, at(12)))
        assertEquals(emptyList(), hoursOf(day(), at(23)))
    }

    @Test fun aShortDayHasTwentyThreeHours() {
        val ny = DayWindow(LocalDate.of(2026, 3, 8), ZoneId.of("America/New_York"))
        val all = (0 until 23).map { DayEntry.Gap(ny.from + it * 3_600_000L, ny.from + it * 3_600_000L + 1, false) }
        val stays = (0 until 23).map { stay(ny.from + it * 3_600_000L + 60_000, ny.from + it * 3_600_000L + 120_000) }
        val d = Day(ny, all + stays, emptyList(), emptyList(), none)
        assertEquals(23, hoursOf(d, Long.MAX_VALUE).size)
    }
}
