package io.github.namanwtf.engram.ui.state

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** "Not now" holds for its length and never longer, also when the clock is moved back (D277). */
class SnoozeTest {
    private val now = 1_700_000_000_000L
    private val day = 24 * 3_600_000L

    private val lengths = listOf(BACKUP_CARD_SNOOZE_MS, MATTERS_CARD_SNOOZE_MS)

    @Test fun holdsFromTheTapUntilItsEnd() {
        for (length in lengths) {
            val until = now + length
            assertTrue(snoozeHolds(until, now, length), "just put away")
            assertTrue(snoozeHolds(until, until - 1, length), "a moment before the end")
            assertFalse(snoozeHolds(until, until, length), "over at the end")
            assertFalse(snoozeHolds(until, until + day, length), "over after it")
        }
    }

    @Test fun aClockMovedBackEndsItAtOnce() {
        for (length in lengths) {
            val until = now + length
            assertFalse(snoozeHolds(until, now - 1, length), "a moment back: it would last longer than its length")
            assertFalse(snoozeHolds(until, now - 365 * day, length), "a year back")
        }
    }

    @Test fun neverSnoozedNeverHolds() {
        for (length in lengths) assertFalse(snoozeHolds(0, now, length))
    }

    @Test fun theBackupCardComesBackWhenTheClockGoesBack() {
        assertFalse(backupCardShown(gone = false, snoozedUntil = now + BACKUP_CARD_SNOOZE_MS, now = now))
        assertTrue(backupCardShown(gone = false, snoozedUntil = now + BACKUP_CARD_SNOOZE_MS, now = now - day), "clock a day back")
        assertFalse(backupCardShown(gone = true, snoozedUntil = now + BACKUP_CARD_SNOOZE_MS, now = now - day), "\"I saved them\" still holds")
    }

    @Test fun aNewMemoryOffersTheBackupWordsFromTheNextDay() {
        // "Start" holds the card back for a day (D417): the backup words are offered later, not on the first screen after Start
        val until = now + BACKUP_CARD_FIRST_DELAY_MS
        assertFalse(backupCardShown(gone = false, snoozedUntil = until, now = now))
        assertFalse(backupCardShown(gone = false, snoozedUntil = until, now = until - 1))
        assertTrue(backupCardShown(gone = false, snoozedUntil = until, now = until))
        assertTrue(BACKUP_CARD_FIRST_DELAY_MS <= BACKUP_CARD_SNOOZE_MS, "held by the same rule as Not now, so a clock moved back ends it too")
    }
}
