package io.github.namanwtf.engram.nudge

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import io.github.namanwtf.engram.MainActivity
import io.github.namanwtf.engram.R

/**
 * Posts Engram's own reminders as local notifications. Nothing here leaves the phone — Engram has no network at all.
 *
 * Privacy (spec/cosmos-link-v1-memory.md section 6.1): the channel and every notification are `VISIBILITY_PRIVATE`, so on a locked
 * screen Android shows only the public version — the fixed line "A reminder from Engram", with no name, title or draft. The person's own
 * words appear only once the phone is unlocked. The action buttons a later part adds will be built with
 * `setAuthenticationRequired(true)` on API 31 and later, so acting on a reminder needs the phone unlocked.
 */
object NudgeNotifications {
    const val CHANNEL = "nudges"
    /** The tapped reminder's id, carried on the open intent so the app opens that reminder (D469). Only an id — no memory text. */
    const val EXTRA_NUDGE = "io.github.namanwtf.engram.nudge.OPEN"
    private const val LOCKED_TEXT = "A reminder from Engram"

    /** Creates the reminders channel if it is not there yet. Cheap and safe to repeat. */
    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Reminders", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Engram's reminders about what is coming up."
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            },
        )
    }

    /**
     * Posts one reminder. [title] is the person's own text (the event's title), shown only once the phone is unlocked; [whenMs] is when
     * the thing happens. [nudgeId] gives both the stable notification id and the key tapping it carries, so a later run replaces rather
     * than duplicates it.
     */
    fun post(context: Context, nudgeId: String, title: String, whenMs: Long) {
        // No notification permission yet (API 33+ before the person says yes), so there is nothing to show: asked for only when the
        // first nudge is ready. Below API 33 the permission is granted on install, so this passes.
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        ensureChannel(context)
        val open = PendingIntent.getActivity(
            context,
            notifId(nudgeId),
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(EXTRA_NUDGE, nudgeId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val publicVersion = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_nudge)
            .setContentTitle(LOCKED_TEXT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_nudge)
            .setContentTitle(title)
            .setWhen(whenMs)
            .setShowWhen(true)
            .setAutoCancel(true)
            .setContentIntent(open)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(notifId(nudgeId), notification) }
    }

    /** Takes a reminder down (used when it is answered or superseded). */
    fun cancel(context: Context, nudgeId: String) {
        runCatching { NotificationManagerCompat.from(context).cancel(notifId(nudgeId)) }
    }

    private fun notifId(nudgeId: String) = nudgeId.hashCode()
}
