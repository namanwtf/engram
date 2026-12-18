package io.github.namanwtf.engram.extras

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import io.github.namanwtf.engram.AppPrefs
import io.github.namanwtf.engram.brief.BriefAlarms
import io.github.namanwtf.engram.brief.BriefReceiver
import io.github.namanwtf.engram.core.brief.BriefFire
import io.github.namanwtf.engram.core.brief.BriefKind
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
import kotlin.test.assertTrue

/**
 * The extras (D300 to D302): what the first opening decides from what was used, and that the briefs' alarm side stays silent while
 * the extra is off (no alarm armed, nothing posted), whatever the briefs' own settings say.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class ExtrasTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val briefPrefs get() = context.getSharedPreferences("engram_briefs", Context.MODE_PRIVATE)

    @Before fun memoryAndPermission() {
        // a memory exists (the file the vault writes last), and Android lets Engram post
        File(context.filesDir, "vault").mkdirs()
        File(context.filesDir, "vault/vault.ok").writeText("")
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @Test fun theRuleKeepsWhatWasUsedAndTurnsTheRestOff() {
        assertEquals(ExtrasMigration.Decision(briefs = false, matters = false), ExtrasMigration.decide(null, 0, 0), "a new memory: both off")
        assertEquals(true, ExtrasMigration.decide(true to false, 0, 0).briefs, "the morning brief left on when the settings were saved")
        assertEquals(true, ExtrasMigration.decide(false to true, 0, 0).briefs, "the night review left on")
        assertEquals(false, ExtrasMigration.decide(false to false, 0, 0).briefs, "both turned off by hand")
        assertEquals(true, ExtrasMigration.decide(null, 1, 0).matters, "a person, goal or label set")
        assertEquals(true, ExtrasMigration.decide(null, 0, 3).matters, "taps of Not important or More like this")
        assertEquals(false, ExtrasMigration.decide(true to true, 0, 0).matters, "the briefs say nothing about What matters")
    }

    @Test fun beforeTheFirstOpeningTheBriefsFollowWhatThePersonSaved() {
        assertFalse(Extras.briefsOn(context), "no key written: the defaults were never chosen")
        briefPrefs.edit().putBoolean("morning_on", true).putBoolean("night_on", false).commit()
        assertTrue(Extras.briefsOn(context), "keys written, one brief on")
        briefPrefs.edit().putBoolean("morning_on", false).commit()
        assertFalse(Extras.briefsOn(context), "keys written, both off")
        // once decided, the extra alone counts
        AppPrefs(context).extraBriefs = true
        assertTrue(Extras.briefsOn(context))
        AppPrefs(context).extraBriefs = false
        briefPrefs.edit().putBoolean("morning_on", true).putBoolean("night_on", true).commit()
        assertFalse(Extras.briefsOn(context))
    }

    @Test fun theAlarmsAreNotArmedWhileTheExtraIsOff() {
        AppPrefs(context).extraBriefs = true
        BriefAlarms.arm(context)
        assertTrue(BriefAlarms.isArmed(context, BriefKind.MORNING), "on: the test can see an alarm")
        AppPrefs(context).extraBriefs = false
        BriefAlarms.arm(context)
        for (kind in BriefKind.entries) assertFalse(BriefAlarms.isArmed(context, kind), "$kind armed while the extra is off")
    }

    @Test fun anAlarmThatComesWhileTheExtraIsOffPostsNothing() {
        AppPrefs(context).extraBriefs = true
        BriefAlarms.arm(context)
        AppPrefs(context).extraBriefs = false
        for (kind in BriefKind.entries) assertEquals(BriefFire.Outcome.NotDue, BriefReceiver.fire(context, kind))
        assertTrue(shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications.isEmpty())
        for (kind in BriefKind.entries) assertFalse(BriefAlarms.isArmed(context, kind), "the alarm it came from is cancelled too")
    }
}
