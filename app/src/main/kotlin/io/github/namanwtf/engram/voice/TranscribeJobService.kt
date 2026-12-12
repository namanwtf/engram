package io.github.namanwtf.engram.voice

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import io.github.namanwtf.engram.engram

/**
 * Transcribes waiting voice notes while the phone is charging. A JobScheduler job with a charging constraint: no polling, no wake lock
 * of Engram's own, no foreground service. It is armed only while the memory is unlocked, a speech model is ready and something is
 * waiting, and cancelled when the memory locks, because the audio cannot be read without the keys. Android stops the job when charging
 * ends; it is then re-armed.
 *
 * It shares the charging constraint with the OCR job (4204), so both may start together: it takes the shared model lock first (D81) and
 * waits, without polling, while OCR holds it. If Android stops it while it waits, nothing has been counted and it asks to be run again.
 * If the person taps "Read text now" meanwhile, it stops at its next step and asks to be run again.
 *
 * Honest limit: Engram locks when the screen goes off (and after the auto-lock delay), so in practice this runs only while Engram is
 * open, or was just left, on the charger. Notes otherwise wait for "Transcribe now" or the next time that happens; the item says so
 * (docs/decisions.md D51 and D55).
 *
 * Not "charging and idle": Android counts a phone as idle only after its screen has been off for a long while, so a job that waited for
 * idle would always find the memory locked.
 */
class TranscribeJobService : JobService() {
    @Volatile private var stop = false

    override fun onStartJob(params: JobParameters): Boolean {
        val app = engram
        if (app.vault.session == null) return false // locked: nothing can be read; armed again at the next unlock
        stop = false
        Thread({
            val r = runCatching { app.voice.transcribePending { stop } }.getOrNull()
            // stopped by Android, or gave way to an OCR the person asked for, with notes still waiting: run again later
            jobFinished(params, r != null && r.left != 0 && (stop || r.gaveWay))
        }, "engram-transcribe").apply { isDaemon = true }.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        stop = true // charging ended or Android needs the resources: the model stops at its next step
        engram.models.work.wake() // and a run still waiting for the model lock sees it at once
        return true
    }

    companion object {
        /** 4201 is the screenshot watcher; the calendar has no job (D28); 4204 is OCR. */
        const val JOB_ID = 4203

        /** Arms the job when a speech model is usable. The caller has checked that voice notes are waiting. */
        fun schedule(context: Context): Boolean {
            if (Speech.status(context.engram) !is SpeechStatus.Ready) return false
            val js = context.getSystemService(JobScheduler::class.java) ?: return false
            if (js.getPendingJob(JOB_ID) != null) return true
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, TranscribeJobService::class.java))
                .setRequiresCharging(true)
                .setRequiresBatteryNotLow(true)
                .build()
            return js.schedule(job) == JobScheduler.RESULT_SUCCESS
        }

        fun cancel(context: Context) { context.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID) }
    }
}
