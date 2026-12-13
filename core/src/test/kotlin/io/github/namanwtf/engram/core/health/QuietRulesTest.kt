package io.github.namanwtf.engram.core.health

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The quiet-source rule with made-up histories: a regular app, a bursty one, nights, weekends. */
class QuietRulesTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    /** Monday 2026-11-02. */
    private val day0: LocalDate = LocalDate.of(2026, 11, 2)

    private fun at(day: Int, h: Int, m: Int = 0): Long = ZonedDateTime.of(day0.plusDays(day.toLong()).atTime(h, m), zone).toInstant().toEpochMilli()

    private fun dow(day: Int): DayOfWeek = day0.plusDays(day.toLong()).dayOfWeek

    /** Every 30 minutes from 8:00 to 23:00, every day. */
    private fun regular(days: IntRange): List<Long> = days.flatMap { d -> (8 * 60..23 * 60 step 30).map { at(d, it / 60, it % 60) } }

    private val enabled = at(0, 0)

    @Test fun aRegularAppSilentForSixHoursInTheDayIsQuiet() {
        val times = regular(0..20) + regular(21..21).filter { it <= at(21, 9) }
        val r = QuietRules.assess(times, enabled, at(21, 15), zone)
        assertEquals(Rhythm.QUIET, r.rhythm)
        assertEquals(at(21, 9), r.lastAt)
        assertEquals(31.0, r.perDay) // 8:00 to 23:00 every half hour
        assertTrue(r.chance!! >= QuietRules.USUAL_SHARE)
    }

    @Test fun aShortPauseIsNotQuiet() {
        val times = regular(0..20) + regular(21..21).filter { it <= at(21, 9) }
        assertEquals(Rhythm.NORMAL, QuietRules.assess(times, enabled, at(21, 10, 30), zone).rhythm) // 90 minutes: under two hours
    }

    @Test fun theNightIsNormal() {
        val times = regular(0..17) // the last one at 23:00 on day 17, a Thursday
        val r = QuietRules.assess(times, enabled, at(18, 7, 45), zone)
        assertEquals(Rhythm.NORMAL, r.rhythm)
        assertEquals(0.0, r.chance) // nothing ever came between 23:00 and 7:45 on a weekday night
        // Sunday night to Monday morning has too few nights like it to compare with: the long-gap rule says it is normal too
        val sunday = QuietRules.assess(regular(0..20), enabled, at(21, 7, 45), zone)
        assertEquals(Rhythm.NORMAL, sunday.rhythm)
        assertNull(sunday.chance)
    }

    @Test fun aWeekendIsNormalForAWorkdayApp() {
        // every hour from 9 to 18, Monday to Friday, four weeks; then the weekend
        val times = (0..25).filter { dow(it) !in setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY) }.flatMap { d -> (9..18).map { at(d, it) } }
        val friday = (0..25).last { dow(it) == DayOfWeek.FRIDAY }
        assertEquals(at(friday, 18), times.max())
        assertEquals(Rhythm.NORMAL, QuietRules.assess(times, enabled, at(friday + 2, 14), zone).rhythm) // Sunday afternoon
        // but nothing on Monday and Tuesday either: that is not a weekend any more
        assertEquals(Rhythm.QUIET, QuietRules.assess(times, enabled, at(friday + 4, 14), zone).rhythm)
    }

    @Test fun aBurstyAppIsNotCalledQuietBetweenBursts() {
        // six notifications within ten minutes every third day, at an hour that moves
        val times = (0..27).filter { it % 3 == 0 }.flatMap { d -> val h = 10 + (d * 7) % 10; (0 until 6).map { at(d, h, it * 2) } }
        val last = times.max()
        val two = QuietRules.assess(times, enabled, last + 2 * QuietRules.DAY_MS, zone)
        assertEquals(Rhythm.NORMAL, two.rhythm)
        assertTrue(two.chance!! < QuietRules.USUAL_SHARE)
        assertEquals(0.0, two.perDay) // most days have none: the median says so
        // twelve days without a burst is not like it
        assertEquals(Rhythm.QUIET, QuietRules.assess(times, enabled, last + 12 * QuietRules.DAY_MS, zone).rhythm)
    }

    @Test fun tooLittleHistoryIsLearning() {
        val times = regular(0..3)
        val r = QuietRules.assess(times, enabled, at(5, 15), zone)
        assertEquals(Rhythm.LEARNING, r.rhythm)
        // and history from before the source was switched on does not count
        assertEquals(Rhythm.LEARNING, QuietRules.assess(regular(0..20), at(18, 0), at(21, 15), zone).rhythm)
    }

    @Test fun nothingAtAll() {
        val r = QuietRules.assess(emptyList(), enabled, at(20, 12), zone)
        assertEquals(Rhythm.NOTHING_YET, r.rhythm)
        assertNull(r.lastAt)
    }

    @Test fun aLongSilenceBeyondTheComparableWindowsUsesTheLongestGap() {
        // a daily app with ten days of history, silent for six days: too few windows of that length fit, the long-silence rule speaks
        val times = (0..9).flatMap { d -> listOf(at(d, 9), at(d, 13), at(d, 20)) }
        val r = QuietRules.assess(times, enabled, at(15, 21), zone)
        assertNull(r.chance)
        assertEquals(Rhythm.QUIET, r.rhythm)
    }

    @Test fun theMedianPerDayOverFourteenDays() {
        // ten a day on days 0..6, one a day on days 7..20: the last fourteen days have a median of one
        val times = (0..6).flatMap { d -> (0 until 10).map { at(d, 9, it) } } + (7..20).map { at(it, 9) }
        assertEquals(1.0, QuietRules.assess(times, enabled, at(20, 10), zone).perDay)
    }
}
