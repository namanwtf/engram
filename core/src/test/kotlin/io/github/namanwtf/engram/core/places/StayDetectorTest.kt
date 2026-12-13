package io.github.namanwtf.engram.core.places

import kotlin.math.cos
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Stays from made-up fixes (D141): jitter, a jump of the fix, inaccurate fixes, gaps, short stops, and the coarse setting. */
class StayDetectorTest {
    private val lat0 = 28.6139
    private val lon0 = 77.2090
    private val t0 = 1_765_000_000_000L
    private val min = 60_000L

    /** A fix [north] and [east] metres from the origin, [m] minutes after t0. */
    private fun fix(m: Long, north: Double = 0.0, east: Double = 0.0, acc: Double = 20.0) =
        Fix(t0 + m * min, lat0 + north / 111_195.0, lon0 + east / (111_195.0 * cos(Math.toRadians(lat0))), acc)

    private val jitter = listOf(0.0, 25.0, -30.0, 10.0, -15.0, 35.0, -20.0, 5.0)

    /** A fix every [every] minutes from [from] to [to] around a point, with some jitter. */
    private fun around(from: Long, to: Long, north: Double = 0.0, east: Double = 0.0, every: Long = 5, acc: Double = 20.0) =
        (from..to step every).mapIndexed { i, m -> fix(m, north + jitter[i % jitter.size], east - jitter[(i + 3) % jitter.size], acc) }

    private val d = StayDetector()

    @Test fun anHourAtOnePlaceThenAMoveIsOneStay() {
        val fixes = around(0, 60) + around(80, 120, north = 3_000.0)
        val r = d.run(fixes, now = t0 + 120 * min)
        assertEquals(1, r.stays.size)
        val s = r.stays.single()
        assertEquals(t0, s.arrivedAt)
        // left after the last fix inside (60) and before the first fix away (80)
        assertTrue(s.leftAt in t0 + 60 * min..t0 + 80 * min, "left at ${(s.leftAt - t0) / min}")
        assertTrue(Geo.distanceM(lat0, lon0, s.lat, s.lon) < 30, "the centre is near the place")
        // the stay at the new place is still open: its fixes are kept, the old ones are not
        assertTrue(r.keep.isNotEmpty() && r.keep.all { it.t >= t0 + 80 * min })
    }

    @Test fun oneFixThatJumpsAwayAndBackIsNoise() {
        val fixes = around(0, 30) + fix(33, north = 600.0) + around(36, 60)
        val r = d.run(fixes + around(80, 100, north = 4_000.0), now = t0 + 100 * min)
        assertEquals(1, r.stays.size, "one stay, not two")
        assertTrue(r.stays.single().leftAt >= t0 + 60 * min)
    }

    @Test fun anInaccurateFixWhoseCircleReachesThePlaceChangesNothing() {
        // 700 m away but only good to 800 m: an accuracy jump, not a departure
        val fixes = around(0, 30) + fix(33, east = 700.0, acc = 800.0) + around(36, 60) + around(80, 100, north = 4_000.0)
        assertEquals(1, d.run(fixes, t0 + 100 * min).stays.size)
        // and a fix worse than the limit is dropped before anything else
        val worse = around(0, 30) + fix(33, east = 3_000.0, acc = 400.0) + around(36, 60) + around(80, 100, north = 4_000.0)
        assertEquals(1, d.run(worse, t0 + 100 * min).stays.size)
    }

    @Test fun aShortStopIsNotAStay() {
        // 6 minutes at a red light, then on
        val fixes = around(0, 6, every = 2) + around(10, 40, north = 2_000.0) + around(60, 70, north = 8_000.0)
        val r = d.run(fixes, t0 + 70 * min)
        assertEquals(1, r.stays.size, "only the 30 minutes count")
        assertTrue(r.stays.single().arrivedAt >= t0 + 10 * min)
    }

    @Test fun aSilenceMeansStillThereUntilTheTravelTimeBeforeTheNextFix() {
        // a fix at 9:00 at home, the next at 17:00 at work 5 km away: no fix came because the phone did not move
        val fixes = listOf(fix(0), fix(8 * 60, north = 5_000.0))
        val s = d.run(fixes, t0 + 8 * 60 * min).stays.single()
        val travel = (5_000 / 8.3 * 1000).toLong() + 5 * min
        assertTrue(kotlin.math.abs(t0 + 8 * 60 * min - travel - s.leftAt) <= 1, "left in time to get there")
        // but a silence of two days is not two days at home: the phone may have been off
        val long = d.run(listOf(fix(0), fix(48 * 60, north = 5_000.0)), t0 + 48 * 60 * min).stays.single()
        assertEquals(t0 + 12 * 60 * min, long.leftAt)
    }

    @Test fun aFixAwayWithNothingAfterItEndsTheStayOnceTheNoiseWindowHasPassed() {
        val fixes = around(0, 40) + fix(45, north = 700.0)
        val early = d.run(fixes, t0 + 50 * min)
        assertTrue(early.stays.isEmpty(), "may still be noise")
        assertEquals(fixes.size, early.keep.size)
        val later = d.run(fixes, t0 + 60 * min)
        assertEquals(1, later.stays.size)
        assertEquals(listOf(fixes.last()), later.keep, "only the fix away is kept")
    }

    @Test fun anOpenStayIsKeptUntilFlushed() {
        val fixes = around(0, 40)
        val r = d.run(fixes, t0 + 40 * min)
        assertTrue(r.stays.isEmpty())
        assertEquals(fixes.size, r.keep.size)
        val flushed = d.run(fixes, t0 + 40 * min, flush = true)
        assertEquals(1, flushed.stays.size)
        assertEquals(t0 + 40 * min, flushed.stays.single().leftAt)
        assertTrue(flushed.keep.isEmpty(), "nothing is kept after a flush")
    }

    @Test fun runningAgainOverTheKeptFixesGivesTheSameStays() {
        val all = around(0, 60) + around(80, 140, north = 3_000.0) + around(160, 170, north = 9_000.0)
        val once = d.run(all, t0 + 170 * min).stays
        // the way the app runs it: a part, then what was kept plus the rest
        val first = d.run(all.filter { it.t <= t0 + 100 * min }, t0 + 100 * min)
        val second = d.run(first.keep + all.filter { it.t > t0 + 100 * min }, t0 + 170 * min)
        assertEquals(once, first.stays + second.stays)
    }

    @Test fun coarseLocationMakesStaysOnlyWithTheCoarseSetting() {
        val fixes = around(0, 40, acc = 2_000.0, every = 10) + around(70, 100, north = 20_000.0, acc = 2_000.0, every = 10)
        assertTrue(d.run(fixes, t0 + 100 * min).stays.isEmpty(), "too inaccurate for the precise setting")
        assertEquals(1, StayDetector(StayConfig.COARSE).run(fixes, t0 + 100 * min).stays.size)
    }

    @Test fun noStayIsLongerThanTheLimitAndBadFixesAreIgnored() {
        val week = (0L..9 * 24 * 60 step 6 * 60).map { fix(it) }
        val r = d.run(week, t0 + 9 * 24 * 60 * min, flush = true)
        assertTrue(r.stays.size >= 2)
        assertTrue(r.stays.all { it.durationMs <= StayConfig.MAX_STAY_MS })
        val bad = listOf(Fix(t0, Double.NaN, 0.0, 10.0), Fix(t0, 95.0, 0.0, 10.0), Fix(t0, 0.0, 0.0, Double.POSITIVE_INFINITY), Fix(t0, 0.0, 0.0, -1.0))
        assertEquals(StayDetector.Result(emptyList(), emptyList()), d.run(bad, t0))
    }

    @Test fun distancesAndRounding() {
        // one degree of latitude is about 111 km
        assertTrue(Geo.distanceM(0.0, 0.0, 1.0, 0.0) in 111_000.0..111_400.0)
        assertEquals(28.6139, Geo.round(28.613_86))
        assertTrue(Geo.distanceM(lat0, lon0, Geo.round(lat0 + 0.000_04), lon0) < 12)
    }
}
