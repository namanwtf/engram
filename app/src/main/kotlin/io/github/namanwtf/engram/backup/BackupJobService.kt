package io.github.namanwtf.engram.backup

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import io.github.namanwtf.engram.engram

/**
 * Writes an automatic backup (D133). Two JobScheduler jobs, no polling, no wake lock, no foreground service:
 * - [DAILY] (4215): "charging" and "battery not low", persisted across a restart of the phone. While Engram is **locked** (the phone
 *   on its charger overnight) it writes a vault snapshot, which needs no key. While Engram is open it does nothing: the snapshot is
 *   made at the next lock, where the job is armed again. After a run it is armed for the next day (it waits until local midnight once
 *   a backup was made today), so there is at most one a calendar day.
 * - [NOW] (4216): "Back up now", run at once, on battery too: an export, while Engram is open.
 *
 * Android stops a job when charging ends: the copy stops at its next read, its file is deleted, and the job is armed again.
 */
class BackupJobService : JobService() {
    @Volatile private var stopped = false

    override fun onStartJob(params: JobParameters): Boolean {
        val app = engram
        val manual = params.jobId == NOW
        if (manual && app.vault.session == null) return false // "Back up now" needs the open memory
        stopped = false
        Thread({
            if (manual) runCatching { app.backups.run(manual = true) { stopped } }
            else runCatching { app.backups.runSnapshot { stopped } } // open: nothing now, armed again at the next lock
            jobFinished(params, false)
            // the job that ran is finished: armed again for the next one (scheduling it while it ran would have stopped it)
            if (!manual) runCatching { app.backups.armDaily(replace = true) }
        }, "engram-backup").apply { isDaemon = true }.start()
        return true
    }

    /** Charging ended, or Android needs the resources: the run stops at its next read and its file is deleted. */
    override fun onStopJob(params: JobParameters): Boolean {
        stopped = true
        return false
    }

    companion object {
        /** Part 2's block is 4215 to 4219 (4201 screenshots, 4203 transcription, 4204 OCR). */
        const val DAILY = 4215
        const val NOW = 4216

        /**
         * Arms [DAILY], to run no sooner than [waitMs] from now, on the charger with a battery that is not low. A job already waiting
         * is left as it is unless [replace]. Persisted: Android keeps it across a restart of the phone (this uses the
         * RECEIVE_BOOT_COMPLETED permission Engram already holds for its other persisted jobs and reminders; no receiver is added).
         */
        fun scheduleDaily(context: Context, waitMs: Long = 0L, replace: Boolean = false): Boolean {
            val js = context.getSystemService(JobScheduler::class.java) ?: return false
            if (!replace && js.getPendingJob(DAILY) != null) return true
            val job = JobInfo.Builder(DAILY, ComponentName(context, BackupJobService::class.java))
                .setRequiresCharging(true)
                .setRequiresBatteryNotLow(true)
                .setMinimumLatency(waitMs.coerceAtLeast(0L))
                .setPersisted(true)
                .build()
            return js.schedule(job) == JobScheduler.RESULT_SUCCESS
        }

        fun scheduleNow(context: Context): Boolean {
            val js = context.getSystemService(JobScheduler::class.java) ?: return false
            if (js.getPendingJob(NOW) != null) return true // scheduling the same id again would stop a run that has started
            val job = JobInfo.Builder(NOW, ComponentName(context, BackupJobService::class.java))
                .setOverrideDeadline(0)
                .build()
            return js.schedule(job) == JobScheduler.RESULT_SUCCESS
        }

        fun cancelNow(context: Context) { runCatching { context.getSystemService(JobScheduler::class.java)?.cancel(NOW) } }

        fun cancelAll(context: Context) {
            runCatching { context.getSystemService(JobScheduler::class.java)?.run { cancel(DAILY); cancel(NOW) } }
        }
    }
}
