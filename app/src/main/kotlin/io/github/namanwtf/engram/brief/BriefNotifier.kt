package io.github.namanwtf.engram.brief

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import io.github.namanwtf.engram.MainActivity
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.brief.BriefKind
import io.github.namanwtf.engram.core.brief.BriefPoster
import io.github.namanwtf.engram.core.brief.DigestCounts
import io.github.namanwtf.engram.core.brief.Notice
import io.github.namanwtf.engram.remind.Reminders
import io.github.namanwtf.engram.shots.OldScreenshots
import java.time.LocalDate
import java.time.LocalTime

/**
 * Posts a brief (D162): private on the lock screen, where only its public version shows ("Your morning brief is ready"); its own
 * channel at default importance (no sound of its own beyond the channel's); a tap opens Engram, which shows the brief once unlocked.
 */
class BriefNotifier(private val context: Context) : BriefPoster {
    override fun post(notice: Notice): Boolean {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        ensureChannel(context)
        if (!allowed(context)) return false
        return try { nm.notify(notificationId(notice.kind), build(context, notice)); true } catch (_: SecurityException) { false }
    }

    companion object {
        const val CHANNEL = "briefs"
        const val EXTRA_BRIEF = "io.github.namanwtf.engram.extra.BRIEF"
        const val EXTRA_BRIEF_DATE = "io.github.namanwtf.engram.extra.BRIEF_DATE"

        /** Before this hour a brief arrives silently: a night review late after midnight, or a morning set very early, wakes nobody. */
        const val QUIET_UNTIL_HOUR = 6

        /** A brief posted now arrives without sound or vibration. */
        fun quiet(now: LocalTime): Boolean = now.hour < QUIET_UNTIL_HOUR

        /** Notification ids: one of each at most, a new one takes the old one's place. */
        fun notificationId(kind: BriefKind) = if (kind == BriefKind.MORNING) BriefAlarms.REQUEST_MORNING else BriefAlarms.REQUEST_NIGHT

        fun ensureChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.brief_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = context.getString(R.string.brief_channel_about)
                // Asked for, but Android keeps this for the system and the person; the notification's own visibility is what counts.
                lockscreenVisibility = android.app.Notification.VISIBILITY_PRIVATE
            })
        }

        /** Android lets Engram post, and the person did not block the briefs' own channel. */
        fun allowed(context: Context): Boolean {
            if (!Reminders.canNotify(context)) return false
            val ch = context.getSystemService(NotificationManager::class.java)?.getNotificationChannel(CHANNEL) ?: return true
            return ch.importance != NotificationManager.IMPORTANCE_NONE
        }

        /** The notification, with its public version naming nothing. Visible for the instrumented test. */
        /** What a tap opens: Engram, with the brief's kind and date only; the brief of that date is composed once the memory is open. */
        fun openIntent(context: Context, notice: Notice): Intent = Intent(context, MainActivity::class.java)
            .putExtra(EXTRA_BRIEF, notice.kind.wire).putExtra(EXTRA_BRIEF_DATE, notice.date.toString())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

        /** The brief a tapped notification asks for, or null when the intent is not one (an unknown kind is not one either). */
        fun opened(intent: Intent?): Pair<BriefKind, LocalDate?>? {
            val kind = BriefKind.parse(intent?.getStringExtra(EXTRA_BRIEF) ?: return null) ?: return null
            return kind to intent.getStringExtra(EXTRA_BRIEF_DATE)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        }

        fun build(context: Context, notice: Notice, now: LocalTime = LocalTime.now()): android.app.Notification {
            val tap = PendingIntent.getActivity(context, notificationId(notice.kind), openIntent(context, notice), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val public = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_reminder)
                .setContentTitle(notice.publicTitle)
                .setContentText(notice.publicText)
                .build()
            val style = NotificationCompat.InboxStyle().setBigContentTitle(notice.title)
            notice.lines.forEach { style.addLine(it) }
            val b = NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_reminder)
                .setContentTitle(notice.title)
                .setContentText(notice.text)
                .setStyle(style)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(public)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setContentIntent(tap)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setSilent(quiet(now))
            // the night: old screenshots can go, so "Review" opens part 8's review straight away (it only opens a page; removing asks there)
            if (notice.kind == BriefKind.NIGHT && (notice.counts[DigestCounts.OLD_SCREENSHOTS] ?: 0) > 0) {
                val review = PendingIntent.getActivity(
                    context, BriefAlarms.REQUEST_OLD_SHOTS, OldScreenshots.intent(context), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                b.addAction(0, context.getString(R.string.brief_action_old_screenshots), review)
            }
            return b.build()
        }
    }
}
