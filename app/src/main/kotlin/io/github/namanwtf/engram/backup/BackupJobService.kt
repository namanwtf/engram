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
 * - [DAILY] (4215): "charging" and "battery not low"; armed when the memory opens and no backup was written today; cancelled when
 *   the memory locks, because a backup needs the open memory. Android stops it when charging ends; it is then armed again at the next
 *   unlock that finds a backup due.
 * - [NOW] (4216): "Back up now", run at once, on battery too.
 *
 * Honest limit (as for transcription, D55): Engram locks when the screen goes off and after the auto-lock delay, so the daily job
 * runs in practice only while Engram is open, or was just left, on the charger. Settings > Backup shows how many days ago the last
 * backup was.
 */
class BackupJobService : JobService() {
    @Volatile private var stopped = false

    override fun onStartJob(params: JobParameters): Boolean {
        val app = engram
        if (app.vault.session == null) return false // locked: armed again at the next unlock
        stopped = false
        val manual = params.jobId == NOW
        Thread({
            runCatching { app.backups.run(manual) { stopped } }
            jobFinished(params, false) // a failed or stopped run is tried again at the next unlock that finds one due
        }, "engram-backup").apply { isDaemon = true }.start()
        return true
    }

    /** Charging ended, or Android needs the resources: the run stops at its next record and its file is deleted. */
    override fun onStopJob(params: JobParameters): Boolean {
        stopped = true
        return false
    }

    companion object {
        /** Part 2's block is 4215 to 4219 (4201 screenshots, 4203 transcription, 4204 OCR). */
        const val DAILY = 4215
        const val NOW = 4216

        fun scheduleDaily(context: Context): Boolean {
            val js = context.getSystemService(JobScheduler::class.java) ?: return false
            if (js.getPendingJob(DAILY) != null) return true
            val job = JobInfo.Builder(DAILY, ComponentName(context, BackupJobService::class.java))
                .setRequiresCharging(true)
                .setRequiresBatteryNotLow(true)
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

        fun cancelAll(context: Context) {
            runCatching { context.getSystemService(JobScheduler::class.java)?.run { cancel(DAILY); cancel(NOW) } }
        }
    }
}
