package io.github.namanwtf.engram.brief

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import io.github.namanwtf.engram.core.brief.BriefKind
import io.github.namanwtf.engram.core.brief.BriefSchedule
import java.time.ZoneId

/**
 * The two alarms (D160): AlarmManager.setWindow, a 15-minute window, never an exact alarm and no permission for one; Android wakes
 * the phone for it and Engram holds no wake lock. Armed again at every lock, after a restart, a change of time or time zone, an
 * update of Engram, and a change of the settings. One of each at most: each kind has one request code (4225, 4226).
 */
object BriefAlarms {
    /** The alarms' request codes and the notifications' ids (the program's block for part 5: 4225 to 4229). */
    const val REQUEST_MORNING = 4225
    const val REQUEST_NIGHT = 4226
    /** The night notification's "Review" (old screenshots, part 8): a pending intent's request code, not an alarm. */
    const val REQUEST_OLD_SHOTS = 4227
    const val ACTION_DUE = "io.github.namanwtf.engram.action.BRIEF_DUE"
    const val EXTRA_KIND = "io.github.namanwtf.engram.extra.BRIEF_KIND"

    fun arm(context: Context, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val prefs = BriefPrefs(context)
        val settings = prefs.settings
        for (kind in BriefKind.entries) {
            val slot = BriefSchedule.next(kind, settings, now, zone, prefs.lastPosted(kind))
            if (slot == null) { am.cancel(pending(context, kind)); continue }
            runCatching { am.setWindow(AlarmManager.RTC_WAKEUP, BriefSchedule.triggerAt(slot, now), BriefSchedule.WINDOW_MS, pending(context, kind)) }
        }
    }

    fun cancel(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        for (kind in BriefKind.entries) am.cancel(pending(context, kind))
    }

    private fun pending(context: Context, kind: BriefKind): PendingIntent {
        val i = Intent(context, BriefReceiver::class.java).setAction(ACTION_DUE).putExtra(EXTRA_KIND, kind.wire)
        val code = if (kind == BriefKind.MORNING) REQUEST_MORNING else REQUEST_NIGHT
        return PendingIntent.getBroadcast(context, code, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
}
