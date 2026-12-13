package io.github.namanwtf.engram.core.shots

import io.github.namanwtf.engram.core.db.queryOne
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.store.MemoryStore

/**
 * The screenshots still waiting for their text (D191). [waiting]: how many have a picture job queued; [overdue]: how many of them were
 * taken [ScreenshotBacklog.OVERDUE_MS] (5 days) or more ago, which the item, the health report and the briefs say in words;
 * [oldestSince]: when the oldest of them was taken (null when none waits). [failed]: how many could not be read after every try and wait
 * for nothing now; they still count against the week, and "Read again" queues them once more.
 */
data class Backlog(val waiting: Int, val overdue: Int, val oldestSince: Long?, val failed: Int = 0) {
    /** Worth a line: at least one screenshot has waited five days. */
    val late: Boolean get() = overdue > 0

    companion object { val NONE = Backlog(0, 0, null) }
}

/** One queued picture job: its item, since when it waits (the job's time) and when the item itself was made. */
data class QueuedRead(val itemId: String, val since: Long, val itemCreatedAt: Long)

/**
 * The promise for screenshots: every one gets its text, people and dates read within a week. The reading itself is the OCR job (while
 * charging, D70) or "Read now"; this says what waits, how long, and in what order to read it. All of it on the open memory, under the
 * store's lock, from an index of the job queue (`jobs_kind_state`), so it stays fast however many screenshots are kept.
 */
class ScreenshotBacklog(private val store: MemoryStore) {
    /**
     * What waits now. **The morning brief and the night review (program part 5) call this**: "12 screenshots waiting for their text;
     * plug in while Engram is open to read them, or Read now" when [Backlog.late], and "3 screenshots could not be read; Read again"
     * when [Backlog.failed] is not zero.
     */
    fun backlog(now: Long = store.now()): Backlog = synchronized(store.lock) {
        val ocr = MemoryStore.JOB_OCR
        val shot = CaptureSource.SCREENSHOT.wire
        store.db.queryOne(BACKLOG_SQL, listOf(now - OVERDUE_MS, ocr, shot, ocr, shot)) { Backlog(it.getInt(0), it.getInt(1), it.getLongOrNull(2), it.getInt(3)) } ?: Backlog.NONE
    }

    /**
     * Since when [itemId]'s pictures wait to be read: when it was taken (the week runs from the screenshot, not from when its job was
     * queued), or null when nothing of it waits.
     */
    fun waitingSince(itemId: String): Long? = synchronized(store.lock) {
        store.db.queryOne(
            "SELECT i.created_at FROM items i WHERE i.id = ? AND EXISTS (SELECT 1 FROM jobs j WHERE j.item_id = i.id AND j.kind = ? AND j.state = 'pending')",
            listOf(itemId, MemoryStore.JOB_OCR),
        ) { it.getLong(0) }
    }

    /**
     * "Read again": the screenshots whose reading failed are queued once more, from zero tries. Not one whose picture file is missing
     * (nothing could read it). Returns how many.
     */
    fun readAgain(): Int = synchronized(store.lock) {
        store.db.execute(
            "UPDATE jobs SET state = 'pending', attempts = 0, last_error = NULL WHERE kind = ? AND state = 'failed' " +
                "AND $NOT_MISSING AND item_id IN (SELECT id FROM items WHERE source = ?)",
            listOf(MemoryStore.JOB_OCR, CaptureSource.SCREENSHOT.wire),
        )
    }

    /**
     * "Leave it": the person gives up on the screenshots whose reading failed. Their jobs are marked [GIVEN_UP]: they no longer count
     * as failed, are not queued again when new models come, and "Read text now" on the item still reads one. Returns how many.
     */
    fun leaveFailed(): Int = synchronized(store.lock) {
        store.db.execute(
            "UPDATE jobs SET state = '$GIVEN_UP' WHERE kind = ? AND state = 'failed' AND item_id IN (SELECT id FROM items WHERE source = ?)",
            listOf(MemoryStore.JOB_OCR, CaptureSource.SCREENSHOT.wire),
        )
    }

    /** Every item with a queued picture job, in the order to read them ([order]). */
    fun queue(now: Long = store.now()): List<String> = synchronized(store.lock) {
        val jobs = store.db.query(QUEUE_SQL, listOf(MemoryStore.JOB_OCR)) { QueuedRead(it.getString(0), it.getLong(1), it.getLong(2)) }
        order(jobs, now)
    }

    companion object {
        const val DAY_MS = 86_400_000L
        /** The state of a job the person chose to leave as it is ("Leave it"): never counted, never run by itself again. */
        const val GIVEN_UP = "given_up"
        /** A failure because the picture file itself is gone: nothing can read it, so it is neither counted nor queued again. */
        private const val NOT_MISSING = "COALESCE(last_error, '') NOT LIKE '%no such picture%'"
        /** A screenshot that has waited this long is said to be waiting, on the item and in the health report. */
        const val OVERDUE_MS = 5 * DAY_MS
        /** What is promised: every screenshot read within a week. */
        const val PROMISE_MS = 7 * DAY_MS
        /** What came in this recently is read first, newest first: it is what the person may look for now. */
        const val FRESH_MS = 2 * DAY_MS

        /**
         * From the index of waiting and failed jobs (`jobs_kind_state`) to their items: never a walk over every screenshot kept. The clock
         * of a waiting screenshot is the time it was taken. A failed one counts once, and not while it also waits, nor when its picture file
         * is missing.
         */
        internal const val BACKLOG_SQL =
            "SELECT COUNT(*), COALESCE(SUM(CASE WHEN since <= ? THEN 1 ELSE 0 END), 0), MIN(since), (" +
                "SELECT COUNT(DISTINCT f.item_id) FROM jobs f JOIN items fi ON fi.id = f.item_id WHERE f.kind = ? AND f.state = 'failed' AND fi.source = ? " +
                "AND COALESCE(f.last_error, '') NOT LIKE '%no such picture%' " +
                "AND NOT EXISTS (SELECT 1 FROM jobs p WHERE p.item_id = f.item_id AND p.kind = f.kind AND p.state = 'pending')" +
                ") FROM (" +
                "SELECT j.item_id, MIN(i.created_at) AS since FROM jobs j JOIN items i ON i.id = j.item_id " +
                "WHERE j.kind = ? AND j.state = 'pending' AND i.source = ? GROUP BY j.item_id)"
        internal const val QUEUE_SQL =
            "SELECT j.item_id, MIN(j.created_at), i.created_at FROM jobs j JOIN items i ON i.id = j.item_id WHERE j.kind = ? AND j.state = 'pending' GROUP BY j.item_id"

        /**
         * The order of work: first what came in within [FRESH_MS], the newest picture first (what the person may look for now); then the
         * backlog, the one that has waited longest first, so nothing passes the week while newer ones keep arriving. Ties go to the
         * newer item, then the id, so the order is stable.
         */
        fun order(jobs: List<QueuedRead>, now: Long): List<String> {
            val (fresh, old) = jobs.partition { it.since >= now - FRESH_MS }
            return fresh.sortedWith(compareByDescending<QueuedRead> { it.itemCreatedAt }.thenByDescending { it.since }.thenBy { it.itemId }).map { it.itemId } +
                old.sortedWith(compareBy<QueuedRead> { it.since }.thenByDescending { it.itemCreatedAt }.thenBy { it.itemId }).map { it.itemId }
        }
    }
}
