package io.github.namanwtf.engram.core.brief

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class BriefScheduleTest {
    private val india = ZoneId.of("Asia/Kolkata")
    private val london = ZoneId.of("Europe/London")
    private val s = BriefSettings()

    private fun t(zone: ZoneId, y: Int, mo: Int, d: Int, h: Int, mi: Int = 0) = ZonedDateTime.of(y, mo, d, h, mi, 0, 0, zone).toInstant().toEpochMilli()
    private fun local(ms: Long, zone: ZoneId) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDateTime().toString()

    @Test fun theNextBriefIsAtItsLocalTimeAcrossAChangeOfClockTime() {
        // the clocks go forward on Sunday 29 March 2026 in London: 07:30 is 07:30 on both sides
        val sat = BriefSchedule.next(BriefKind.MORNING, s, t(london, 2026, 3, 28, 7, 45), london, LocalDate.of(2026, 3, 28))!!
        assertEquals("2026-03-29T07:30", local(sat.at, london))
        assertEquals(t(london, 2026, 3, 29, 12), sat.deadline)
        val fri = BriefSchedule.slot(BriefKind.MORNING, LocalDate.of(2026, 3, 28), s.morningMinutes, london)
        assertEquals(23 * 3_600_000L, sat.at - fri.at) // a 23-hour day
        // back on Sunday 25 October: the night review at 21:30, its deadline 03:00 the next morning (a 25-hour night)
        val night = BriefSchedule.slot(BriefKind.NIGHT, LocalDate.of(2026, 10, 24), s.nightMinutes, london)
        assertEquals("2026-10-25T03:00", local(night.deadline, london))
        assertEquals(6 * 3_600_000L + 30 * 60_000L, night.deadline - night.at)
    }

    @Test fun aTimeTheClocksSkipMovesToTheFirstOneThatExists() {
        // Samoa skipped the whole of 30 December 2011: its 07:30 that day is the first time that exists after it
        val apia = ZoneId.of("Pacific/Apia")
        val slot = BriefSchedule.slot(BriefKind.MORNING, LocalDate.of(2011, 12, 30), 7 * 60 + 30, apia)
        assertEquals("2011-12-31T07:30", local(slot.at, apia))
        // and a phone there on the 29th evening arms the brief once, for that moment
        val next = BriefSchedule.next(BriefKind.MORNING, s, t(apia, 2011, 12, 29, 20), apia, LocalDate.of(2011, 12, 29))!!
        assertEquals("2011-12-31T07:30", local(next.at, apia))
    }

    @Test fun lateBriefsAreSkippedAndOnlyOneADay() {
        val today = LocalDate.of(2026, 12, 14)
        // on time, a little early, in the window
        assertEquals(today, BriefSchedule.due(BriefKind.MORNING, s, t(india, 2026, 12, 14, 7, 30), india, null)?.date)
        assertNotNull(BriefSchedule.due(BriefKind.MORNING, s, t(india, 2026, 12, 14, 7, 29) + 30_000, india, null))
        assertNull(BriefSchedule.due(BriefKind.MORNING, s, t(india, 2026, 12, 14, 7, 20), india, null))
        // the phone was off: at 11:59 it still comes, at 12:00 it is skipped
        assertNotNull(BriefSchedule.due(BriefKind.MORNING, s, t(india, 2026, 12, 14, 11, 59), india, null))
        assertNull(BriefSchedule.due(BriefKind.MORNING, s, t(india, 2026, 12, 14, 12, 0), india, null))
        // and the next alarm is then tomorrow's
        assertEquals(today.plusDays(1), BriefSchedule.next(BriefKind.MORNING, s, t(india, 2026, 12, 14, 12, 0), india, null)?.date)
        // the night review of the 14th may come until 03:00 on the 15th, not after
        assertEquals(today, BriefSchedule.due(BriefKind.NIGHT, s, t(india, 2026, 12, 15, 2, 59), india, null)?.date)
        assertNull(BriefSchedule.due(BriefKind.NIGHT, s, t(india, 2026, 12, 15, 3, 0), india, null))
        // a phone that starts at 08:00 arms the morning brief now, not tomorrow
        val boot = t(india, 2026, 12, 14, 8, 0)
        val slot = BriefSchedule.next(BriefKind.MORNING, s, boot, india, today.minusDays(1))!!
        assertEquals(today, slot.date)
        assertEquals(boot, BriefSchedule.triggerAt(slot, boot))
        // posted already today: nothing more today, whatever the alarm says
        assertNull(BriefSchedule.due(BriefKind.MORNING, s, t(india, 2026, 12, 14, 9, 0), india, today))
        assertEquals(today.plusDays(1), BriefSchedule.next(BriefKind.MORNING, s, t(india, 2026, 12, 14, 9, 0), india, today)?.date)
        // the person moves the time later after it was posted: still one today
        val later = s.copy(morningMinutes = 10 * 60)
        assertNull(BriefSchedule.due(BriefKind.MORNING, later, t(india, 2026, 12, 14, 10, 0), india, today))
        // switched off: never
        assertNull(BriefSchedule.due(BriefKind.NIGHT, s.copy(nightOn = false), t(india, 2026, 12, 14, 21, 30), india, null))
        assertNull(BriefSchedule.next(BriefKind.NIGHT, s.copy(nightOn = false), t(india, 2026, 12, 14, 21, 30), india, null))
    }

    @Test fun aChangeOfTimeZoneGivesTheNewLocalTimeAndNoSecondBriefForTheSameDate() {
        val ny = ZoneId.of("America/New_York")
        // posted in India at 07:30 on the 14th (21:00 on the 13th in New York); the person lands in New York that evening
        val landed = t(ny, 2026, 12, 13, 22, 0)
        val next = BriefSchedule.next(BriefKind.MORNING, s, landed, ny, LocalDate.of(2026, 12, 14))!!
        assertEquals("2026-12-15T07:30", local(next.at, ny)) // the 14th already had its brief
        // the night review of the 13th in New York was never posted: it is still due until 03:00 there
        assertEquals(LocalDate.of(2026, 12, 13), BriefSchedule.due(BriefKind.NIGHT, s, landed, ny, LocalDate.of(2026, 12, 12))?.date)
        // a last date far ahead (the clock was moved back) holds nothing back
        assertNotNull(BriefSchedule.next(BriefKind.MORNING, s, landed, ny, LocalDate.of(2030, 1, 1)))
    }

    @Test fun timesStayInTheirRangesAndTheScreenSwitchesAt16() {
        assertEquals(BriefSchedule.MORNING_RANGE.last, BriefSchedule.clamp(BriefKind.MORNING, 13 * 60))
        assertEquals(BriefSchedule.NIGHT_RANGE.first, BriefSchedule.clamp(BriefKind.NIGHT, 9 * 60))
        assertEquals(BriefKind.MORNING to LocalDate.of(2026, 12, 14), BriefSchedule.current(t(india, 2026, 12, 14, 15, 59), india))
        assertEquals(BriefKind.NIGHT to LocalDate.of(2026, 12, 14), BriefSchedule.current(t(india, 2026, 12, 14, 16, 0), india))
        assertEquals(BriefKind.NIGHT to LocalDate.of(2026, 12, 14), BriefSchedule.current(t(india, 2026, 12, 15, 1, 0), india))
    }

    @Test fun theFirstArmingAfterASlotsTimeDoesNotPostItLate() {
        val zone = java.time.ZoneId.of("Asia/Kolkata")
        val today = java.time.LocalDate.of(2026, 12, 14)
        val at = { h: Int, m: Int -> today.atTime(h, m).atZone(zone).toInstant().toEpochMilli() }
        val s = BriefSettings()
        // a memory made at 08:00: the 07:30 morning brief counts as handled, the night one is still ahead
        kotlin.test.assertEquals(today, BriefSchedule.passedAtFirstArm(BriefKind.MORNING, s, at(8, 0), zone, null, firstArmedAt = at(8, 0)))
        kotlin.test.assertNull(BriefSchedule.passedAtFirstArm(BriefKind.NIGHT, s, at(8, 0), zone, null, firstArmedAt = at(8, 0)))
        kotlin.test.assertEquals(today.plusDays(1), BriefSchedule.next(BriefKind.MORNING, s, at(8, 0), zone, today)!!.date)
        // made at 01:00: last night's review (until 03:00) is not posted either
        kotlin.test.assertEquals(today.minusDays(1), BriefSchedule.passedAtFirstArm(BriefKind.NIGHT, s, at(1, 0), zone, null, firstArmedAt = at(1, 0)))
        // before 07:30 nothing is skipped, and once anything was handled the rule is the ordinary one (a phone off at 07:30 still gets it)
        kotlin.test.assertNull(BriefSchedule.passedAtFirstArm(BriefKind.MORNING, s, at(7, 0), zone, null, firstArmedAt = at(7, 0)))
        kotlin.test.assertNull(BriefSchedule.passedAtFirstArm(BriefKind.MORNING, s, at(8, 0), zone, today.minusDays(1), firstArmedAt = at(8, 0)))
    }

    @Test fun aSlotThatCameDueAfterTheFirstArmingStillFires() {
        val zone = java.time.ZoneId.of("Asia/Kolkata")
        val today = java.time.LocalDate.of(2026, 12, 14)
        val at = { d: java.time.LocalDate, h: Int, m: Int -> d.atTime(h, m).atZone(zone).toInstant().toEpochMilli() }
        val s = BriefSettings()
        // the memory is made and the briefs first armed at 06:00, and the night review first armed then too
        val firstArmed = at(today, 6, 0)
        for ((kind, slotAt, late) in listOf(
            Triple(BriefKind.MORNING, at(today, 7, 30), at(today, 7, 44)),
            Triple(BriefKind.NIGHT, at(today, 21, 30), at(today.plusDays(1), 0, 10)),
        )) {
            kotlin.test.assertEquals(slotAt, BriefSchedule.next(kind, s, firstArmed, zone, null)!!.at)
            // the phone locks (or Engram comes back to the front) a minute after the slot, before the alarm arrives: the arming again skips nothing
            kotlin.test.assertNull(BriefSchedule.passedAtFirstArm(kind, s, slotAt + 60_000L, zone, null, firstArmed), "$kind")
            kotlin.test.assertEquals(slotAt, BriefSchedule.next(kind, s, slotAt + 60_000L, zone, null)!!.at)
            // and the alarm, late in its window or held back by Doze, still finds the brief due
            kotlin.test.assertEquals(today, BriefSchedule.due(kind, s, late, zone, null)!!.date, "$kind")
        }
    }
}
