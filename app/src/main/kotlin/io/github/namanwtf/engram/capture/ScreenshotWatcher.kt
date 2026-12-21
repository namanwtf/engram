package io.github.namanwtf.engram.capture

import android.Manifest
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewAttachment
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.model.NewOrigin
import io.github.namanwtf.engram.core.model.OriginRules
import io.github.namanwtf.engram.core.shots.ScreenshotFolders
import io.github.namanwtf.engram.core.shots.ShotFiles
import io.github.namanwtf.engram.shots.ThumbnailMaker
import io.github.namanwtf.engram.engram

/**
 * Notices new screenshots without polling: a JobScheduler job that Android wakes when the media database changes. It reads only images
 * that live in a screenshot folder, wherever the phone keeps it ([ScreenshotFolders], D416), and were added after the moment this
 * source was switched on, and never one taken while Engram showed the backup words ([WordsOnScreen]). It posts nothing after a
 * screenshot (D416 removed the "Screenshot kept" offer).
 */
object ScreenshotWatcher {
    private const val JOB_ID = 4201

    fun permission(): String =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE

    fun hasAccess(context: Context) = ContextCompat.checkSelfPermission(context, permission()) == PackageManager.PERMISSION_GRANTED

    /**
     * Starts watching from now on (older screenshots are only brought in when the person says so, [PastScreenshots]). Returns false
     * (and stays off) when Android refuses the job.
     */
    fun enable(context: Context): Boolean {
        val prefs = context.engram.prefs
        val now = System.currentTimeMillis() / 1000
        prefs.lastScreenshotAdded = now
        prefs.lastScreenshotId = -1
        prefs.screenshotsFrom = now // the screenshots from before this moment are the past ones ([PastScreenshots], D417)
        prefs.setSourceOn(CaptureSource.SCREENSHOT.wire, true)
        if (schedule(context, force = true)) return true
        prefs.setSourceOn(CaptureSource.SCREENSHOT.wire, false)
        return false
    }

    fun disable(context: Context) {
        val prefs = context.engram.prefs
        prefs.setSourceOn(CaptureSource.SCREENSHOT.wire, false)
        // a loss or a restart seen while it was on says nothing once it is off, and switching it on again (a restore, applySources)
        // must not count as a job the phone dropped
        prefs.screenshotJobLostAt = 0L
        prefs.screenshotJobBoot = -1
        prefs.bootSeen = -1
        context.getSystemService(JobScheduler::class.java).cancel(JOB_ID)
    }

    /**
     * (Re)arms the job. A content-trigger job fires once, so the service calls this again after every run. A job that is already
     * waiting is left alone (replacing it would drop the changes it has seen). It cannot be "persisted"; the boot receiver re-arms it
     * ([afterBoot]). A job that should be waiting and is not, in the same boot, was dropped by the phone (a force stop, a cleaner): that
     * time is noted for the health report (D122) before the job is armed again.
     */
    fun schedule(context: Context, force: Boolean = false, afterBoot: Boolean = false): Boolean = try {
        val prefs = context.engram.prefs
        if (!prefs.sourceOn(CaptureSource.SCREENSHOT.wire, false) || !hasAccess(context)) false
        else {
            val js = context.getSystemService(JobScheduler::class.java)
            val boot = bootCount(context)
            // the boot marks are settled first: at a restart the app's start arms the job before the boot receiver runs, and the
            // receiver must still note that it ran even though it finds the job waiting
            val plan = JobMarks.plan(force, afterBoot, js.getPendingJob(JOB_ID) != null, boot, prefs.bootSeen, prefs.screenshotJobBoot)
            if (plan.bootSeen != prefs.bootSeen) prefs.bootSeen = plan.bootSeen
            if (!plan.arm) true
            else {
                if (plan.lost) prefs.screenshotJobLostAt = System.currentTimeMillis()
                val info = JobInfo.Builder(JOB_ID, ComponentName(context, ScreenshotJobService::class.java))
                    .addTriggerContentUri(JobInfo.TriggerContentUri(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS))
                    .setTriggerContentUpdateDelay(1500)
                    .setTriggerContentMaxDelay(8000)
                    .build()
                (js.schedule(info) == JobScheduler.RESULT_SUCCESS).also { ok -> if (ok && boot != null) prefs.screenshotJobBoot = boot }
            }
        }
    } catch (_: Exception) { false }

    /**
     * When the phone restarted without starting Engram for it (the boot broadcast never came: the phone probably blocks auto-launch),
     * or null. Asked for only a while after the restart, as the broadcast can come late.
     */
    fun bootMissedSince(context: Context): Long? {
        val prefs = context.engram.prefs
        if (!prefs.sourceOn(CaptureSource.SCREENSHOT.wire, false)) return null
        val up = android.os.SystemClock.elapsedRealtime()
        return if (JobMarks.bootMissed(prefs.bootSeen, bootCount(context), up)) System.currentTimeMillis() - up else null
    }

    /** "I changed these" on "Keep Engram running", or battery saving turned off: the signs seen so far are settled. */
    fun settled(context: Context) {
        val prefs = context.engram.prefs
        prefs.screenshotJobLostAt = 0L
        bootCount(context)?.let { if (prefs.bootSeen != -1) prefs.bootSeen = it }
    }

    /** Whether Android holds the job now (for the health report). */
    fun pending(context: Context): Boolean =
        runCatching { context.getSystemService(JobScheduler::class.java).getPendingJob(JOB_ID) != null }.getOrDefault(false)

    /** How many times the phone has started; null when Android does not say. A job is never kept across a restart. */
    private fun bootCount(context: Context): Int? =
        runCatching { android.provider.Settings.Global.getInt(context.contentResolver, android.provider.Settings.Global.BOOT_COUNT) }.getOrNull()

    /**
     * When the oldest screenshot that is newer than the last one looked at was added (ms), or null when none waits. Reads one row of the
     * media database (date only); needs the photo access the source has while it is on. For the health report: a screenshot waiting
     * long after it was taken means the job did not run.
     */
    fun oldestWaiting(context: Context): Long? = runCatching {
        if (!hasAccess(context)) return null
        val since = context.engram.prefs.lastScreenshotAdded
        val q = query(">", since).apply {
            putString(android.content.ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${MediaStore.Images.Media.DATE_ADDED} ASC")
            putInt(android.content.ContentResolver.QUERY_ARG_LIMIT, WAITING_LOOK)
        }
        context.contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, folderColumns + MediaStore.Images.Media.DATE_ADDED, q, null)?.use { c ->
            while (c.moveToNext()) if (isScreenshot(c)) return@use c.getLong(FOLDER_COLUMNS) * 1000
            null
        }
    }.getOrNull()

    /** How many rows whose folder looks like it may be a screenshot folder [oldestWaiting] reads at most before it gives up. */
    private const val WAITING_LOOK = 50

    /**
     * The media rows added at or after [since] (seconds; [op] is ">=" or ">"), and up to [until] when given (past screenshots, D417),
     * whose folder contains [ScreenshotFolders.HINT]: a broad question the media database can answer, narrowed to real screenshot
     * folders by [isScreenshot] on each row (D416).
     */
    internal fun query(op: String, since: Long, until: Long? = null): android.os.Bundle {
        val hint = "%${ScreenshotFolders.HINT}%"
        @Suppress("DEPRECATION")
        val path = if (Build.VERSION.SDK_INT >= 29) MediaStore.Images.Media.RELATIVE_PATH else MediaStore.Images.Media.DATA
        val end = if (until != null) " AND ${MediaStore.Images.Media.DATE_ADDED} <= ?" else ""
        val where = "${MediaStore.Images.Media.DATE_ADDED} $op ?$end AND ($path LIKE ? OR ${MediaStore.Images.Media.BUCKET_DISPLAY_NAME} LIKE ?)"
        val args = listOfNotNull(since.toString(), until?.toString(), hint, hint).toTypedArray()
        return android.os.Bundle().apply {
            putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, where)
            putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
        }
    }

    /** The columns that say a row's folder, first in every query here: RELATIVE_PATH (or DATA before Android 10) and the folder's name. */
    @Suppress("DEPRECATION")
    internal val folderColumns: Array<String> =
        arrayOf(if (Build.VERSION.SDK_INT >= 29) MediaStore.Images.Media.RELATIVE_PATH else MediaStore.Images.Media.DATA, MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
    internal const val FOLDER_COLUMNS = 2

    /**
     * What [keep] reads of a row, after [folderColumns]: its id, when it was added, its type and its file name (the name only says which
     * app it was taken in, where the phone writes that, D426).
     */
    internal val keepColumns: Array<String> =
        folderColumns + arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_ADDED, MediaStore.Images.Media.MIME_TYPE, MediaStore.Images.Media.DISPLAY_NAME)

    internal fun isScreenshot(c: android.database.Cursor): Boolean {
        val path = c.getString(0)
        val bucket = c.getString(1)
        return if (Build.VERSION.SDK_INT >= 29) ScreenshotFolders.matches(relativePath = path, bucket = bucket)
        else ScreenshotFolders.matches(relativePath = null, bucket = bucket, dataPath = path)
    }

    /** Reads new screenshots and seals them into the inbox. Returns how many were taken. */
    fun scan(context: Context): Int {
        if (!context.engram.prefs.sourceOn(CaptureSource.SCREENSHOT.wire, false) || !hasAccess(context)) return 0
        val prefs = context.engram.prefs
        val since = prefs.lastScreenshotAdded
        val projection = keepColumns
        val q = query(">=", since).apply {
            putString(android.content.ContentResolver.QUERY_ARG_SQL_SORT_ORDER, "${MediaStore.Images.Media.DATE_ADDED} ASC, ${MediaStore.Images.Media._ID} ASC")
        }
        var taken = 0
        var newest = since
        var newestId = prefs.lastScreenshotId
        context.contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, projection, q, null)?.use { c ->
            while (c.moveToNext()) {
                if (!isScreenshot(c)) continue // a folder whose name only contains "screen" (a screen recorder's): not a screenshot
                val id = c.getLong(FOLDER_COLUMNS)
                val added = c.getLong(FOLDER_COLUMNS + 1)
                // the same second can hold several shots: skip only those already taken
                if (added == since && id <= prefs.lastScreenshotId) continue
                when (val o = keep(context, id, added, c.getString(FOLDER_COLUMNS + 2), c.getString(FOLDER_COLUMNS + 3))) {
                    is Capturer.Outcome.Failed -> break // try again at the next change: the watermark stays before this one
                    Capturer.Outcome.Saved -> taken++
                    else -> Unit // skipped for good, or already kept
                }
                if (added > newest || (added == newest && id > newestId)) { newest = added; newestId = id }
            }
        }
        // the source may have been switched off (and on again, which sets a new "from now on" mark) while this scan was running
        if (prefs.sourceOn(CaptureSource.SCREENSHOT.wire, false)) {
            prefs.lastScreenshotAdded = newest
            prefs.lastScreenshotId = newestId
        }
        return taken
    }

    /**
     * Reads the screenshot [id] (added at [added], seconds; [fileName] its file's name) and seals it into the inbox, with its small preview. Null when it is skipped
     * for good: taken while the backup words were on screen or just after (never filed into the memory, D100), or unreadable or too large
     * (a retry would not help). Also used for the past screenshots the person brings in ([PastScreenshots]).
     */
    internal fun keep(context: Context, id: Long, added: Long, mime: String?, fileName: String? = null): Capturer.Outcome? {
        if (WordsOnScreen.covers(context.engram.prefs, added)) return null
        val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
        val bytes = try { context.contentResolver.openInputStream(uri)?.use { readLimited(it, 16 * 1024 * 1024) } } catch (_: Exception) { null }
        if (bytes == null || bytes.isEmpty()) return null
        // its small preview is made now, from the bytes already read (D192): when the full image goes later, this stays
        val preview = ThumbnailMaker.makeOrNull(bytes)?.let { NewAttachment(ShotFiles.THUMB, it.mime, it.bytes) }
        // under a name of its own, so a note written for it can join it (D320); random, it says nothing
        return Capturer.submit(context, captureOf(added, mime, bytes, preview, newKey(), fileName))
    }

    /** What [keep] seals for a screenshot added at [added] (seconds), its picture [bytes] and its [preview], under the name [key]. */
    internal fun captureOf(added: Long, mime: String?, bytes: ByteArray, preview: NewAttachment?, key: String, fileName: String?): NewCapture = NewCapture(
        CaptureSource.SCREENSHOT, ItemKind.SCREENSHOT, text = "", createdAt = added * 1000,
        attachments = listOfNotNull(NewAttachment(ShotFiles.IMAGE, mime ?: "image/png", bytes), preview), actor = "screenshot",
        sourceKey = key,
        // the app it was taken in, when its file name says (D426); the address it shows is read with its text
        origin = OriginRules.appFromScreenshotName(fileName)?.let { NewOrigin(app = it) },
    )

    /** A screenshot's key: "shot:" and a new id (the time and 80 random bits), never derived from the picture or its file. */
    internal fun newKey(): String = "shot:" + io.github.namanwtf.engram.core.Ids.new(System.currentTimeMillis())
}

class ScreenshotJobService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        applicationContext.engram.prefs.screenshotJobRanAt = System.currentTimeMillis() // a time only, for the health report
        // re-arm first, so a screenshot taken while this one is being read still wakes the next run
        ScreenshotWatcher.schedule(applicationContext, force = true)
        Thread {
            try { ScreenshotWatcher.scan(applicationContext) } catch (_: Throwable) { /* the next change retries from the saved position */ }
            jobFinished(params, false)
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = false
}

/** Re-arms the screenshot watcher after a restart (a content-trigger job is not kept by Android across a reboot). */
/**
 * The screenshot job's boot marks as plain rules (tested on the JVM). [plan]: whether [ScreenshotWatcher.schedule] arms the job, the
 * boot count Engram now knows it was started for, and whether a missing job counts as dropped by the phone. [bootMissed]: the phone
 * restarted [BOOT_GRACE_MS] or more ago and the boot receiver has not run for it.
 */
internal object JobMarks {
    const val BOOT_GRACE_MS = 10 * 60_000L

    data class Plan(val arm: Boolean, val bootSeen: Int, val lost: Boolean)

    fun plan(force: Boolean, afterBoot: Boolean, pending: Boolean, boot: Int?, bootSeen: Int, jobBoot: Int): Plan {
        val seen = if (boot != null && (afterBoot || bootSeen == -1)) boot else bootSeen
        if (!force && pending) return Plan(arm = false, bootSeen = seen, lost = false)
        // missing in the boot it was armed in: dropped by the phone (a force stop, a cleaner), not by a restart
        return Plan(arm = true, bootSeen = seen, lost = !force && !afterBoot && boot != null && boot == jobBoot)
    }

    fun bootMissed(bootSeen: Int, boot: Int?, uptimeMs: Long): Boolean =
        bootSeen != -1 && boot != null && boot != bootSeen && uptimeMs >= BOOT_GRACE_MS
}

class BootReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: android.content.Intent) {
        if (intent.action != android.content.Intent.ACTION_BOOT_COMPLETED) return
        ScreenshotWatcher.schedule(context, afterBoot = true)
        runCatching { PlacesSource.arm(context) } // location requests do not survive a restart (D141)
    }
}
