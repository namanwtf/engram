package io.github.namanwtf.engram.capture

import android.content.ContentResolver
import android.content.Context
import android.provider.MediaStore
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.engram

/**
 * The screenshots that were already on the phone when Engram started keeping them (D416). Offered once, after photo access is
 * allowed for a memory that "Start" made; brought in only when the person says so. Newest first, from the last [PastShotsRule.DAYS]
 * days and at most [PastShotsRule.MAX] of them, through the same door as a new screenshot ([ScreenshotWatcher.keep]): sealed into the
 * inbox, never one taken while the backup words were on screen. Where it is, is kept in plain preferences (dates and a media id
 * only), so it goes on at the next unlock after Engram's process was stopped. Switching screenshots off ends it.
 */
object PastScreenshots {
    /** How many past screenshots would be brought in (at most [PastShotsRule.MAX]); 0 without photo access. Reads the media database only. */
    fun count(context: Context): Int = runCatching {
        if (!ScreenshotWatcher.hasAccess(context)) return 0
        val prefs = context.engram.prefs
        val before = prefs.screenshotsFrom.takeIf { it > 0 } ?: return 0
        var n = 0
        rows(context, PastShotsRule.since(System.currentTimeMillis() / 1000), before) { c ->
            if (PastShotsRule.isPast(c.getLong(ScreenshotWatcher.FOLDER_COLUMNS + 1), c.getLong(ScreenshotWatcher.FOLDER_COLUMNS), before, 0L)) n++
            n < PastShotsRule.MAX
        }
        n
    }.getOrDefault(0)

    /** "Bring them in": notes how far back it goes and how many, so [run] (now or after a restart) knows where it is. */
    fun start(context: Context, count: Int) {
        val prefs = context.engram.prefs
        prefs.pastShotsSince = PastShotsRule.since(System.currentTimeMillis() / 1000)
        prefs.pastShotsBefore = prefs.screenshotsFrom
        prefs.pastShotsBeforeId = 0L // none of the second the source was switched on: the watcher takes those
        prefs.pastShotsLeft = count.coerceIn(0, PastShotsRule.MAX)
    }

    /** Whether some are still to be brought in. */
    fun running(context: Context): Boolean = context.engram.prefs.pastShotsLeft > 0

    /**
     * Brings in what is left, newest first. Blocking (run it off the main thread). Returns how many were kept. Stops for good when the
     * screenshots source is off or photo access is gone, and for now (the place is kept) when the inbox refuses one.
     */
    fun run(context: Context): Int {
        val prefs = context.engram.prefs
        if (prefs.pastShotsLeft <= 0) return 0
        if (!prefs.sourceOn(CaptureSource.SCREENSHOT.wire, false) || !ScreenshotWatcher.hasAccess(context)) { prefs.pastShotsLeft = 0; return 0 }
        var kept = 0
        var stopped = false
        runCatching {
            rows(context, prefs.pastShotsSince, prefs.pastShotsBefore) { c ->
                val id = c.getLong(ScreenshotWatcher.FOLDER_COLUMNS)
                val added = c.getLong(ScreenshotWatcher.FOLDER_COLUMNS + 1)
                if (!PastShotsRule.isPast(added, id, prefs.pastShotsBefore, prefs.pastShotsBeforeId)) return@rows true
                if (!prefs.sourceOn(CaptureSource.SCREENSHOT.wire, false)) { prefs.pastShotsLeft = 0; return@rows false }
                val o = ScreenshotWatcher.keep(context, id, added, c.getString(ScreenshotWatcher.FOLDER_COLUMNS + 2))
                if (o is Capturer.Outcome.Failed) { stopped = true; return@rows false }
                if (o == Capturer.Outcome.Saved) kept++
                prefs.pastShotsBefore = added
                prefs.pastShotsBeforeId = id
                prefs.pastShotsLeft = prefs.pastShotsLeft - 1
                prefs.pastShotsLeft > 0
            }
        }
        // the media database has no more of them (fewer than counted: some were deleted meanwhile): done
        if (!stopped && prefs.pastShotsLeft > 0) prefs.pastShotsLeft = 0
        return kept
    }

    /** The rows in a screenshot folder added from [since] up to [before] (seconds), newest first; [each] says whether to go on. */
    private fun rows(context: Context, since: Long, before: Long, each: (android.database.Cursor) -> Boolean) {
        // "<=": the same second can hold several shots, [PastShotsRule.isPast] tells them apart
        val q = ScreenshotWatcher.query(">=", since, until = before).apply {
            putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${MediaStore.Images.Media.DATE_ADDED} DESC, ${MediaStore.Images.Media._ID} DESC")
        }
        val projection = ScreenshotWatcher.folderColumns + arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_ADDED, MediaStore.Images.Media.MIME_TYPE)
        context.contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, projection, q, null)?.use { c ->
            while (c.moveToNext()) {
                if (!ScreenshotWatcher.isScreenshot(c)) continue
                if (!each(c)) break
            }
        }
    }
}

/** The window of past screenshots as plain rules (tested on the JVM). */
internal object PastShotsRule {
    /** How far back the past screenshots go. */
    const val DAYS = 90

    /** How many are brought in at most (each one is a full picture sealed into the memory). */
    const val MAX = 300

    fun since(nowSeconds: Long): Long = nowSeconds - DAYS * 86_400L

    /**
     * Whether the screenshot [id], added at [added], is still to come: older than the last one done ([before], [beforeId]), or of the
     * same second with a smaller media id.
     */
    fun isPast(added: Long, id: Long, before: Long, beforeId: Long): Boolean = added < before || (added == before && id < beforeId)
}
