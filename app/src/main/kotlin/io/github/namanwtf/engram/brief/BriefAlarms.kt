package io.github.namanwtf.engram.brief

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import io.github.namanwtf.engram.core.brief.BriefKind
import io.github.namanwtf.engram.core.brief.BriefSchedule
import io.github.namanwtf.engram.core.brief.BriefSettings
import io.github.namanwtf.engram.extras.Extras
import java.io.File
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

    /**
     * Arms the next alarm of each brief that is on. Nothing is armed (and an alarm already set is cancelled) when there is no memory
     * (never made, or deleted), when the extra "Morning brief and night review" is off (D300), or when Android does not let Engram
     * post: an alarm then could only wake the phone for nothing. The app arms again each time it comes to the front, so a permission
     * granted meanwhile starts the briefs.
     */
    fun arm(context: Context, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        if (!memoryExists(context) || !Extras.briefsOn(context) || !BriefNotifier.allowed(context)) { cancel(context); return }
        val prefs = BriefPrefs(context)
        val settings = prefs.settings
        skipPassed(prefs, settings, now, zone)
        for (kind in BriefKind.entries) {
            val slot = BriefSchedule.next(kind, settings, now, zone, prefs.lastHandled(kind))
            if (slot == null) { cancel(context, kind); continue }
            runCatching { am.setWindow(AlarmManager.RTC_WAKEUP, BriefSchedule.triggerAt(slot, now), BriefSchedule.WINDOW_MS, pending(context, kind)) }
        }
    }

    /**
     * The first arming with nothing handled (a new memory, the settings cleared) is noted; a slot whose time had already passed by then
     * counts as handled, so nothing is posted late on the first day. One that came due after it still fires.
     */
    fun skipPassed(prefs: BriefPrefs, settings: BriefSettings, now: Long, zone: ZoneId) {
        for (kind in BriefKind.entries) {
            if (prefs.lastHandled(kind) != null) continue
            val first = prefs.firstArmedAt(kind) ?: now.also { prefs.firstArmed(kind, it) }
            BriefSchedule.passedAtFirstArm(kind, settings, now, zone, null, first)?.let { prefs.handled(kind, it) }
        }
    }

    /**
     * Whether a memory exists on this phone: the file the memory writes last when it is made and deletes first when it is deleted. Only
     * the file's presence is read; nothing of the memory is opened.
     */
    fun memoryExists(context: Context): Boolean = File(context.filesDir, MEMORY_MARK).exists()

    private const val MEMORY_MARK = "vault/vault.ok"

    fun cancel(context: Context) {
        for (kind in BriefKind.entries) cancel(context, kind)
    }

    /** The alarm goes, and its pending intent with it, so [isArmed] tells the truth. */
    private fun cancel(context: Context, kind: BriefKind) {
        val pi = pending(context, kind, PendingIntent.FLAG_NO_CREATE) ?: return
        context.getSystemService(AlarmManager::class.java)?.cancel(pi)
        pi.cancel()
    }

    /** Whether [kind] has an alarm armed (its pending intent exists): for the tests. */
    fun isArmed(context: Context, kind: BriefKind): Boolean = pending(context, kind, PendingIntent.FLAG_NO_CREATE) != null

    private fun pending(context: Context, kind: BriefKind): PendingIntent = pending(context, kind, PendingIntent.FLAG_UPDATE_CURRENT)!!

    private fun pending(context: Context, kind: BriefKind, flag: Int): PendingIntent? {
        val i = Intent(context, BriefReceiver::class.java).setAction(ACTION_DUE).putExtra(EXTRA_KIND, kind.wire)
        val code = if (kind == BriefKind.MORNING) REQUEST_MORNING else REQUEST_NIGHT
        return PendingIntent.getBroadcast(context, code, i, PendingIntent.FLAG_IMMUTABLE or flag)
    }
}
