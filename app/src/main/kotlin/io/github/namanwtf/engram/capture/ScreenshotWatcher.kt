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
 * that live in a "Screenshots" folder and were added after the moment the user switched this source on.
 */
object ScreenshotWatcher {
    private const val JOB_ID = 4201

    fun permission(): String =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE

    fun hasAccess(context: Context) = ContextCompat.checkSelfPermission(context, permission()) == PackageManager.PERMISSION_GRANTED

    /** Starts watching from now on (older screenshots are not imported). */
    fun enable(context: Context) {
        val prefs = context.engram.prefs
        prefs.lastScreenshotAdded = System.currentTimeMillis() / 1000
        prefs.lastScreenshotId = -1
        prefs.setSourceOn(CaptureSource.SCREENSHOT.wire, true)
        schedule(context)
    }

    fun disable(context: Context) {
        context.engram.prefs.setSourceOn(CaptureSource.SCREENSHOT.wire, false)
        context.getSystemService(JobScheduler::class.java).cancel(JOB_ID)
    }

    /** (Re)arms the job. Content-trigger jobs fire once, so the service calls this again after every run. */
    fun schedule(context: Context) {
        if (!context.engram.prefs.sourceOn(CaptureSource.SCREENSHOT.wire, false) || !hasAccess(context)) return
        val info = JobInfo.Builder(JOB_ID, ComponentName(context, ScreenshotJobService::class.java))
            .addTriggerContentUri(JobInfo.TriggerContentUri(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS))
            .setTriggerContentUpdateDelay(1500)
            .setTriggerContentMaxDelay(8000)
            .setPersisted(true)
            .build()
        context.getSystemService(JobScheduler::class.java).schedule(info)
    }

    /** Reads new screenshots and seals them into the inbox. Returns how many were taken. */
    fun scan(context: Context): Int {
        if (!context.engram.prefs.sourceOn(CaptureSource.SCREENSHOT.wire, false) || !hasAccess(context)) return 0
        val prefs = context.engram.prefs
        val since = prefs.lastScreenshotAdded
        val projection = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.DATE_ADDED, MediaStore.Images.Media.MIME_TYPE, MediaStore.Images.Media.DISPLAY_NAME)
        val (where, args) = if (Build.VERSION.SDK_INT >= 29) {
            "${MediaStore.Images.Media.DATE_ADDED} >= ? AND ${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?" to arrayOf(since.toString(), "%Screenshot%")
        } else {
            @Suppress("DEPRECATION") "${MediaStore.Images.Media.DATE_ADDED} >= ? AND ${MediaStore.Images.Media.DATA} LIKE ?" to arrayOf(since.toString(), "%Screenshot%")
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
                val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                val bytes = try { context.contentResolver.openInputStream(uri)?.use { readLimited(it, 16 * 1024 * 1024) } } catch (_: Exception) { null }
                if (bytes != null && bytes.isNotEmpty()) {
                    val o = Capturer.submit(
                        context,
                        NewCapture(
                            CaptureSource.SCREENSHOT, ItemKind.SCREENSHOT, text = "", createdAt = added * 1000,
                            attachments = listOf(NewAttachment("image", c.getString(2) ?: "image/png", bytes)), actor = "screenshot",
                        ),
                    )
                    if (o == Capturer.Outcome.Saved) taken++
                }
                if (added > newest || (added == newest && id > newestId)) { newest = added; newestId = id }
            }
        }
        prefs.lastScreenshotAdded = newest
        prefs.lastScreenshotId = newestId
        return taken
    }
}

class ScreenshotJobService : JobService() {
    @Volatile private var worker: Thread? = null

    override fun onStartJob(params: JobParameters): Boolean {
        worker = Thread {
            try { ScreenshotWatcher.scan(applicationContext) } catch (_: Exception) { /* the next change retries from the saved position */ }
            ScreenshotWatcher.schedule(applicationContext)
            jobFinished(params, false)
        }.also { it.start() }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        ScreenshotWatcher.schedule(applicationContext)
        return false
    }
}
