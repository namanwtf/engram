package io.github.namanwtf.engram

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.namanwtf.engram.brief.BriefAlarms
import io.github.namanwtf.engram.brief.BriefDigests
import io.github.namanwtf.engram.brief.BriefNotifier
import io.github.namanwtf.engram.brief.BriefPrefs
import io.github.namanwtf.engram.brief.BriefReceiver
import io.github.namanwtf.engram.brief.Briefs
import io.github.namanwtf.engram.core.store.CaptureResult
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.model.ItemKind
import io.github.namanwtf.engram.core.model.NewCapture
import io.github.namanwtf.engram.core.brief.BriefDigest
import io.github.namanwtf.engram.core.brief.BriefFire
import io.github.namanwtf.engram.core.brief.BriefKind
import io.github.namanwtf.engram.core.brief.BriefMode
import io.github.namanwtf.engram.core.brief.BriefSchedule
import io.github.namanwtf.engram.core.brief.DigestCounts
import io.github.namanwtf.engram.core.brief.DigestPart
import io.github.namanwtf.engram.core.brief.Notice
import io.github.namanwtf.engram.vault.VaultState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId

/**
 * The briefs on a real device (D162, D163): the notification is private, and its public version, the one the lock screen shows, names
 * nothing; a due brief is posted from the sealed digest while the memory is locked; and while the extra "Morning brief and night
 * review" is off (D300, the default for a new memory) nothing is armed or posted.
 */
@RunWith(AndroidJUnit4::class)
class BriefInstrumentedTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as EngramApp
    private val nm get() = ctx.getSystemService(NotificationManager::class.java)

    @Before fun setUp() {
        if (Build.VERSION.SDK_INT >= 33) inst.uiAutomation.grantRuntimePermission(ctx.packageName, Manifest.permission.POST_NOTIFICATIONS)
        app.vault.destroy(); app.vault.create()
        BriefPrefs(ctx).clear()
    }

    @After fun tearDown() {
        // cancel until gone: a cancel that overtakes a post still in flight is dropped (see waitFor), and a brief left shown
        // would fail the next test's "nothing posted"
        for (id in listOf(BriefAlarms.REQUEST_MORNING, BriefAlarms.REQUEST_NIGHT)) waitFor { nm.cancel(id); if (posted(id) == null) true else null }
        app.vault.destroy()
    }

    /** The person turned the extra on (Settings, Extras): a new memory has it off (D302). */
    private fun briefsOn() { AppPrefs(ctx).extraBriefs = true }

    private fun posted(id: Int): Notification? = nm.activeNotifications.firstOrNull { it.id == id }?.notification

    // The system posts and cancels notifications on its own thread: a cancel sent right after a post can reach it first on some
    // versions (API 29 on CI), so wait until a notification is shown before cancelling it, and until it is gone before saying so.
    private fun shown(id: Int): Notification? = waitFor { posted(id) }
    private fun gone(id: Int): Boolean = waitFor { if (posted(id) == null) true else null } == true
    private fun <T : Any> waitFor(get: () -> T?): T? {
        val end = SystemClock.uptimeMillis() + 5_000
        while (true) {
            get()?.let { return it }
            if (SystemClock.uptimeMillis() > end) return null
            SystemClock.sleep(50)
        }
    }

    @Test fun theLockScreenVersionNamesNothing() {
        val secret = "pay Ravi the 40,000 rent"
        val notice = Notice(
            BriefKind.MORNING, LocalDate.now(), "Morning brief", "Due today: $secret", listOf("Due today: $secret", "Reply to Asha: lunch?"),
            "Morning brief", "Your morning brief is ready", mapOf(DigestCounts.PROMISES_DUE to 1),
        )
        assertTrue(BriefNotifier(ctx).post(notice))
        val n = shown(BriefAlarms.REQUEST_MORNING)!!
        assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility)
        assertEquals(BriefNotifier.CHANNEL, n.channelId)
        val pub = n.publicVersion!!
        val shown = listOfNotNull(
            pub.extras.getCharSequence(NotificationCompat.EXTRA_TITLE), pub.extras.getCharSequence(NotificationCompat.EXTRA_TEXT),
            pub.extras.getCharSequence(NotificationCompat.EXTRA_BIG_TEXT), pub.extras.getCharSequence(NotificationCompat.EXTRA_SUB_TEXT),
        ).joinToString(" ")
        assertEquals("Morning brief Your morning brief is ready", shown)
        assertNull(pub.extras.getCharSequenceArray(NotificationCompat.EXTRA_TEXT_LINES))
        assertFalse(shown.contains("Ravi") || shown.contains("rent") || shown.contains("Asha"))
        // the private version holds the lines, for the unlocked phone
        assertTrue(n.extras.getCharSequenceArray(NotificationCompat.EXTRA_TEXT_LINES)!!.any { it.contains("Asha") })
    }

    @Test fun aDueBriefIsPostedFromTheDigestWhileTheMemoryIsLocked() {
        briefsOn()
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val slot = BriefSchedule.slot(BriefKind.MORNING, today, BriefSchedule.MORNING_DEFAULT, zone)
        val part = DigestPart(today.toString(), slot.at - 3_600_000L, mapOf(DigestCounts.PROMISES_DUE to 1), listOf("Due today: return the book"))
        app.vault.lock()
        app.vault.drain() // queued behind the close: the lock's own digest is written by now
        assertEquals(VaultState.LOCKED, app.vault.state.value)
        assertNull(app.vault.session)
        // the test pretends the alarm arrives at 07:31 today, but the memory was made (and the briefs first armed) at the real time; run
        // after 07:30, that first arming counted today's morning, already past, as handled. Clearing the briefs' preferences leaves nothing
        // handled, so the alarm at the made-up 07:31 finds the morning brief due.
        BriefPrefs(ctx).clear()
        BriefDigests.of(ctx).write(BriefDigest(mode = BriefMode.LINES.wire, morning = part))

        val outcome = BriefReceiver.fire(ctx, BriefKind.MORNING, now = slot.at + 60_000L, zone = zone)
        assertTrue(outcome.toString(), outcome is BriefFire.Outcome.Posted)
        assertEquals(listOf("Due today: return the book"), (outcome as BriefFire.Outcome.Posted).notice.lines)
        assertTrue("the brief is shown", shown(BriefAlarms.REQUEST_MORNING) != null)
        assertEquals(today, BriefPrefs(ctx).lastHandled(BriefKind.MORNING))
        assertEquals(1, BriefPrefs(ctx).pendingAudit().size)
        // once a day
        assertTrue(BriefReceiver.fire(ctx, BriefKind.MORNING, now = slot.at + 120_000L, zone = zone) is BriefFire.Outcome.NotDue)
        assertNull(app.vault.session) // still locked: nothing opened the memory
    }

    @Test fun withoutAMemoryNothingIsArmedOrPosted() {
        briefsOn()
        BriefAlarms.arm(ctx)
        assertTrue(BriefAlarms.isArmed(ctx, BriefKind.MORNING) && BriefAlarms.isArmed(ctx, BriefKind.NIGHT))
        app.vault.destroy()
        // deleting the memory leaves the briefs disarmed, and nothing arms them again while there is no memory
        assertFalse(BriefAlarms.isArmed(ctx, BriefKind.MORNING) || BriefAlarms.isArmed(ctx, BriefKind.NIGHT))
        // the deletion put the preferences back to their defaults; with the extra on again, only the missing memory stops them
        briefsOn()
        BriefAlarms.arm(ctx)
        assertFalse(BriefAlarms.isArmed(ctx, BriefKind.MORNING) || BriefAlarms.isArmed(ctx, BriefKind.NIGHT))
        // an alarm that was already on its way finds no memory: nothing is posted, and nothing is handled
        val zone = ZoneId.systemDefault()
        val slot = BriefSchedule.slot(BriefKind.MORNING, LocalDate.now(zone), BriefSchedule.MORNING_DEFAULT, zone)
        assertTrue(BriefReceiver.fire(ctx, BriefKind.MORNING, now = slot.at + 60_000L, zone = zone) is BriefFire.Outcome.NotDue)
        assertNull(posted(BriefAlarms.REQUEST_MORNING))
        assertNull(BriefPrefs(ctx).lastHandled(BriefKind.MORNING))
    }

    @Test fun whileTheExtraIsOffADueBriefIsNotPostedAndNothingIsArmed() {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val slot = BriefSchedule.slot(BriefKind.MORNING, today, BriefSchedule.MORNING_DEFAULT, zone)
        val part = DigestPart(today.toString(), slot.at - 3_600_000L, mapOf(DigestCounts.PROMISES_DUE to 1), listOf("Due today: return the book"))
        // a new memory has the extra off (D302), whatever the briefs' own settings say
        assertFalse(io.github.namanwtf.engram.extras.Extras.briefsOn(ctx))
        BriefAlarms.arm(ctx)
        assertFalse(BriefAlarms.isArmed(ctx, BriefKind.MORNING) || BriefAlarms.isArmed(ctx, BriefKind.NIGHT))
        app.vault.lock()
        app.vault.drain()
        assertEquals(VaultState.LOCKED, app.vault.state.value)
        BriefPrefs(ctx).clear()
        // a digest that would be due (as if written before the extra was turned off) and an alarm that still comes
        BriefDigests.of(ctx).write(BriefDigest(mode = BriefMode.LINES.wire, morning = part))
        assertTrue(BriefReceiver.fire(ctx, BriefKind.MORNING, now = slot.at + 60_000L, zone = zone) is BriefFire.Outcome.NotDue)
        assertTrue("nothing is posted", gone(BriefAlarms.REQUEST_MORNING))
        assertNull(BriefPrefs(ctx).lastHandled(BriefKind.MORNING))
        assertTrue(BriefPrefs(ctx).pendingAudit().isEmpty())
        assertFalse(BriefAlarms.isArmed(ctx, BriefKind.MORNING) || BriefAlarms.isArmed(ctx, BriefKind.NIGHT))
        // turned on, the same alarm posts it: the switch was all that stopped it
        briefsOn()
        assertTrue(BriefReceiver.fire(ctx, BriefKind.MORNING, now = slot.at + 60_000L, zone = zone) is BriefFire.Outcome.Posted)
        assertNull(app.vault.session)
    }

    @Test fun anyForgetTakesAShownBriefAway() {
        val store = app.vault.session!!.store
        val id = (store.capture(NewCapture(CaptureSource.MANUAL, ItemKind.NOTE, "return the book to Kabir", createdAt = System.currentTimeMillis())) as CaptureResult.Stored).itemId
        val notice = Notice(BriefKind.NIGHT, LocalDate.now(), "Night review", "return the book to Kabir", listOf("return the book to Kabir"), "Night review", "Your night review is ready", emptyMap())
        assertTrue(BriefNotifier(ctx).post(notice))
        assertTrue(shown(BriefAlarms.REQUEST_NIGHT) != null)
        store.forgetter.forgetItems(listOf(id))
        assertTrue("the forget took the brief away", gone(BriefAlarms.REQUEST_NIGHT))
        // and the plain call, as forget everything and turning both briefs off use it
        assertTrue(BriefNotifier(ctx).post(notice))
        assertTrue(shown(BriefAlarms.REQUEST_NIGHT) != null)
        Briefs.cancelShown(ctx)
        assertTrue("cancelShown took the brief away", gone(BriefAlarms.REQUEST_NIGHT))
    }

    @Test fun aTapOpensTheBriefOfItsOwnDate() {
        // a night review posted after midnight opens that night's review, not the next day's
        val date = LocalDate.of(2026, 3, 9)
        val notice = Notice(BriefKind.NIGHT, date, "Night review", "x", emptyList(), "Night review", "Your night review is ready", emptyMap())
        assertEquals(BriefKind.NIGHT to date, BriefNotifier.opened(BriefNotifier.openIntent(ctx, notice)))
        assertNull(BriefNotifier.opened(android.content.Intent().putExtra(BriefNotifier.EXTRA_BRIEF, "lunch")))
    }
}
