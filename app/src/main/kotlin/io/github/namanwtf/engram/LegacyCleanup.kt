package io.github.namanwtf.engram

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import java.io.File
import java.security.KeyStore

/**
 * What an older version left outside the memory for the morning brief, the night review (D160 to D169) and "Remind me" (D104), all
 * removed by D420. Run once at the first start of this version ([run]) and again whenever the vault is deleted ([wipe]):
 *
 * - the briefs' sealed digest (`files/brief/digest.sealed`, D161, and a `.tmp` a cut-short write left) and its own Keystore key: what the briefs knew of the memory, kept
 *   outside the vault so an alarm could read it while locked. It is the one piece of personal data this removes, so it goes first;
 * - the alarms the two kinds left armed (the briefs' two, one per reminder), cancelled by their own pending intents;
 * - the two notification channels, which takes any brief or reminder still on screen away with them;
 * - the briefs' and the reminders' plain preferences (times, switches, dates, item ids).
 *
 * Built on Android's own classes only (no code of the removed features), so it keeps working when their engines go too. Every step
 * stands alone: something already gone, or a step that fails, never stops the others and never throws.
 */
object LegacyCleanup {
    /** The briefs' digest file under the app's files folder, and the alias of the Keystore key it was sealed with (D161). */
    internal const val DIGEST_PATH = "brief/digest.sealed"
    /** What a write of the digest cut short by a crash could leave beside it (unreadable once the key is gone, removed all the same). */
    internal const val DIGEST_TMP_PATH = "brief/digest.sealed.tmp"
    internal const val DIGEST_KEY_ALIAS = "engram.brief.v1"

    /** The two notification channels the removed features posted on. */
    internal val CHANNELS = listOf("briefs", "reminders")

    /** Their plain preferences files. */
    internal val PREFS_FILES = listOf("engram_briefs", "engram_reminders")

    // how the removed features made their alarms' pending intents: the same component, action, data and request code find them again
    private const val REMINDER_RECEIVER = "io.github.namanwtf.engram.remind.ReminderReceiver"
    private const val REMINDER_ACTION = "io.github.namanwtf.engram.action.REMINDER_DUE"
    private const val REMINDER_SCHEME = "engram-reminder"
    private const val REMINDER_PREFIX = "r:"
    private const val BRIEF_RECEIVER = "io.github.namanwtf.engram.brief.BriefReceiver"
    private const val BRIEF_ACTION = "io.github.namanwtf.engram.action.BRIEF_DUE"
    private val BRIEF_REQUESTS = listOf(4225, 4226)

    /** Once per install: [wipe], then the mark that it was done. A crash part-way leaves no mark, so the next start finishes it. */
    fun run(context: Context, prefs: AppPrefs = AppPrefs(context)) {
        if (prefs.legacyCleaned) return
        wipe(context)
        prefs.legacyCleaned = true
    }

    /** Everything in the list above, each step on its own. Safe to repeat, and safe when nothing is there. */
    fun wipe(context: Context) {
        val app = context.applicationContext ?: context
        runCatching {
            File(app.filesDir, DIGEST_TMP_PATH).delete()
            File(app.filesDir, DIGEST_PATH).let { f -> f.delete(); f.parentFile?.takeIf { it.list().isNullOrEmpty() }?.delete() }
        }
        runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.let { ks -> if (ks.containsAlias(DIGEST_KEY_ALIAS)) ks.deleteEntry(DIGEST_KEY_ALIAS) } }
        runCatching { cancelAlarms(app) }
        runCatching { app.getSystemService(NotificationManager::class.java)?.let { nm -> CHANNELS.forEach { nm.deleteNotificationChannel(it) } } }
        for (name in PREFS_FILES) runCatching { app.deleteSharedPreferences(name) }
    }

    private fun cancelAlarms(context: Context) {
        val am = context.getSystemService(AlarmManager::class.java) ?: return
        val reminders = context.getSharedPreferences(PREFS_FILES[1], Context.MODE_PRIVATE).all.keys
            .filter { it.startsWith(REMINDER_PREFIX) }.map { it.removePrefix(REMINDER_PREFIX) }
        for (itemId in reminders) {
            val i = Intent(REMINDER_ACTION).setComponent(ComponentName(context.packageName, REMINDER_RECEIVER)).setData(Uri.fromParts(REMINDER_SCHEME, itemId, null))
            cancel(context, am, 0, i)
        }
        for (code in BRIEF_REQUESTS) cancel(context, am, code, Intent(BRIEF_ACTION).setComponent(ComponentName(context.packageName, BRIEF_RECEIVER)))
    }

    /** The alarm of [intent] at [code], if one is armed; its pending intent goes with it. */
    private fun cancel(context: Context, am: AlarmManager, code: Int, intent: Intent) {
        val pi = PendingIntent.getBroadcast(context, code, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE) ?: return
        runCatching { am.cancel(pi) }
        pi.cancel()
    }
}
