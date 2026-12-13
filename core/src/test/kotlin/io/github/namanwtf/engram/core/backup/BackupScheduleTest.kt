package io.github.namanwtf.engram.core.backup

import io.github.namanwtf.engram.core.backup.BackupSchedule.Outcome
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BackupScheduleTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val night = ZonedDateTime.of(2026, 12, 13, 2, 0, 0, 0, zone).toInstant().toEpochMilli()
    private val hour = 3_600_000L

    @Test fun aGoodBackupWaitsUntilAfterMidnight() {
        val s = BackupSchedule.afterRun(BackupSchedule.State(lastGoodAt = night, failures = 2, retryAfter = night + 5 * hour), Outcome.DONE, night)
        assertEquals(0, s.failures)
        val wait = BackupSchedule.armDelay(s, night, zone)!!
        assertEquals(22 * hour + 60_000L, wait) // 02:00 to a minute after the next midnight
        assertTrue(BackupSchedule.rearmAfter(Outcome.DONE))
    }

    @Test fun noOutcomeArmsARunAtOnceAgain() {
        // the review's loop: every outcome but a good one used to arm a job that could run at once, again and again on the charger
        for (o in Outcome.entries) {
            val s = BackupSchedule.afterRun(BackupSchedule.State(lastGoodAt = null), o, night)
            val wait = if (BackupSchedule.rearmAfter(o)) BackupSchedule.armDelay(s, night, zone) else null
            when (o) {
                Outcome.DONE -> {} // lastGoodAt is set by the caller; covered above
                Outcome.NOT_DUE -> {}
                Outcome.UNLOCKED, Outcome.NO_ACCESS -> assertNull(wait, "$o is not armed again by the run")
                Outcome.STOPPED, Outcome.FAILED -> assertTrue(wait!! >= BackupSchedule.FIRST_BACKOFF_MS, "$o backs off")
            }
        }
    }

    @Test fun theBackoffGrowsAndIsCapped() {
        var s = BackupSchedule.State(lastGoodAt = null)
        val waits = (1..8).map { s = BackupSchedule.afterRun(s, Outcome.FAILED, night); BackupSchedule.armDelay(s, night, zone)!! }
        assertEquals(listOf(3, 6, 12, 24, 24, 24, 24, 24).map { it * hour }, waits)
        // a good backup starts it over
        s = BackupSchedule.afterRun(s.copy(lastGoodAt = night), Outcome.DONE, night)
        assertEquals(0, s.failures); assertEquals(0L, s.retryAfter)
    }

    @Test fun aFolderThatCannotBeReachedIsNotArmedUntilChosenAgain() {
        val s = BackupSchedule.afterRun(BackupSchedule.State(lastGoodAt = null), Outcome.NO_ACCESS, night)
        assertTrue(s.needsFolder)
        assertFalse(BackupSchedule.rearmAfter(Outcome.NO_ACCESS))
        assertNull(BackupSchedule.armDelay(s, night, zone), "not even at the next lock")
        assertEquals(0L, BackupSchedule.armDelay(s.copy(needsFolder = false), night, zone)) // a folder chosen again: due at once
    }

    @Test fun anUnlockLeavesTheStateAndTheLockArmsIt() {
        val before = BackupSchedule.State(lastGoodAt = null, failures = 1, retryAfter = night + hour)
        val s = BackupSchedule.afterRun(before, Outcome.UNLOCKED, night)
        assertEquals(before, s)
        assertFalse(BackupSchedule.rearmAfter(Outcome.UNLOCKED))
        // the lock arms it, still behind the back-off of the earlier failure
        assertEquals(hour, BackupSchedule.armDelay(s, night, zone))
    }
}
