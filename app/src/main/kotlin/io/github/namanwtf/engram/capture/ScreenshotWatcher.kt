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
import io.github.namanwtf.engram.engram

/**
 * Notices new screenshots without polling: a JobScheduler job that Android wakes when the media database changes. It reads only images
 * that live in a "Screenshots" folder and were added after the moment the user switched this source on, and never one taken while
 * Engram showed the backup words ([WordsOnScreen]).
 */
object ScreenshotWatcher {
    private const val JOB_ID = 4201

    fun permission(): String =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE

    fun hasAccess(context: Context) = ContextCompat.checkSelfPermission(context, permission()) == PackageManager.PERMISSION_GRANTED

    /** Starts watching from now on (older screenshots are not imported). Returns false (and stays off) when Android refuses the job. */
    fun enable(context: Context): Boolean {
        val prefs = context.engram.prefs
        prefs.lastScreenshotAdded = System.currentTimeMillis() / 1000
        prefs.lastScreenshotId = -1
        prefs.setSourceOn(CaptureSource.SCREENSHOT.wire, true)
        if (schedule(context, force = true)) return true
        prefs.setSourceOn(CaptureSource.SCREENSHOT.wire, false)
        return false
    }

    fun disable(context: Context) {
        context.engram.prefs.setSourceOn(CaptureSource.SCREENSHOT.wire, false)
        context.getSystemService(JobScheduler::class.java).cancel(JOB_ID)
    }

    /**
     * (Re)arms the job. A content-trigger job fires once, so the service calls this again after every run. A job that is already
     * waiting is left alone (replacing it would drop the changes it has seen). It cannot be "persisted"; the boot receiver re-arms it.
     */
    fun schedule(context: Context, force: Boolean = false): Boolean = try {
        if (!context.engram.prefs.sourceOn(CaptureSource.SCREENSHOT.wire, false) || !hasAccess(context)) false
        else {
            val js = context.getSystemService(JobScheduler::class.java)
            if (!force && js.getPendingJob(JOB_ID) != null) true
            else {
                val info = JobInfo.Builder(JOB_ID, ComponentName(context, ScreenshotJobService::class.java))
                    .addTriggerContentUri(JobInfo.TriggerContentUri(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS))
                    .setTriggerContentUpdateDelay(1500)
                    .setTriggerContentMaxDelay(8000)
                    .build()
                js.schedule(info) == JobScheduler.RESULT_SUCCESS
            }
        }
    } catch (_: Exception) { false }

    /** Reads new screenshots and seals them into the inbox. Returns how many were taken. */
    fun scan(context: Context): Int {
        if (!context.engram.prefs.sourceOn(CaptureSource.SCREENSHOT.wire, false) || !hasAccess(context)) return 0
        val prefs = context.engram.prefs
        val since = prefs.lastScreenshotAdded
        val projection = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_ADDED, MediaStore.Images.Media.MIME_TYPE, MediaStore.Images.Media.DISPLAY_NAME)
        val (where, args) = if (Build.VERSION.SDK_INT >= 29) {
            "${MediaStore.Images.Media.DATE_ADDED} >= ? AND ${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?" to arrayOf(since.toString(), "%/Screenshots/")
        } else {
            @Suppress("DEPRECATION") "${MediaStore.Images.Media.DATE_ADDED} >= ? AND ${MediaStore.Images.Media.DATA} LIKE ?" to arrayOf(since.toString(), "%/Screenshots/%")
        }
        var taken = 0
        var newest = since
        var newestId = prefs.lastScreenshotId
        context.contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, projection, where, args, "${MediaStore.Images.Media.DATE_ADDED} ASC")?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val added = c.getLong(1)
                // the same second can hold several shots: skip only those already taken
                if (added == since && id <= prefs.lastScreenshotId) continue
                // taken while the backup words were on screen (or just after): never filed into the memory, skipped for good (D100)
                if (WordsOnScreen.covers(prefs, added)) {
                    if (added > newest || (added == newest && id > newestId)) { newest = added; newestId = id }
                    continue
                }
                val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                val bytes = try { context.contentResolver.openInputStream(uri)?.use { readLimited(it, 16 * 1024 * 1024) } } catch (_: Exception) { null }
                if (bytes == null || bytes.isEmpty()) { // unreadable or too large: skip it for good, a retry would not help
                    if (added > newest || (added == newest && id > newestId)) { newest = added; newestId = id }
                    continue
                }
                run {
                    val o = Capturer.submit(
                        context,
                        NewCapture(
                            CaptureSource.SCREENSHOT, ItemKind.SCREENSHOT, text = "", createdAt = added * 1000,
                            attachments = listOf(NewAttachment("image", c.getString(2) ?: "image/png", bytes)), actor = "screenshot",
                        ),
                    )
                    if (o is Capturer.Outcome.Failed) break // try again at the next change: the watermark stays before this one
                    if (o == Capturer.Outcome.Saved) taken++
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
}

class ScreenshotJobService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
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
class BootReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(context: Context, intent: android.content.Intent) {
        if (intent.action != android.content.Intent.ACTION_BOOT_COMPLETED) return
        ScreenshotWatcher.schedule(context)
        runCatching { io.github.namanwtf.engram.remind.Reminders.rearm(context) } // alarms do not survive a restart
    }
}
