package io.github.namanwtf.engram.ui.state

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** "Not now" holds for its length and never longer, also when the clock is moved back (D277). */
class SnoozeTest {
    private val now = 1_700_000_000_000L
    private val day = 24 * 3_600_000L

    private val lengths = listOf(SETUP_CARD_SNOOZE_MS, BACKUP_CARD_SNOOZE_MS, OLD_SHOTS_CARD_SNOOZE_MS, MATTERS_CARD_SNOOZE_MS)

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

    @Test fun theSetupAndBackupCardsComeBackWhenTheClockGoesBack() {
        val steps = SetupGuide.steps(SetupFacts())
        assertFalse(setupCardShown(steps, snoozedUntil = now + SETUP_CARD_SNOOZE_MS, now = now))
        assertTrue(setupCardShown(steps, snoozedUntil = now + SETUP_CARD_SNOOZE_MS, now = now - day), "clock a day back")
        assertFalse(backupCardShown(gone = false, snoozedUntil = now + BACKUP_CARD_SNOOZE_MS, now = now))
        assertTrue(backupCardShown(gone = false, snoozedUntil = now + BACKUP_CARD_SNOOZE_MS, now = now - day), "clock a day back")
        assertFalse(backupCardShown(gone = true, snoozedUntil = now + BACKUP_CARD_SNOOZE_MS, now = now - day), "\"I saved them\" still holds")
    }
}
