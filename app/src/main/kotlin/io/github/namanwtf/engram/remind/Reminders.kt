package io.github.namanwtf.engram.remind

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import io.github.namanwtf.engram.MainActivity
import io.github.namanwtf.engram.R

/**
 * "Remind me" (D104): an inexact alarm (AlarmManager.set, never an exact alarm, no wake lock of Engram's own) for a time the person
 * picked, and one plain notification when it is due, only because the person asked. Besides it Engram posts only the morning brief
 * and the night review (D160, [io.github.namanwtf.engram.brief.Briefs]). Its text names nothing from the memory: tapping it opens
 * Engram, which shows the item once it is unlocked.
 */
object Reminders {
    const val CHANNEL = "reminders"
    const val EXTRA_ITEM = "io.github.namanwtf.engram.extra.REMINDER_ITEM"
    private const val ACTION_DUE = "io.github.namanwtf.engram.action.REMINDER_DUE"

    fun book(context: Context) = ReminderBook(PrefsStore(context.getSharedPreferences("engram_reminders", Context.MODE_PRIVATE)))

    /**
     * Sets a reminder. Every other reminder in the book is armed again too: a force stop drops all of an app's alarms, and this, with
     * the boot receiver, is when they come back (Engram does not re-arm on every start of its process).
     */
    fun set(context: Context, itemId: String, at: Long) {
        book(context).set(itemId, at)
        rearm(context)
    }

    /** "Cancel the reminder", or the items were forgotten: their alarms go, and a reminder already on screen is taken away. */
    fun cancel(context: Context, itemIds: Collection<String>) {
        for (id in book(context).remove(itemIds)) disarm(context, id)
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        for (id in itemIds) runCatching { nm.cancel(id, NOTIFICATION_ID) }
    }

    /** At unlock: reminders (set or on screen) of items that no longer exist go, with their alarms; a forget made while locked is caught here. */
    fun retainOnly(context: Context, existing: Set<String>) {
        for (id in book(context).retainOnly(existing)) disarm(context, id)
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        runCatching { nm.activeNotifications.filter { it.id == NOTIFICATION_ID && it.tag != null && it.tag !in existing }.forEach { nm.cancel(it.tag, it.id) } }
    }

    /** The vault was deleted: every reminder goes, and so does any reminder on screen. */
    fun clearAll(context: Context) {
        val b = book(context)
        for (id in b.all().keys) disarm(context, id)
        b.clear()
        runCatching { context.getSystemService(NotificationManager::class.java)?.cancelAll() } // reminders and briefs: all Engram posts
    }

    /** Alarms do not survive a restart (and a force stop): set them again from the book. A time already past fires at once. */
    fun rearm(context: Context) {
        for ((id, at) in book(context).all()) arm(context, id, at)
    }

    /** Every reminder notification has this id; the item id is its tag, so one can be taken away when its item is forgotten. */
    private const val NOTIFICATION_ID = 1

    /** Android 13+ asks the person before an app may post notifications. */
    fun canNotify(context: Context): Boolean =
        (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()

    private fun arm(context: Context, itemId: String, at: Long) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        // set() is inexact (Android may move it a little to save battery); Engram never asks for exact alarms
        am.set(AlarmManager.RTC_WAKEUP, at, pending(context, itemId))
    }

    private fun disarm(context: Context, itemId: String) {
        context.getSystemService(AlarmManager::class.java)?.cancel(pending(context, itemId))
    }

    private fun pending(context: Context, itemId: String): PendingIntent {
        val i = Intent(context, ReminderReceiver::class.java).setAction(ACTION_DUE).setData(Uri.fromParts("engram-reminder", itemId, null))
        return PendingIntent.getBroadcast(context, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    internal fun isDue(intent: Intent): Boolean = intent.action == ACTION_DUE

    /** Posts the one notification. Plain words, no memory content, quiet (default importance, no sound of its own). */
    internal fun post(context: Context, itemId: String) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.remind_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = context.getString(R.string.remind_channel_about)
            })
        }
        if (!canNotify(context)) return
        val open = Intent(context, MainActivity::class.java).putExtra(EXTRA_ITEM, itemId).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val tap = PendingIntent.getActivity(context, itemId.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_reminder)
            .setContentTitle(context.getString(R.string.remind_notification_title))
            .setContentText(context.getString(R.string.remind_notification_body))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(tap)
            .setAutoCancel(true)
            .build()
        try { nm.notify(itemId, NOTIFICATION_ID, n) } catch (_: SecurityException) { }
    }

    private class PrefsStore(private val p: android.content.SharedPreferences) : ReminderBook.Store {
        override fun all(): Map<String, Long> = p.all.mapNotNull { (k, v) -> (v as? Long)?.let { k to it } }.toMap()
        override fun put(key: String, value: Long) { p.edit().putLong(key, value).apply() }
        override fun remove(keys: Collection<String>) { if (keys.isNotEmpty()) p.edit().apply { keys.forEach { remove(it) } }.apply() }
    }
}
