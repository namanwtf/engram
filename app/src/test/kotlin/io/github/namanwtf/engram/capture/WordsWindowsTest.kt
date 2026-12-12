package io.github.namanwtf.engram.capture

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The screenshot watcher never files a screenshot of the backup words (D100): the times they were on screen, and what they cover. */
class WordsWindowsTest {
    private val t0 = 1_797_000_000_000L // a fixed moment, in milliseconds
    private fun sec(ms: Long) = ms / 1000

    @Test fun aScreenshotWhileTheWordsAreShownOrJustAfterIsSkipped() {
        val w = WordsWindows().shown(t0).hidden(t0 + 20_000)
        assertTrue(w.covers(sec(t0)), "the same second as the words appeared")
        assertTrue(w.covers(sec(t0 + 10_000)), "while shown")
        assertTrue(w.covers(sec(t0 + 20_000 + WordsWindows.GRACE_MS - 1000)), "written a moment after they were hidden")
        assertFalse(w.covers(sec(t0 - 5_000)), "before they were shown")
        assertFalse(w.covers(sec(t0 + 20_000 + WordsWindows.GRACE_MS + 1000)), "well after")
    }

    @Test fun whileShownTheWindowIsRenewedAndAProcessThatDiesStopsSkippingSoonAfter() {
        var w = WordsWindows().shown(t0)
        assertTrue(w.covers(sec(t0 + WordsWindows.LEASE_MS - 1000)))
        assertFalse(w.covers(sec(t0 + WordsWindows.LEASE_MS + 1000)), "never renewed: the process died with the words on screen")
        w = w.shown(t0 + 60_000).shown(t0 + 120_000)
        assertEquals(1, w.windows.size, "renewals extend the one window")
        assertTrue(w.covers(sec(t0 + 150_000)))
    }

    @Test fun earlierWindowsStayUntilTheyAreAWeekOld() {
        // a scan that failed and runs later still sees that the words were on screen then
        val w = WordsWindows().shown(t0).hidden(t0 + 1_000).shown(t0 + 600_000).hidden(t0 + 601_000)
        assertEquals(2, w.windows.size)
        assertTrue(w.covers(sec(t0)) && w.covers(sec(t0 + 600_000)))
        assertFalse(w.covers(sec(t0 + 300_000)), "between the two")
        val later = w.shown(t0 + WordsWindows.KEEP_MS + 700_000)
        assertFalse(later.covers(sec(t0)), "a week later the old windows are gone")
    }

    @Test fun theStoredFormHoldsTimesOnlyAndSurvivesARestart() {
        val w = WordsWindows().shown(t0).hidden(t0 + 5_000)
        val stored = w.encode()
        assertTrue(stored.all { it.isDigit() || it == '-' || it == ',' }, "numbers only: $stored")
        assertEquals(w, WordsWindows.decode(stored))
        assertEquals(WordsWindows(), WordsWindows.decode(""))
        assertEquals(WordsWindows(listOf(1L to 2L)), WordsWindows.decode("x-1,1-2,5-3,7"), "unreadable parts are dropped")
    }

    @Test fun hidingWithNothingShownChangesNothing() {
        assertEquals(WordsWindows(), WordsWindows().hidden(t0))
    }
}
