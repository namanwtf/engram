package io.github.namanwtf.engram

import android.app.ActivityOptions
import android.app.job.JobScheduler
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Build
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.namanwtf.engram.capture.CaptureWidget
import io.github.namanwtf.engram.capture.QuickMode
import io.github.namanwtf.engram.capture.ScreenshotWatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The capture entry points on a real device: the screenshot watcher's job, what an app that shares to Engram can do, the shortcuts and
 * the home-screen widget.
 */
@RunWith(AndroidJUnit4::class)
class CaptureInstrumentedTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as EngramApp

    @get:Rule val compose = createEmptyComposeRule()

    @Before fun setUp() { app.vault.destroy(); app.vault.create(); app.vault.lock() }
    @After fun tearDown() { ScreenshotWatcher.disable(ctx); app.vault.destroy() }

    @Test fun screenshotWatcherArmsAContentTriggerJobWithoutCrashing() {
        // without the permission it stays off and says so
        inst.uiAutomation.revokeRuntimePermission(ctx.packageName, ScreenshotWatcher.permission())
        assertFalse(ScreenshotWatcher.enable(ctx))
        assertFalse(app.prefs.sourceOn("screenshot", false))
        inst.uiAutomation.grantRuntimePermission(ctx.packageName, ScreenshotWatcher.permission())
        assertTrue(ScreenshotWatcher.enable(ctx))
        val js = ctx.getSystemService(JobScheduler::class.java)
        assertNotNull(js.getPendingJob(4201))
        // arming again from a process start leaves the waiting job alone
        assertTrue(ScreenshotWatcher.schedule(ctx))
        ScreenshotWatcher.disable(ctx)
        assertNull(js.getPendingJob(4201))
        assertEquals(0, ScreenshotWatcher.scan(ctx))
    }

    @Test fun anAppThatSharesTextReachesTheInboxWhileLocked() {
        val i = Intent(Intent.ACTION_SEND).setClassName(ctx.packageName, "io.github.namanwtf.engram.capture.ShareActivity")
            .setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Shared from a test: pick up the parcel on Saturday").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
        val deadline = System.currentTimeMillis() + 10_000
        while (app.vault.pendingInbox.value == 0 && System.currentTimeMillis() < deadline) Thread.sleep(100)
        assertEquals(1, app.vault.pendingInbox.value)
        val env = File(ctx.filesDir, "inbox").listFiles { f -> f.name.endsWith(".env") }!!.single()
        assertFalse(String(env.readBytes(), Charsets.ISO_8859_1).contains("parcel"))
    }

    @Test fun aShareWithAFileUriIsIgnored() {
        val secret = File(ctx.filesDir, "secret.txt").apply { writeText("do not read me") }
        val i = Intent(Intent.ACTION_SEND).setClassName(ctx.packageName, "io.github.namanwtf.engram.capture.ShareActivity")
            .setType("text/plain").putExtra(Intent.EXTRA_STREAM, android.net.Uri.fromFile(secret)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
        Thread.sleep(2000)
        assertEquals(0, app.vault.pendingInbox.value)
        secret.delete()
        @Suppress("UNUSED_VARIABLE") val unused = Build.VERSION.SDK_INT
    }

    @Test fun aShortcutOpensThePillWithItsModeAndNothingElse() {
        // D292: another app may start the exported door with anything in it; only the mode goes on, to the pill that is not exported
        val monitor = inst.addMonitor(io.github.namanwtf.engram.capture.QuickCaptureActivity::class.java.name, null, false)
        val i = Intent(Intent.ACTION_SEND).setClassName(ctx.packageName, "io.github.namanwtf.engram.capture.ShortcutActivity")
            .setData(android.net.Uri.parse("content://elsewhere/secret")).putExtra("mode", "note").putExtra("source", "tile")
            .putExtra(Intent.EXTRA_TEXT, "words from another app").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(i)
        val pill = inst.waitForMonitorWithTimeout(monitor, 10_000)
        assertNotNull(pill)
        try {
            val got = pill.intent
            assertEquals(setOf("mode", "source"), got.extras!!.keySet())
            assertEquals("note", got.getStringExtra("mode"))
            assertEquals("manual", got.getStringExtra("source"))
            assertNull(got.data)
            Thread.sleep(500)
            assertEquals("nothing is kept until the person saves", 0, app.vault.pendingInbox.value)
            // the words typed in the pill, then ✓: a note sealed into the inbox while Engram is locked
            compose.onNode(hasSetTextAction()).performTextInput("Shortcut note: renew the bike insurance")
            compose.onNodeWithContentDescription(ctx.getString(R.string.pill_save)).performClick()
            val deadline = System.currentTimeMillis() + 10_000
            while (app.vault.pendingInbox.value == 0 && System.currentTimeMillis() < deadline) Thread.sleep(100)
            assertEquals(1, app.vault.pendingInbox.value)
        } finally {
            pill.finish()
            inst.removeMonitor(monitor)
        }
    }

    @Test fun theWidgetIsInstalledWithNoUpdatePeriod() {
        // D401: the system's widget service lists the provider although its receiver is not exported, and never wakes Engram for it
        val providers = AppWidgetManager.getInstance(ctx).getInstalledProvidersForPackage(ctx.packageName, null)
        val widget = providers.singleOrNull { it.provider.className == CaptureWidget::class.java.name }
        assertNotNull("the widget is offered to the launcher: $providers", widget)
        assertEquals(0, widget!!.updatePeriodMillis)
        assertEquals(R.layout.capture_widget, widget.initialLayout)
    }

    @Test fun theWidgetsButtonsOpenThePillInTheirModeWithNothingElse() {
        // D400: each button's pending intent, as the launcher sends it, reaches the pill through the shortcut door with only the mode
        for (mode in CaptureWidget.MODES) {
            val monitor = inst.addMonitor(io.github.namanwtf.engram.capture.QuickCaptureActivity::class.java.name, null, false)
            try {
                val options = ActivityOptions.makeBasic()
                if (Build.VERSION.SDK_INT >= 34) {
                    // the launcher in front may start activities; this test stands in for it
                    options.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                }
                CaptureWidget.pendingIntent(ctx, mode).send(ctx, 0, null, null, null, null, options.toBundle())
                val pill = inst.waitForMonitorWithTimeout(monitor, 10_000)
                assertNotNull("$mode opens the pill", pill)
                try {
                    val got = pill.intent
                    assertEquals(setOf("mode", "source"), got.extras!!.keySet())
                    assertEquals(mode.wire, got.getStringExtra("mode"))
                    assertEquals("manual", got.getStringExtra("source"))
                    assertNull(got.data)
                    if (mode == QuickMode.NOTE) {
                        Thread.sleep(500)
                        assertEquals("nothing is kept until the person saves", 0, app.vault.pendingInbox.value)
                    }
                    // Record may start recording at once (when the microphone was allowed earlier); closing the pill then keeps it
                } finally { pill.finish() }
            } finally { inst.removeMonitor(monitor) }
        }
    }
}
