package io.github.namanwtf.engram.shots

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import io.github.namanwtf.engram.EngramApp
import io.github.namanwtf.engram.core.shots.ShotPreviews
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.vault.Session

/**
 * Makes the previews of screenshots that have none (D192): those kept before previews existed, and any whose preview could not be made
 * when it was taken. Newest first. Needs the open memory (the images are encrypted), so it runs from [ShotsJobService] while the phone
 * charges and Engram is open, or for a few items when the old-screenshot review needs them. A picture that cannot be decoded is left
 * as it is (its review tile says so).
 */
object ShotPreviewWork {
    private const val BATCH = 20

    /** Works through the screenshots without a preview; true when none is left that could be made. */
    fun run(app: EngramApp, shouldStop: () -> Boolean): Boolean {
        val s = app.vault.session ?: return false
        val failed = HashSet<String>()
        while (true) {
            if (shouldStop() || app.vault.session !== s) return false
            val batch = onStore(app, s) { ShotPreviews(this).missing(BATCH + failed.size) }?.filter { it.first !in failed } ?: return false
            if (batch.isEmpty()) return true
            for ((itemId, imageId) in batch.take(BATCH)) {
                if (shouldStop() || app.vault.session !== s) return false
                if (!makeOne(app, s, itemId, imageId)) failed += itemId
            }
        }
    }

    /** Makes the previews of [itemIds] that lack one; returns the items whose picture could not be decoded. */
    fun forItems(app: EngramApp, itemIds: Collection<String>): Set<String> {
        val s = app.vault.session ?: return emptySet()
        val wanted = itemIds.toSet()
        val missing = onStore(app, s) { ShotPreviews(this).missingOf(wanted) } ?: return emptySet()
        return missing.filterNot { (itemId, imageId) -> makeOne(app, s, itemId, imageId) }.map { it.first }.toSet()
    }

    private fun makeOne(app: EngramApp, s: Session, itemId: String, imageId: String): Boolean {
        val bytes = runCatching { onStore(app, s) { readAttachment(imageId) } }.getOrNull() ?: return false
        val preview = try { ThumbnailMaker.make(bytes) } finally { bytes.fill(0) } ?: return false
        return runCatching { onStore(app, s) { ShotPreviews(this).add(itemId, preview.mime, preview.bytes) } }.getOrNull() == true
    }

    private fun <T> onStore(app: EngramApp, s: Session, block: MemoryStore.() -> T): T? = synchronized(s.store.lock) {
        if (app.vault.session !== s) null else s.store.block()
    }
}

/**
 * Makes the missing previews while the phone charges (JobScheduler, no polling, no wake lock), armed at unlock when some are missing and
 * dropped at lock, like the OCR job.
 */
class ShotsJobService : JobService() {
    @Volatile private var stopped = false

    override fun onStartJob(params: JobParameters): Boolean {
        stopped = false
        val app = applicationContext as EngramApp
        Thread({
            runCatching { ShotPreviewWork.run(app) { stopped } }
            jobFinished(params, false) // not rescheduled: the next unlock arms it again if anything is still missing
        }, "engram-previews").apply { priority = Thread.MIN_PRIORITY }.start()
        return true
    }

    /** Charging stopped: stop between pictures and run again later. */
    override fun onStopJob(params: JobParameters): Boolean { stopped = true; return true }

    companion object {
        private const val JOB_ID = 4230

        fun schedule(context: Context): Boolean = try {
            val js = context.getSystemService(JobScheduler::class.java)
            if (js.getPendingJob(JOB_ID) != null) true
            else js.schedule(
                JobInfo.Builder(JOB_ID, ComponentName(context, ShotsJobService::class.java))
                    .setRequiresCharging(true)
                    .setRequiresBatteryNotLow(true)
                    .build(),
            ) == JobScheduler.RESULT_SUCCESS
        } catch (_: Exception) { false }

        fun cancel(context: Context) { runCatching { context.getSystemService(JobScheduler::class.java).cancel(JOB_ID) } }
    }
}
