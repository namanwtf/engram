package io.github.namanwtf.engram.capture

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The past screenshots brought in once (D417): newest first, from before screenshots were kept, never one the watcher takes. */
class PastShotsRuleTest {
    private val from = 1_800_000_000L // the second the screenshots source was switched on

    @Test fun theFirstWindowEndsBeforeTheSecondTheSourceWasSwitchedOn() {
        // the start notes media id 0 for that second: the watcher takes every screenshot of it, so none of them is past
        assertTrue(PastShotsRule.isPast(from - 1, 99, from, 0L))
        assertFalse(PastShotsRule.isPast(from, 1, from, 0L), "the watcher's, not the past's")
        assertFalse(PastShotsRule.isPast(from + 5, 1, from, 0L))
    }

    @Test fun goingOnAfterAStopSkipsWhatWasDone() {
        // the last one done: added at t, media id 40; newest first, so what is left is older, or of the same second with a smaller id
        val t = from - 100
        assertTrue(PastShotsRule.isPast(t, 39, t, 40))
        assertFalse(PastShotsRule.isPast(t, 40, t, 40), "done already")
        assertFalse(PastShotsRule.isPast(t, 41, t, 40), "done before it, newest first")
        assertTrue(PastShotsRule.isPast(t - 1, 1_000, t, 40))
    }

    @Test fun itReachesBackThreeMonthsAndTakesAFewHundredAtMost() {
        assertEquals(from - 90 * 86_400L, PastShotsRule.since(from))
        assertEquals(300, PastShotsRule.MAX)
    }
}
