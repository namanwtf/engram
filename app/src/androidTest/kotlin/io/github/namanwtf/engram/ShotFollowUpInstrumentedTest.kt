package io.github.namanwtf.engram

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.ContentValues
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import io.github.namanwtf.engram.capture.ScreenshotWatcher
import io.github.namanwtf.engram.capture.QuickCaptureActivity
import io.github.namanwtf.engram.capture.QuickMode
import io.github.namanwtf.engram.capture.ShotFollowUp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * After a screenshot (D320, D321), on a real device (API 34): a new picture in a Screenshots folder is sealed by the watcher, which
 * posts the quiet "Screenshot kept" offer; it shows nothing else on the lock screen and goes by itself after 20 seconds. Off, it is
 * not posted.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 34)
class ShotFollowUpInstrumentedTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as EngramApp
    private val nm get() = ctx.getSystemService(NotificationManager::class.java)
    private val rows = ArrayList<Uri>()

    @get:Rule val compose = createEmptyComposeRule()

    @Before fun setUp() {
        app.vault.destroy(); app.vault.create(); app.vault.lock()
        inst.uiAutomation.grantRuntimePermission(ctx.packageName, ScreenshotWatcher.permission())
        inst.uiAutomation.grantRuntimePermission(ctx.packageName, Manifest.permission.POST_NOTIFICATIONS)
        app.prefs.shotFollowUp = true
        assertTrue(ScreenshotWatcher.enable(ctx))
        nm.cancelAll()
    }

    @After fun tearDown() {
        rows.forEach { runCatching { ctx.contentResolver.delete(it, null, null) } }
        ScreenshotWatcher.disable(ctx)
        app.prefs.shotFollowUp = true
        app.vault.destroy()
    }

    /** A small picture in Pictures/Screenshots, as the phone's own screenshot would be. */
    private fun takeScreenshot() {
        val v = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "Screenshot_test_${System.nanoTime()}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Screenshots/")
        }
        val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v)!!
        rows += uri
        ctx.contentResolver.openOutputStream(uri)!!.use { out ->
            Bitmap.createBitmap(120, 240, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF3366AA.toInt()) }.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
    }

    private fun offer(): Notification? = nm.activeNotifications.firstOrNull { it.id == ShotFollowUp.NOTIFICATION_ID }?.notification

    @Test fun aScreenshotPostsTheQuietOfferThatShowsNothingOnTheLockScreen() {
        takeScreenshot()
        assertEquals(1, ScreenshotWatcher.scan(ctx))
        val n = offer()
        assertNotNull("the offer is posted", n)
        n!!
        assertEquals(ctx.getString(R.string.shot_note_kept), n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        assertNull("no text beyond the two words", n.extras.getCharSequence(Notification.EXTRA_TEXT))
        assertEquals(listOf(ctx.getString(R.string.shot_note_add_note), ctx.getString(R.string.shot_note_add_voice)), n.actions.map { it.title.toString() })
        assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility)
        val public = n.publicVersion
        assertNotNull("a public version for the lock screen", public)
        assertEquals(ctx.getString(R.string.shot_note_kept), public!!.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        assertTrue("no actions on the lock screen", public.actions.isNullOrEmpty())
        assertEquals(ShotFollowUp.TIMEOUT_MS, n.timeoutAfter)
        assertTrue("the actions' intents cannot be changed by another app", n.actions.all { it.actionIntent.isImmutable })
        val ch = nm.getNotificationChannel(ShotFollowUp.CHANNEL)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, ch.importance)
        assertNull("no sound", ch.sound)
        assertTrue("no vibration", !ch.shouldVibrate())
        // The channel's own lock-screen visibility is the system's to set: Android ignores an app's value when the channel is
        // created (API 34 reports VISIBILITY_NO_OVERRIDE), so the guarantee is the notification's VISIBILITY_PRIVATE and its
        // public version, asserted above.
        // the screenshot itself waits in the sealed inbox, with its key
        assertEquals(1, app.vault.pendingInbox.value)
    }

    @Test fun withTheSwitchOffOrTheSourceOffNothingIsPosted() {
        app.prefs.shotFollowUp = false
        takeScreenshot()
        assertEquals(1, ScreenshotWatcher.scan(ctx))
        assertNull(offer())
        app.prefs.shotFollowUp = true
        ScreenshotWatcher.disable(ctx)
        takeScreenshot()
        assertEquals(0, ScreenshotWatcher.scan(ctx))
        assertNull(offer())
    }

    @Test fun anOfferTappedWhileAPillIsOpenReusesItAndKeepsItsWords() {
        // D322: "Add a note" on a newer offer must not clear away a pill that holds words not yet saved
        val monitor = inst.addMonitor(QuickCaptureActivity::class.java.name, null, false)
        ctx.startActivity(QuickCaptureActivity.forScreenshot(ctx, QuickMode.NOTE, "shot:01JAAAAAAAAAAAAAAAAAAAAAAA", -1L))
        val pill = inst.waitForMonitorWithTimeout(monitor, 10_000)
        assertNotNull(pill)
        try {
            compose.onNode(hasSetTextAction()).performTextInput("Words not saved yet")
            ctx.startActivity(QuickCaptureActivity.forScreenshot(ctx, QuickMode.NOTE, "shot:01JBBBBBBBBBBBBBBBBBBBBBBB", -1L))
            inst.waitForIdleSync()
            Thread.sleep(500)
            assertTrue("the same pill is still open", !pill.isFinishing && !pill.isDestroyed)
            compose.onNode(hasText("Words not saved yet")).assertExists()
            // the open pill took the newer screenshot (onNewIntent), with the words it held
            assertEquals("shot:01JBBBBBBBBBBBBBBBBBBBBBBB", pill.intent.getStringExtra(QuickCaptureActivity.EXTRA_ATTACH))
        } finally {
            pill.finish()
            inst.removeMonitor(monitor)
        }
    }
}
