package io.github.namanwtf.engram.capture

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The screenshot job's boot marks across a restart, as ScreenshotWatcher.schedule applies them. */
class JobMarksTest {
    /** The marks kept in the plain preferences, carried from one call to the next as schedule() does. */
    private class Prefs(var bootSeen: Int = -1, var jobBoot: Int = -1, var lost: Boolean = false)

    private fun schedule(p: Prefs, boot: Int, pending: Boolean, afterBoot: Boolean = false, force: Boolean = false): Boolean {
        val plan = JobMarks.plan(force, afterBoot, pending, boot, p.bootSeen, p.jobBoot)
        p.bootSeen = plan.bootSeen
        if (plan.lost) p.lost = true
        if (plan.arm) p.jobBoot = boot
        return plan.arm
    }

    @Test fun aRestartWhereTheAppStartsFirstAndTheReceiverFindsTheJobWaiting() {
        val p = Prefs()
        schedule(p, boot = 7, pending = false, force = true) // the source switched on
        assertEquals(7, p.bootSeen)
        // restart: the app's start arms the job (it is gone after a restart, which is no loss)...
        assertTrue(schedule(p, boot = 8, pending = false))
        assertFalse(p.lost)
        assertTrue(JobMarks.bootMissed(p.bootSeen, 8, uptimeMs = 60_000L).not(), "not judged in the first minutes")
        // ...then the boot receiver runs and finds the job already waiting: it still notes that it ran
        assertFalse(schedule(p, boot = 8, pending = true, afterBoot = true))
        assertEquals(8, p.bootSeen)
        assertFalse(JobMarks.bootMissed(p.bootSeen, 8, uptimeMs = 3_600_000L))
    }

    @Test fun aRestartWithoutTheBootReceiverIsMissed() {
        val p = Prefs()
        schedule(p, boot = 7, pending = false, force = true)
        schedule(p, boot = 8, pending = false) // opened by hand after the restart; no broadcast came
        assertEquals(7, p.bootSeen)
        assertFalse(JobMarks.bootMissed(p.bootSeen, 8, uptimeMs = JobMarks.BOOT_GRACE_MS - 1))
        assertTrue(JobMarks.bootMissed(p.bootSeen, 8, uptimeMs = JobMarks.BOOT_GRACE_MS))
        // the source off (marks reset to -1): nothing to say
        assertFalse(JobMarks.bootMissed(-1, 8, uptimeMs = JobMarks.BOOT_GRACE_MS))
    }

    @Test fun aJobMissingInTheBootItWasArmedInWasDropped() {
        val p = Prefs()
        schedule(p, boot = 7, pending = false, force = true)
        assertTrue(schedule(p, boot = 7, pending = false))
        assertTrue(p.lost)
        // a waiting job is left alone
        val q = Prefs(bootSeen = 7, jobBoot = 7)
        assertFalse(schedule(q, boot = 7, pending = true))
        assertFalse(q.lost)
    }
}
