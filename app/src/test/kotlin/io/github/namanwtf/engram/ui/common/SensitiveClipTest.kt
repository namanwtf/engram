package io.github.namanwtf.engram.ui.common

import io.github.namanwtf.engram.ui.common.SensitiveClip.Verdict
import io.github.namanwtf.engram.ui.lock.OwnerCheck
import io.github.namanwtf.engram.ui.lock.ownerCheck
import io.github.namanwtf.engram.ui.state.backupCardShown
import io.github.namanwtf.engram.ui.state.BACKUP_CARD_SNOOZE_MS
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The small rules of Settings > Backup: whose clip is cleared, when a check of the owner passes, when the Home card is back. */
class SensitiveClipTest {
    @Test fun onlyEngramsOwnClipIsCleared() {
        assertEquals(Verdict.OURS, SensitiveClip.verdict(SensitiveClip.LABEL, inFront = false))
        assertEquals(Verdict.OURS, SensitiveClip.verdict(SensitiveClip.LABEL, inFront = true))
        assertEquals(Verdict.NOT_OURS, SensitiveClip.verdict("a link the person copied", inFront = false), "copied since: left alone")
        assertEquals(Verdict.NOT_OURS, SensitiveClip.verdict(null, inFront = true), "in front, Android tells the truth: nothing of Engram's")
        assertEquals(Verdict.UNKNOWN, SensitiveClip.verdict(null, inFront = false), "in the background Android does not say: cleared later, not blindly")
    }

    @Test fun aCheckOfTheOwnerPassesWithoutAPromptOnlyOnAPhoneWithNoScreenLock() {
        assertEquals(OwnerCheck.PROCEED, ownerCheck(hasPrompt = true, noScreenLock = true))
        assertEquals(OwnerCheck.PROCEED, ownerCheck(hasPrompt = false, noScreenLock = true))
        assertEquals(OwnerCheck.ASK, ownerCheck(hasPrompt = true, noScreenLock = false))
        assertEquals(OwnerCheck.FAIL, ownerCheck(hasPrompt = false, noScreenLock = false), "no prompt to show is not a pass")
    }

    @Test fun notNowPutsTheBackupCardAwayFor30DaysAndISavedThemForGood() {
        val now = 1_797_000_000_000L
        assertTrue(backupCardShown(gone = false, snoozedUntil = 0, now = now))
        assertFalse(backupCardShown(gone = false, snoozedUntil = now + BACKUP_CARD_SNOOZE_MS, now = now + BACKUP_CARD_SNOOZE_MS - 1))
        assertTrue(backupCardShown(gone = false, snoozedUntil = now + BACKUP_CARD_SNOOZE_MS, now = now + BACKUP_CARD_SNOOZE_MS), "back after 30 days")
        assertFalse(backupCardShown(gone = true, snoozedUntil = 0, now = now))
    }
}
