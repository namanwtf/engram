package io.github.namanwtf.engram.core.health

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.ln
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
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
        assertTrue(r.expected!! >= QuietRules.MIN_EXPECTED)
        assertEquals(0.0, r.emptyShare)
    }

    @Test fun aShortPauseIsNotQuiet() {
        val times = regular(0..20) + regular(21..21).filter { it <= at(21, 9) }
        assertEquals(Rhythm.NORMAL, QuietRules.assess(times, enabled, at(21, 10, 30), zone).rhythm) // 90 minutes: under six hours
    }

    @Test fun theNightIsNormal() {
        val times = regular(0..17) // the last one at 23:00 on day 17, a Thursday
        val r = QuietRules.assess(times, enabled, at(18, 7, 45), zone)
        assertEquals(Rhythm.NORMAL, r.rhythm)
        assertEquals(0.0, r.expected) // nothing ever came between 23:00 and 7:45 on a weekday night
        // Sunday night to Monday morning has too few nights like it to compare with: the long-gap rule says it is normal too
        val sunday = QuietRules.assess(regular(0..20), enabled, at(21, 7, 45), zone)
        assertEquals(Rhythm.NORMAL, sunday.rhythm)
        assertNull(sunday.expected)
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
        assertTrue(two.expected.let { it == null || it < QuietRules.MIN_EXPECTED }) // six notifications in ten minutes are one burst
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
        // on since before the window that is read, and nothing in all of it: stopped long ago (or never used)
        assertEquals(Rhythm.SILENT_LONG, QuietRules.assess(emptyList(), enabled, at(60, 12), zone).rhythm)
        // captures from before the window do not count, but the time the app noted does
        assertEquals(Rhythm.SILENT_LONG, QuietRules.assess(regular(0..2), enabled, at(60, 12), zone).rhythm)
        assertEquals(Rhythm.LEARNING, QuietRules.assess(emptyList(), enabled, at(60, 12), zone, seenAt = at(60, 9)).rhythm)
    }

    @Test fun theSameWallClockHoursAcrossAChangeOfClockTime() {
        // Europe/London leaves summer time on 2026-10-25: a day back in wall-clock time is 25 hours there
        val london = ZoneId.of("Europe/London")
        fun t(date: LocalDate, h: Int, m: Int = 0) = ZonedDateTime.of(date.atTime(h, m), london).toInstant().toEpochMilli()
        val first = LocalDate.of(2026, 10, 5)
        // every half hour from 8:00 to 15:00, three weeks across the change, until Monday the 26th at 9:00
        val times = (0..21).flatMap { d -> (8 * 60..15 * 60 step 30).map { t(first.plusDays(d.toLong()), it / 60, it % 60) } }
            .filter { it <= t(first.plusDays(21), 9) }
        val r = QuietRules.assess(times, t(first, 0), t(first.plusDays(21), 15), london)
        assertEquals(Rhythm.QUIET, r.rhythm)
        // 9:30 to 15:00 on each comparable weekday, all of them in summer time; shifted by 24 hours instead they would be 10:00 to 16:00
        // there, and hold 10
        assertEquals(12.0, r.expected)
    }

    @Test fun aLongSilenceBeyondTheComparableWindowsUsesTheLongestGap() {
        // a daily app with ten days of history, silent for six days: too few windows of that length fit, the long-silence rule speaks
        val times = (0..9).flatMap { d -> listOf(at(d, 9), at(d, 13), at(d, 20)) }
        val r = QuietRules.assess(times, enabled, at(15, 21), zone)
        assertNull(r.expected)
        assertEquals(Rhythm.QUIET, r.rhythm)
    }

    @Test fun theMedianPerDayOverFourteenDays() {
        // ten a day on days 0..6, one a day on days 7..20: the last fourteen days have a median of one
        val times = (0..6).flatMap { d -> (0 until 10).map { at(d, 9, it) } } + (7..20).map { at(it, 9) }
        assertEquals(1.0, QuietRules.assess(times, enabled, at(20, 10), zone).perDay)
    }

    /** A source that keeps things as a Poisson process at [ratePerHour] during [hours] of every day; with [burst], each event is 1 to 8 captures. */
    private fun poisson(rng: Random, ratePerHour: Double, hours: IntRange, days: Int, burst: Boolean, start: Long, stopAt: Long = Long.MAX_VALUE): List<Long> {
        val out = ArrayList<Long>()
        for (d in 0 until days) for (h in hours) {
            var t = 0.0
            while (true) {
                t += -ln(1 - rng.nextDouble()) / ratePerHour
                if (t >= 1) break
                val at = start + d * QuietRules.DAY_MS + ((h + t) * 3_600_000).toLong()
                if (at >= stopAt) continue
                if (burst) repeat(1 + rng.nextInt(8)) { out += at + it * 20_000L } else out += at
            }
        }
        return out.sorted()
    }

    private class Kind(val name: String, val rate: Double, val hours: IntRange, val burst: Boolean = false, val catchWithinHours: Int)

    private val kinds = listOf(
        Kind("steady chat, 1 an hour 9 to 22", 1.0, 9..21, catchWithinHours = 24),
        Kind("busy app, 3 an hour 8 to 23", 3.0, 8..22, catchWithinHours = 12),
        Kind("slow app, 1 in 10 hours", 0.1, 9..21, catchWithinHours = 5 * 24),
        Kind("bursty app", 0.3, 9..21, burst = true, catchWithinHours = 3 * 24),
        Kind("screenshots, 1 in 3 hours 10 to 22", 0.3, 10..21, catchWithinHours = 3 * 24),
    )

    /** Monday 2026-10-05, the first day of the simulated histories. */
    private val simStart = ZonedDateTime.of(LocalDate.of(2026, 10, 5).atStartOfDay(), zone).toInstant().toEpochMilli()

    @Test fun healthySourcesAreAlmostNeverCalledQuiet() {
        // sixty days of each kind, looked at every two hours from 8:00 to 22:00 on days 35 to 59 (as the person opens the app)
        for (k in kinds) {
            val rng = Random(7)
            var checks = 0
            var alarms = 0
            repeat(12) {
                val times = poisson(rng, k.rate, k.hours, 60, k.burst, simStart)
                for (d in 35 until 60) for (h in 8..22 step 2) {
                    val now = simStart + d * QuietRules.DAY_MS + h * 3_600_000L
                    val upTo = times.subList(0, times.binarySearch(now).let { if (it >= 0) it + 1 else -it - 1 })
                    checks++
                    if (QuietRules.assess(upTo, simStart, now, zone).rhythm == Rhythm.QUIET) alarms++
                }
            }
            val share = alarms.toDouble() / checks
            assertTrue(share < 0.02, "${k.name}: a healthy source was called quiet in $alarms of $checks checks")
        }
    }

    @Test fun aSourceThatReallyStoppedIsCaught() {
        // the same kinds, stopped on Wednesday of the sixth week at 10:00; looked at every two hours after that
        val stop = simStart + 37 * QuietRules.DAY_MS + 10 * 3_600_000L
        assertEquals(DayOfWeek.WEDNESDAY, LocalDate.of(2026, 10, 5).plusDays(37).dayOfWeek)
        for (k in kinds) {
            val rng = Random(11)
            repeat(6) { trial ->
                val times = poisson(rng, k.rate, k.hours, 60, k.burst, simStart, stopAt = stop)
                val caughtAfter = (2..k.catchWithinHours step 2).firstOrNull { h ->
                    QuietRules.assess(times, simStart, stop + h * 3_600_000L, zone).rhythm == Rhythm.QUIET
                }
                assertNotNull(caughtAfter, "${k.name} (trial $trial) stopped and was not called quiet within ${k.catchWithinHours} hours")
            }
        }
    }
}
