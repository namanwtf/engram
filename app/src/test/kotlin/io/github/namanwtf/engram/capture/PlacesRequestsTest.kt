package io.github.namanwtf.engram.capture

import kotlin.test.Test
import kotlin.test.assertEquals

/** Which location requests Engram holds: off or without access none; a timed pause keeps only the passive one; "until I resume" none. */
class PlacesRequestsTest {
    private val none = PlacesSource.Requests(passive = false, gps = false)

    @Test fun offOrWithoutAccessHoldsNothing() {
        assertEquals(none, PlacesSource.requests(on = false, access = true, pauseEnd = null, gps = true))
        assertEquals(none, PlacesSource.requests(on = true, access = false, pauseEnd = null, gps = true))
    }

    @Test fun notPausedFollowsTheGpsChoice() {
        assertEquals(PlacesSource.Requests(passive = true, gps = false), PlacesSource.requests(true, true, null, gps = false))
        assertEquals(PlacesSource.Requests(passive = true, gps = true), PlacesSource.requests(true, true, null, gps = true))
    }

    @Test fun aTimedPauseKeepsThePassiveRequestSoPlacesGoesOnByItself() {
        assertEquals(PlacesSource.Requests(passive = true, gps = false), PlacesSource.requests(true, true, pauseEnd = 1_800_000_000_000L, gps = true))
    }

    @Test fun untilIResumeHoldsNothing() {
        assertEquals(none, PlacesSource.requests(true, true, pauseEnd = Long.MAX_VALUE, gps = true))
    }
}
