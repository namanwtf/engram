package io.github.namanwtf.engram

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.namanwtf.engram.brief.BriefAlarms
import io.github.namanwtf.engram.brief.BriefDigests
import io.github.namanwtf.engram.brief.BriefNotifier
import io.github.namanwtf.engram.brief.BriefPrefs
import io.github.namanwtf.engram.brief.BriefReceiver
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
 * nothing; and a due brief is posted from the sealed digest while the memory is locked.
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
        nm.cancel(BriefAlarms.REQUEST_MORNING); nm.cancel(BriefAlarms.REQUEST_NIGHT)
        app.vault.destroy()
    }

    private fun posted(id: Int): Notification? = nm.activeNotifications.firstOrNull { it.id == id }?.notification

    @Test fun theLockScreenVersionNamesNothing() {
        val secret = "pay Ravi the 40,000 rent"
        val notice = Notice(
            BriefKind.MORNING, LocalDate.now(), "Morning brief", "Due today: $secret", listOf("Due today: $secret", "Reply to Asha: lunch?"),
            "Morning brief", "Your morning brief is ready", mapOf(DigestCounts.PROMISES_DUE to 1),
        )
        assertTrue(BriefNotifier(ctx).post(notice))
        val n = posted(BriefAlarms.REQUEST_MORNING)!!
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
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val slot = BriefSchedule.slot(BriefKind.MORNING, today, BriefSchedule.MORNING_DEFAULT, zone)
        val part = DigestPart(today.toString(), slot.at - 3_600_000L, mapOf(DigestCounts.PROMISES_DUE to 1), listOf("Due today: return the book"))
        app.vault.lock()
        app.vault.drain() // queued behind the close: the lock's own digest is written by now
        assertEquals(VaultState.LOCKED, app.vault.state.value)
        assertNull(app.vault.session)
        BriefDigests.of(ctx).write(BriefDigest(mode = BriefMode.LINES.wire, morning = part))

        val outcome = BriefReceiver.fire(ctx, BriefKind.MORNING, now = slot.at + 60_000L, zone = zone)
        assertTrue(outcome.toString(), outcome is BriefFire.Outcome.Posted)
        assertEquals(listOf("Due today: return the book"), (outcome as BriefFire.Outcome.Posted).notice.lines)
        assertEquals(today, BriefPrefs(ctx).lastPosted(BriefKind.MORNING))
        assertEquals(1, BriefPrefs(ctx).pendingAudit().size)
        // once a day
        assertTrue(BriefReceiver.fire(ctx, BriefKind.MORNING, now = slot.at + 120_000L, zone = zone) is BriefFire.Outcome.NotDue)
        assertNull(app.vault.session) // still locked: nothing opened the memory
    }
}
