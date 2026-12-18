package io.github.namanwtf.engram.capture

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import androidx.core.app.NotificationCompat
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.engram
import io.github.namanwtf.engram.remind.Reminders

/**
 * After a screenshot is kept (D320, D321): one quiet notification for 20 seconds, "Screenshot kept", with "Add a note" and "Add voice".
 * Each opens the capture pill ([QuickCaptureActivity]) for that screenshot: what is kept there joins the screenshot's item. Nothing of
 * the screenshot is in the notification (no picture, no text), and the lock screen shows only the public version, the same two words.
 * Posted from the screenshot job, right after the screenshot is sealed: no polling, no wake lock, no service of its own.
 */
object ShotFollowUp {
    const val CHANNEL = "after_screenshot"
    /** One notification: a newer screenshot replaces the offer for the one before. */
    const val NOTIFICATION_ID = 4202
    const val TIMEOUT_MS = 20_000L
    /** A screenshot found later than this (the job ran late, a scan after a restart) is kept without the offer. */
    const val FRESH_MS = 60_000L

    /** Whether the offer may show now: the screenshots source and the switch are on, and Android lets Engram post notifications. */
    fun allowed(context: Context): Boolean {
        val prefs = context.engram.prefs
        return prefs.sourceOn(CaptureSource.SCREENSHOT.wire, false) && prefs.shotFollowUp && canNotify(context)
    }

    /** Notifications allowed for Engram, and this channel not switched off by the person. */
    fun canNotify(context: Context): Boolean {
        if (!Reminders.canNotify(context)) return false
        val ch = context.getSystemService(NotificationManager::class.java)?.getNotificationChannel(CHANNEL) ?: return true
        return ch.importance != NotificationManager.IMPORTANCE_NONE
    }

    /**
     * Offers a note for the screenshot that was just sealed with [shotKey] ([mediaId]: its row in the media database, so the pill can
     * show it). Nothing when [allowed] says no or the screenshot is not fresh ([takenAt] in ms). Returns whether it was posted.
     */
    fun offer(context: Context, shotKey: String, mediaId: Long, takenAt: Long, now: Long = System.currentTimeMillis()): Boolean {
        if (now - takenAt > FRESH_MS || !allowed(context)) return false
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        ensureChannel(context, nm)
        val kept = context.getString(R.string.shot_note_kept)
        val note = action(context, QuickMode.NOTE, shotKey, mediaId, REQUEST_NOTE)
        val voice = action(context, QuickMode.RECORD, shotKey, mediaId, REQUEST_VOICE)
        // what the lock screen shows: the two words and nothing else, no actions
        val public = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_shot)
            .setContentTitle(kept)
            .build()
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_shot)
            .setContentTitle(kept)
            .setContentIntent(note)
            .addAction(0, context.getString(R.string.shot_note_add_note), note)
            .addAction(0, context.getString(R.string.shot_note_add_voice), voice)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setPriority(NotificationCompat.PRIORITY_HIGH) // peeks; the channel has no sound and no vibration
            .setTimeoutAfter(TIMEOUT_MS)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setShowWhen(false)
            .setLocalOnly(true) // never on a watch
            .build()
        return runCatching { nm.notify(NOTIFICATION_ID, n); true }.getOrDefault(false)
    }

    /** The offer goes when the pill opens for it, or when the switch or the source goes off. */
    fun cancel(context: Context) {
        runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID) }
    }

    /** High importance so it peeks over the screen, with no sound, no vibration, no badge, and private on the lock screen. */
    fun ensureChannel(context: Context, nm: NotificationManager = context.getSystemService(NotificationManager::class.java)) {
        nm.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.shot_note_channel), NotificationManager.IMPORTANCE_HIGH).apply {
            description = context.getString(R.string.shot_note_channel_about)
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
            setShowBadge(false)
            // Asked for, but Android keeps this for the system and the person; the notification's own visibility is what counts.
            lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
        })
    }

    /** An explicit, immutable intent to Engram's own pill (not exported), for this screenshot. */
    private fun action(context: Context, mode: QuickMode, shotKey: String, mediaId: Long, request: Int): PendingIntent =
        PendingIntent.getActivity(
            context, request, QuickCaptureActivity.forScreenshot(context, mode, shotKey, mediaId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private const val REQUEST_NOTE = 42021
    private const val REQUEST_VOICE = 42022
}
