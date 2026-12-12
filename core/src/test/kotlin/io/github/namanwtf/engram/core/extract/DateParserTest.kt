package io.github.namanwtf.engram.core.extract

import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Now is Friday 2026-12-11 10:00 IST in all of these unless a test says otherwise. */
class DateParserTest {

    // ---- absolute dates ----

    @Test fun dayMonth() = assertDate("12 Dec", epoch(2026, 12, 12), Precision.DAY)
    @Test fun dayMonthYear() = assertDate("12 Dec 2027", epoch(2027, 12, 12))
    @Test fun ordinalDayMonthName() = assertDate("3rd of January 2027", epoch(2027, 1, 3))
    @Test fun monthNameDayOrdinal() = assertDate("December 12th", epoch(2026, 12, 12))
    @Test fun monthNameDayYear() = assertDate("Dec 25, 2026", epoch(2026, 12, 25))
    @Test fun slashDayFirst() = assertDate("12/12/2026", epoch(2026, 12, 12))
    @Test fun isoDate() = assertDate("2026-12-12", epoch(2026, 12, 12))
    @Test fun dashedTwoDigitYear() = assertDate("11-12-26", epoch(2026, 12, 11))
    @Test fun dayMonthAbbreviationDashed() {
        assertDate("15-Dec-2026", epoch(2026, 12, 15))
        assertDate("15-Dec-2027", epoch(2027, 12, 15))
        assertDate("15-Dec-27", epoch(2027, 12, 15))
    }
    @Test fun usStyleWhenSecondNumberCannotBeAMonth() = assertDate("12/25/2026", epoch(2026, 12, 25))
    @Test fun devanagariMonth() = assertDate("12 दिसंबर", epoch(2026, 12, 12))
    @Test fun devanagariMonthAlternateSpelling() = assertDate("5 सितम्बर 2027", epoch(2027, 9, 5))
    @Test fun hinglishMonth() = assertDate("5 janvari", epoch(2027, 1, 5))
    @Test fun yearlessDateInThePastRollsToNextYear() = assertDate("3 Jan", epoch(2027, 1, 3))
    @Test fun yearlessDateTodayStaysThisYear() = assertDate("11 Dec", epoch(2026, 12, 11))
    @Test fun impossibleDatesAreIgnored() {
        assertNoDate("31 Feb")
        assertNoDate("2/29/2027")
    }

    // ---- relative days ----

    @Test fun today() = assertDate("today", epoch(2026, 12, 11), Precision.DAY)
    @Test fun tomorrow() = assertDate("tomorrow", epoch(2026, 12, 12))
    @Test fun tomorrowTypoVariants() {
        assertDate("tmrw", epoch(2026, 12, 12))
        assertDate("2morrow", epoch(2026, 12, 12))
    }
    @Test fun dayAfterTomorrow() = assertDate("day after tomorrow", epoch(2026, 12, 13))
    @Test fun yesterday() = assertDate("yesterday", epoch(2026, 12, 10))
    @Test fun tonight() = assertDate("tonight", epoch(2026, 12, 11, 21), Precision.DAYPART)
    @Test fun inThreeDays() = assertDate("in 3 days", epoch(2026, 12, 14))
    @Test fun inTwoHours() = assertDate("in 2 hours", epoch(2026, 12, 11, 12), Precision.TIME)
    @Test fun inAWeek() = assertDate("in a week", epoch(2026, 12, 18))
    @Test fun inWordNumber() = assertDate("in three days", epoch(2026, 12, 14))
    @Test fun twoHoursAgo() = assertDate("2 hours ago", epoch(2026, 12, 11, 8))
    @Test fun nextWeekIsMondayOfNextWeek() = assertDate("next week", epoch(2026, 12, 14))
    @Test fun nextMonthIsFirstOfNextMonth() = assertDate("next month", epoch(2027, 1, 1))
    @Test fun endOfMonth() = assertDate("end of month", epoch(2026, 12, 31))
    @Test fun eodIsEighteenHundredToday() = assertDate("EOD", epoch(2026, 12, 11, 18), Precision.DAYPART)
    @Test fun eodTomorrow() = assertDate("tomorrow EOD", epoch(2026, 12, 12, 18))
    @Test fun dayOfMonthOrdinalUsesNextOccurrence() {
        assertDate("by the 15th", epoch(2026, 12, 15))
        assertDate("on the 3rd", epoch(2027, 1, 3))
    }

    // ---- weekdays ----

    @Test fun bareWeekdayIsStrictlyAfterToday() = assertDate("Friday", epoch(2026, 12, 18))
    @Test fun bareWeekdayLaterThisWeek() = assertDate("Sunday", epoch(2026, 12, 13))
    @Test fun byFridayPointsAtTheWeekdayOnly() {
        val text = "by Friday"
        val d = singleDate(text)
        assertEquals(epoch(2026, 12, 18), d.epochMs)
        assertEquals("Friday", d.span(text))
    }
    @Test fun thisFridayIncludesToday() = assertDate("this Friday", epoch(2026, 12, 11))
    @Test fun thisMondayIsNextWeekWhenAlreadyPassed() = assertDate("this Monday", epoch(2026, 12, 14))
    @Test fun nextFridayIsInTheFollowingWeek() = assertDate("next Friday", epoch(2026, 12, 18))
    @Test fun nextMondayFromAFriday() = assertDate("next Monday", epoch(2026, 12, 14))
    @Test fun lastFriday() = assertDate("last Friday", epoch(2026, 12, 4))
    @Test fun weekdayOnAMondayNow() {
        val monday = ZonedDateTime.of(2026, 12, 7, 9, 0, 0, 0, IST)
        assertDate("Monday", epoch(2026, 12, 14), now = monday)
        assertDate("this Monday", epoch(2026, 12, 7), now = monday)
        assertDate("next Monday", epoch(2026, 12, 14), now = monday)
        assertDate("Friday", epoch(2026, 12, 11), now = monday)
    }
    @Test fun shortWeekdayNeedsACue() {
        assertDate("by Fri", epoch(2026, 12, 18))
        assertNoDate("I sat on the sun")
        assertNoDate("Mon")
    }
    @Test fun everyWeekdayIsARecurrenceNotADate() = assertNoDate("standup every Friday")
    @Test fun hindiWeekday() = assertDate("सोमवार", epoch(2026, 12, 14))
    @Test fun hindiWeekdayNextAndLast() {
        assertDate("अगले शनिवार", epoch(2026, 12, 19))
        assertDate("पिछले रविवार", epoch(2026, 12, 6))
    }
    @Test fun hinglishWeekdaySpellings() {
        assertDate("somwar", epoch(2026, 12, 14))
        assertDate("mangalwar", epoch(2026, 12, 15))
        assertDate("budhvar", epoch(2026, 12, 16))
        assertDate("guruwar", epoch(2026, 12, 17))
        assertDate("veerwar", epoch(2026, 12, 17))
        assertDate("shukrawar", epoch(2026, 12, 18))
        assertDate("shanivar", epoch(2026, 12, 12))
        assertDate("ravivar", epoch(2026, 12, 13))
        assertDate("agle somwar", epoch(2026, 12, 14))
    }

    // ---- clock times ----

    @Test fun fivePm() = assertDate("5pm", epoch(2026, 12, 11, 17), Precision.TIME)
    @Test fun fiveThirtyPm() = assertDate("5:30 pm", epoch(2026, 12, 11, 17, 30))
    @Test fun dottedPm() = assertDate("5 p.m.", epoch(2026, 12, 11, 17))
    @Test fun twelveAmIsMidnightTwelvePmIsNoon() {
        assertDate("12 am", epoch(2026, 12, 11, 0))
        assertDate("12 pm", epoch(2026, 12, 11, 12))
    }
    @Test fun twentyFourHourClock() = assertDate("17:30", epoch(2026, 12, 11, 17, 30))
    @Test fun militaryTime() = assertDate("1430 hrs", epoch(2026, 12, 11, 14, 30))
    @Test fun bareAtHourIsBusinessHours() {
        assertDate("at 5", epoch(2026, 12, 11, 17))
        assertDate("at 9", epoch(2026, 12, 11, 9))
        assertDate("at 12", epoch(2026, 12, 11, 12))
    }
    @Test fun noon() = assertDate("at noon", epoch(2026, 12, 11, 12))
    @Test fun numbersThatAreNotTimes() {
        assertNoDate("at 5 people")
        assertNoDate("by 5 days")
        assertNoDate("Rs 500")
    }
    @Test fun bareTimeEarlierThanNowStaysTodayWithoutFutureTense() = assertDate("I called at 9am", epoch(2026, 12, 11, 9))
    @Test fun bareTimeEarlierThanNowRollsToTomorrowInFutureTense() {
        val text = "I will call you at 9am"
        val d = extract(text).dates().single()
        assertEquals(epoch(2026, 12, 12, 9), d.epochMs)
    }
    @Test fun bareTimeLaterTodayStaysToday() {
        val text = "I will call you at 5pm"
        assertEquals(epoch(2026, 12, 11, 17), extract(text).dates().single().epochMs)
    }
    @Test fun hindiBajeWithDaypart() = assertDate("शाम 5 बजे", epoch(2026, 12, 11, 17))
    @Test fun devanagariDigits() = assertDate("शाम ५ बजे", epoch(2026, 12, 11, 17))
    @Test fun hinglishBajeVariants() {
        assertDate("shaam ko 5 baje", epoch(2026, 12, 11, 17))
        assertDate("subah 9 baje", epoch(2026, 12, 11, 9))
        assertDate("raat 8 baje", epoch(2026, 12, 11, 20))
        assertDate("dopahar 2 baje", epoch(2026, 12, 11, 14))
        assertDate("5 baje", epoch(2026, 12, 11, 17))
        assertDate("paanch baje", epoch(2026, 12, 11, 17))
    }
    @Test fun hinglishFractionsOfAnHour() {
        assertDate("saade paanch baje", epoch(2026, 12, 11, 17, 30))
        assertDate("sawa teen baje", epoch(2026, 12, 11, 15, 15))
        assertDate("paune chhe baje", epoch(2026, 12, 11, 17, 45))
    }

    // ---- date + time combination ----

    @Test fun tomorrowAtFivePm() {
        val text = "tomorrow at 5pm"
        val d = singleDate(text)
        assertEquals(epoch(2026, 12, 12, 17), d.epochMs)
        assertEquals(text, d.span(text))
        assertEquals(Precision.TIME, d.attrs[DateAttrs.PRECISION])
    }
    @Test fun timeBeforeDate() = assertDate("5pm tomorrow", epoch(2026, 12, 12, 17))
    @Test fun weekdayWithTime() = assertDate("Friday 5pm", epoch(2026, 12, 18, 17))
    @Test fun absoluteDateWithAmPm() = assertDate("15-Dec at 11:30 AM", epoch(2026, 12, 15, 11, 30))
    @Test fun absoluteDateWithMilitaryTimeAndPipe() = assertDate("22 Dec 2026 | 07:10", epoch(2026, 12, 22, 7, 10))
    @Test fun weekdayAndAbsoluteDateMergeToTheAbsoluteDate() = assertDate("Fri, 18 Dec", epoch(2026, 12, 18))
    @Test fun tomorrowMorningUsesTheDaypartHour() = assertDate("tomorrow morning", epoch(2026, 12, 12, 9), Precision.DAYPART)
    @Test fun tomorrowEveningAtSeven() = assertDate("tomorrow evening at 7", epoch(2026, 12, 12, 19))
    @Test fun twoSeparateDatesStaySeparate() {
        val d = extract("Monday 10am - Tuesday 11am").dates()
        assertEquals(listOf(epoch(2026, 12, 14, 10), epoch(2026, 12, 15, 11)), d.map { it.epochMs })
    }
    @Test fun hindiDateAndTime() = assertDate("12 दिसंबर शाम 5 बजे", epoch(2026, 12, 12, 17))

    // ---- Hindi / Hinglish relative days ----

    @Test fun hindiToday() = assertDate("आज", epoch(2026, 12, 11))
    @Test fun hinglishToday() = assertDate("aaj", epoch(2026, 12, 11))
    @Test fun hindiNextWeek() = assertDate("अगले हफ्ते", epoch(2026, 12, 14))
    @Test fun hinglishNextWeekSpellings() {
        assertDate("agle hafte", epoch(2026, 12, 14))
        assertDate("agle week", epoch(2026, 12, 14))
    }
    @Test fun hinglishDurations() {
        assertDate("3 din baad", epoch(2026, 12, 14))
        assertDate("2 ghante mein", epoch(2026, 12, 11, 12))
        assertDate("do din mein", epoch(2026, 12, 13))
    }
    @Test fun hindiDuration() = assertDate("3 दिन में", epoch(2026, 12, 14))

    // ---- "kal" and "parso": tomorrow or yesterday ----

    @Test fun kalDefaultsToTomorrowWithLowerConfidenceAndIsFlagged() {
        val d = singleDate("kal")
        assertEquals(epoch(2026, 12, 12), d.epochMs)
        assertEquals("true", d.attrs[DateAttrs.AMBIGUOUS])
        assertTrue(d.confidence < 0.7f)
    }
    @Test fun kalWithFutureVerbIsTomorrow() {
        val d = extract("kal bhej dunga").dates().single()
        assertEquals(epoch(2026, 12, 12), d.epochMs)
        assertTrue(d.confidence >= 0.7f)
    }
    @Test fun kalWithPastVerbIsYesterday() = assertDate("kal maine usse baat ki thi", epoch(2026, 12, 10))
    @Test fun kalTakIsADeadlineSoTomorrow() = assertDate("kal tak bhej dena", epoch(2026, 12, 12))
    @Test fun devanagariKalPastAndFuture() {
        assertDate("कल मैं गया था", epoch(2026, 12, 10))
        assertDate("कल भेज दूँगा", epoch(2026, 12, 12))
    }
    @Test fun parsoIsTheDayAfterTomorrowOrTheDayBeforeYesterday() {
        assertDate("parso milte hain", epoch(2026, 12, 13))
        assertDate("parso hum mile the", epoch(2026, 12, 9))
        assertDate("परसों", epoch(2026, 12, 13))
    }
    @Test fun kalWithADaypartAndTime() = assertDate("kal shaam ko 5 baje milte hain", epoch(2026, 12, 12, 17))
    @Test fun kalWithDaypartOnly() = assertDate("kal subah", epoch(2026, 12, 12, 9), Precision.DAYPART)

    // ---- zones ----

    @Test fun resolvesInTheContextZone() {
        val ny = ZoneId.of("America/New_York")
        val now = ZonedDateTime.of(2026, 12, 11, 10, 0, 0, 0, ny)
        assertDate("tomorrow at 5pm", epoch(2026, 12, 12, 17, zone = ny), now = now)
        assertDate("Friday", epoch(2026, 12, 18, zone = ny), now = now)
    }
    @Test fun dayChangesWithTheZoneAtTheSameInstant() {
        val instant = ZonedDateTime.of(2026, 12, 11, 23, 30, 0, 0, ZoneId.of("UTC"))
        val tokyo = instant.withZoneSameInstant(ZoneId.of("Asia/Tokyo")) // already Saturday 08:30 there
        assertDate("today", epoch(2026, 12, 12, zone = tokyo.zone), now = tokyo)
        assertDate("today", epoch(2026, 12, 11, zone = ZoneId.of("UTC")), now = instant)
    }

    // ---- misc ----

    @Test fun datesInsideUrlsAreIgnored() = assertNoDate("see https://example.com/2026-12-12/post for details")
    @Test fun spanPointsAtTheOriginalText() {
        val text = "Let's meet 😀 tomorrow at 5pm ok"
        val d = singleDate(text)
        assertEquals("tomorrow at 5pm", d.span(text))
    }
    @Test fun parserApiIsReusable() {
        val hits = DateParser.parse("call on 12 Dec at 5pm and again next Friday", ctx())
        assertEquals(2, hits.size)
        assertEquals(epoch(2026, 12, 12, 17), hits[0].epochMs)
        assertTrue(hits[0].hasDate && hits[0].hasTime)
        assertEquals(epoch(2026, 12, 18), hits[1].epochMs)
        assertFalse(hits[1].hasTime)
    }
}
