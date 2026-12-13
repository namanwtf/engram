package io.github.namanwtf.engram.shots

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import io.github.namanwtf.engram.EngramApp
import io.github.namanwtf.engram.core.shots.ExpiryCandidates
import io.github.namanwtf.engram.core.shots.ImageImportance
import io.github.namanwtf.engram.core.shots.PreviewResult
import io.github.namanwtf.engram.core.shots.ShotPreviews
import io.github.namanwtf.engram.core.store.MemoryStore
import io.github.namanwtf.engram.vault.Session

/**
 * Makes the previews of screenshots that have none (D192): those kept before previews existed, and any whose preview could not be made
 * when it was taken. Newest first. Needs the open memory (the images are encrypted), so it runs from [ShotsJobService] while the phone
 * charges and Engram is open, or for a bounded few when the old-screenshot review opens ([forReview]). A picture that cannot be decoded
 * at all is remembered ([ShotPreviews.markUndecodable]) and keeps its full image; any other failure is tried again later.
 */
object ShotPreviewWork {
    private const val BATCH = 20

    /** At most this many previews are made when the review opens, in the foreground ... */
    const val REVIEW_PREVIEWS = 48
    /** ... and for at most this long, so the review opens quickly; the rest are made while the phone charges or at the next visit. */
    private const val REVIEW_BUDGET_MS = 8_000L

    /** What came of one screenshot. */
    enum class Done { MADE, UNDECODABLE, RETRY_LATER }

    /** Works through the screenshots without a preview; true when none is left that could be made. */
    fun run(app: EngramApp, shouldStop: () -> Boolean): Boolean {
        val s = app.vault.session ?: return false
        val later = HashSet<String>()
        while (true) {
            if (shouldStop() || app.vault.session !== s) return false
            val batch = onStore(app, s) { ShotPreviews(this).missing(BATCH + later.size) }?.filter { it.first !in later } ?: return false
            if (batch.isEmpty()) return later.isEmpty()
            for ((itemId, imageId) in batch.take(BATCH)) {
                if (shouldStop() || app.vault.session !== s) return false
                if (makeOne(app, s, itemId, imageId) == Done.RETRY_LATER) later += itemId
            }
        }
    }

    /**
     * When "Old screenshots you may not need" opens: makes the previews of the old screenshots that would be offered but have none yet,
     * at most [REVIEW_PREVIEWS] and for a few seconds, so each one can be seen before it is offered (a screenshot without a preview is
     * never offered). Returns how many were made.
     */
    fun forReview(app: EngramApp, importance: ImageImportance, shouldStop: () -> Boolean = { false }): Int {
        val s = app.vault.session ?: return 0
        val until = System.currentTimeMillis() + REVIEW_BUDGET_MS
        val wanted = onStore(app, s) { ExpiryCandidates(this, importance).needingPreview(now(), REVIEW_PREVIEWS) } ?: return 0
        var made = 0
        for ((itemId, imageId) in wanted) {
            if (shouldStop() || app.vault.session !== s || System.currentTimeMillis() > until) break
            if (makeOne(app, s, itemId, imageId) == Done.MADE) made++
        }
        return made
    }

    /**
     * One preview: read the image, decode it, store the preview. Only a real decode failure ([PreviewResult.Undecodable]) is recorded;
     * a failed read, a session that changed, memory or a failed store are [Done.RETRY_LATER].
     */
    internal fun makeOne(app: EngramApp, s: Session, itemId: String, imageId: String): Done {
        val bytes = runCatching { onStore(app, s) { readAttachment(imageId) } }.getOrNull() ?: return Done.RETRY_LATER
        val result = try { ThumbnailMaker.make(bytes) } finally { bytes.fill(0) }
        return outcome(result) { r ->
            runCatching {
                onStore(app, s) {
                    when (r) {
                        is PreviewResult.Made -> ShotPreviews(this).add(itemId, r.mime, r.bytes)
                        PreviewResult.Undecodable -> ShotPreviews(this).markUndecodable(itemId)
                        is PreviewResult.RetryLater -> false
                    }
                }
            }.getOrNull() == true
        }
    }

    /** The verdict for [result], given whether storing it ([store]) worked: kept apart from Android so it is tested on the JVM. */
    internal fun outcome(result: PreviewResult, store: (PreviewResult) -> Boolean): Done = when (result) {
        is PreviewResult.RetryLater -> Done.RETRY_LATER
        is PreviewResult.Made -> if (store(result)) Done.MADE else Done.RETRY_LATER
        PreviewResult.Undecodable -> if (store(result)) Done.UNDECODABLE else Done.RETRY_LATER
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
