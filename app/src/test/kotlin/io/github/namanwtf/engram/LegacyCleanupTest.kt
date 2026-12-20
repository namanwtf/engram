package io.github.namanwtf.engram

import android.app.AlarmManager
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * D420: what the removed briefs and reminders left outside the memory is cleared once, on Android's own classes. The alarms are armed
 * here the way the removed code armed them (same component, action, data and request code), so finding them again is what is tested.
 * Robolectric has no AndroidKeyStore: the key's deletion is a step that fails here, which also shows a failing step stops none of the
 * others.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class LegacyCleanupTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val am get() = context.getSystemService(AlarmManager::class.java)
    private val nm get() = context.getSystemService(NotificationManager::class.java)
    private val digest get() = File(context.filesDir, LegacyCleanup.DIGEST_PATH)
    private val digestTmp get() = File(context.filesDir, LegacyCleanup.DIGEST_TMP_PATH)

    @Before fun fresh() {
        context.getSharedPreferences("engram_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun pi(code: Int, intent: Intent) = PendingIntent.getBroadcast(context, code, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun reminderIntent(id: String) = Intent("io.github.namanwtf.engram.action.REMINDER_DUE")
        .setComponent(ComponentName(context.packageName, "io.github.namanwtf.engram.remind.ReminderReceiver"))
        .setData(Uri.fromParts("engram-reminder", id, null))

    private fun briefIntent() = Intent("io.github.namanwtf.engram.action.BRIEF_DUE")
        .setComponent(ComponentName(context.packageName, "io.github.namanwtf.engram.brief.BriefReceiver"))

    /** What an older version left behind: a sealed digest and a cut-short write of it, two reminders and both briefs armed, the channels, the preferences. */
    private fun leftBehind() {
        digest.parentFile!!.mkdirs()
        digest.writeBytes(byteArrayOf(1, 2, 3))
        digestTmp.writeBytes(byteArrayOf(4, 5)) // a write the old code never finished
        context.getSharedPreferences("engram_reminders", Context.MODE_PRIVATE).edit()
            .putLong("r:item-1", 1_000L).putLong("r:item-2", 2_000L).commit()
        context.getSharedPreferences("engram_briefs", Context.MODE_PRIVATE).edit().putBoolean("morning_on", true).commit()
        val now = System.currentTimeMillis()
        am.set(AlarmManager.RTC_WAKEUP, now + 60_000, pi(0, reminderIntent("item-1")))
        am.set(AlarmManager.RTC_WAKEUP, now + 120_000, pi(0, reminderIntent("item-2")))
        am.set(AlarmManager.RTC, now + 180_000, pi(4225, briefIntent()))
        am.set(AlarmManager.RTC, now + 240_000, pi(4226, briefIntent()))
        for (id in LegacyCleanup.CHANNELS) nm.createNotificationChannel(NotificationChannel(id, id, NotificationManager.IMPORTANCE_DEFAULT))
    }

    private fun prefsFile(name: String) = File(context.dataDir, "shared_prefs/$name.xml")

    @Test fun everythingTheBriefsAndRemindersLeftIsGoneAndMarkedDone() {
        leftBehind()
        assertEquals(4, shadowOf(am).scheduledAlarms.size)
        val prefs = AppPrefs(context)
        LegacyCleanup.run(context, prefs)
        assertFalse(digest.exists(), "the sealed digest")
        assertFalse(digestTmp.exists(), "a write of it cut short")
        assertFalse(digest.parentFile!!.exists(), "its empty folder")
        assertTrue(shadowOf(am).scheduledAlarms.isEmpty(), "every alarm the two left armed")
        for (id in LegacyCleanup.CHANNELS) assertNull(nm.getNotificationChannel(id), id)
        for (name in LegacyCleanup.PREFS_FILES) assertFalse(prefsFile(name).exists(), name)
        assertTrue(prefs.legacyCleaned)
    }

    @Test fun itRunsOnce() {
        val prefs = AppPrefs(context)
        LegacyCleanup.run(context, prefs)
        leftBehind() // something new after the mark (a test only: this version arms nothing of the kind)
        LegacyCleanup.run(context, prefs)
        assertTrue(digest.exists(), "the second start does nothing")
        assertEquals(4, shadowOf(am).scheduledAlarms.size)
    }

    @Test fun nothingThereIsNotAnError() {
        val prefs = AppPrefs(context)
        LegacyCleanup.run(context, prefs)
        LegacyCleanup.wipe(context) // as the vault's deletion runs it again
        assertTrue(prefs.legacyCleaned)
        assertTrue(shadowOf(am).scheduledAlarms.isEmpty())
    }

    @Test fun anotherAlarmOfTheAppIsLeftAlone() {
        val other = Intent("io.github.namanwtf.engram.action.OTHER").setComponent(ComponentName(context.packageName, "io.github.namanwtf.engram.Other"))
        am.set(AlarmManager.RTC, System.currentTimeMillis() + 60_000, pi(4225, other))
        LegacyCleanup.wipe(context)
        assertEquals(1, shadowOf(am).scheduledAlarms.size)
    }
}
