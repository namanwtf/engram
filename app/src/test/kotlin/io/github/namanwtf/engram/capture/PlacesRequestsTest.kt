package io.github.namanwtf.engram.capture

import io.github.namanwtf.engram.capture.PlacesSource.Gps
import io.github.namanwtf.engram.capture.PlacesSource.GpsBudget
import io.github.namanwtf.engram.capture.PlacesSource.Requests
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Which location requests Engram holds (D141, D433): off or without access none; a timed pause keeps only the passive one; "until I
 * resume" none; GPS now and then is one try at a time on Android 12+ and a standing request once an hour below; and when a try begins.
 */
class PlacesRequestsTest {
    private val none = Requests(passive = false, gps = Gps.OFF)
    private val passiveOnly = Requests(passive = true, gps = Gps.OFF)
    private val tries = Requests(passive = true, gps = Gps.TRIES)
    private val now = 1_800_000_000_000L
    private val minute = 60_000L

    @Test fun offOrWithoutAccessHoldsNothing() {
        for (sdk in listOf(26, 30, 31, 36)) {
            assertEquals(none, PlacesSource.requests(on = false, access = true, pauseEnd = null, gps = true, sdk = sdk))
            assertEquals(none, PlacesSource.requests(on = true, access = false, pauseEnd = null, gps = true, sdk = sdk))
        }
    }

    @Test fun gpsOffIsThePassiveRequestAlone() {
        for (sdk in listOf(26, 30, 31, 36)) assertEquals(passiveOnly, PlacesSource.requests(true, true, null, gps = false, sdk = sdk))
    }

    @Test fun gpsOnIsTriesFromAndroid12AndHourlyBelow() {
        assertEquals(tries, PlacesSource.requests(true, true, null, gps = true, sdk = 31))
        assertEquals(tries, PlacesSource.requests(true, true, null, gps = true, sdk = 36))
        assertEquals(Requests(passive = true, gps = Gps.HOURLY), PlacesSource.requests(true, true, null, gps = true, sdk = 30))
        assertEquals(Requests(passive = true, gps = Gps.HOURLY), PlacesSource.requests(true, true, null, gps = true, sdk = 26))
    }

    @Test fun aTimedPauseKeepsThePassiveRequestSoPlacesGoesOnByItself() {
        for (sdk in listOf(26, 31)) assertEquals(passiveOnly, PlacesSource.requests(true, true, pauseEnd = now, gps = true, sdk = sdk))
    }

    @Test fun untilIResumeHoldsNothing() {
        for (sdk in listOf(26, 31)) assertEquals(none, PlacesSource.requests(true, true, pauseEnd = Long.MAX_VALUE, gps = true, sdk = sdk))
    }

    @Test fun onlyAndroid8To11HoldAStandingGpsRequestAndItIsHourly() {
        assertEquals(60 * minute, PlacesSource.standingGpsMs(Gps.HOURLY))
        assertEquals(null, PlacesSource.standingGpsMs(Gps.TRIES))
        assertEquals(null, PlacesSource.standingGpsMs(Gps.OFF))
        assertEquals(60 * minute, PlacesSource.standingGpsMs(PlacesSource.requests(true, true, null, gps = true, sdk = 30).gps))
    }

    @Test fun theScreenSaysHourlyOnlyBelowAndroid12() {
        assertTrue(PlacesSource.gpsHourly(sdk = 26))
        assertTrue(PlacesSource.gpsHourly(sdk = 30))
        assertFalse(PlacesSource.gpsHourly(sdk = 31))
        assertFalse(PlacesSource.gpsHourly(sdk = 36))
    }

    @Test fun thePassiveRequestIsThrottledToOneFixInFiveMinutes() {
        assertEquals(5 * minute, PlacesSource.PASSIVE_INTERVAL_MS)
        assertEquals(30f, PlacesSource.PASSIVE_MIN_DISTANCE_M)
        assertEquals(minute, PlacesSource.GPS_TRY_MS)
        assertEquals(60 * minute, PlacesSource.GPS_HOURLY_MS)
    }

    @Test fun aFixIsNeededOnlyWhenTheNewestIsMissingOldOrRough() {
        assertTrue(PlacesSource.needsFix(now, fixAt = null, accuracyM = null))
        assertTrue(PlacesSource.needsFix(now, now - 30 * minute, 10.0))
        assertFalse(PlacesSource.needsFix(now, now - 30 * minute + 1, 10.0))
        assertTrue(PlacesSource.needsFix(now, now, 100.5))
        assertFalse(PlacesSource.needsFix(now, now, 100.0))
        assertTrue(PlacesSource.needsFix(now, now, null))
    }

    @Test fun aTryBeginsOnlyWithTriesAndANeed() {
        val fresh = GpsBudget()
        assertTrue(PlacesSource.shouldTryGps(tries, need = true, now = now, budget = fresh))
        assertFalse(PlacesSource.shouldTryGps(tries, need = false, now = now, budget = fresh))
        for (other in listOf(none, passiveOnly, Requests(passive = true, gps = Gps.HOURLY))) {
            assertFalse(PlacesSource.shouldTryGps(other, need = true, now = now, budget = fresh), other.toString())
        }
    }

    @Test fun triesAreAtLeastHalfAnHourApart() {
        assertFalse(PlacesSource.shouldTryGps(tries, true, now, GpsBudget().spend(now - 30 * minute + 1)))
        assertTrue(PlacesSource.shouldTryGps(tries, true, now, GpsBudget().spend(now - 30 * minute)))
        // a clock set back does not stop the tries for good
        assertTrue(PlacesSource.shouldTryGps(tries, true, now, GpsBudget().spend(now + 60 * minute)))
    }

    @Test fun atMostTwelveTriesADayAndANewDayStartsAgain() {
        val day = PlacesSource.dayOf(now) * 86_400_000L
        var b = GpsBudget()
        var t = day
        repeat(PlacesSource.GPS_DAY_MAX) {
            assertTrue(PlacesSource.shouldTryGps(tries, true, t, b), "try ${it + 1}")
            b = b.spend(t)
            t += 31 * minute
        }
        assertEquals(PlacesSource.GPS_DAY_MAX, b.count)
        assertFalse(PlacesSource.shouldTryGps(tries, true, t, b))
        val tomorrow = day + 86_400_000L
        assertTrue(PlacesSource.shouldTryGps(tries, true, tomorrow, b))
        assertEquals(1, b.spend(tomorrow).count)
    }

    @Test fun aTryIsRunningForItsMinuteOnly() {
        assertTrue(PlacesSource.tryRunning(now, now))
        assertTrue(PlacesSource.tryRunning(now, now - minute + 1))
        assertFalse(PlacesSource.tryRunning(now, now - minute))
        assertFalse(PlacesSource.tryRunning(now, 0))
        assertFalse(PlacesSource.tryRunning(now, now + 1))
    }
}
