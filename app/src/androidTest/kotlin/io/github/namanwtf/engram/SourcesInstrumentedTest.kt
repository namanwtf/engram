package io.github.namanwtf.engram

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.namanwtf.engram.capture.CalendarSource
import io.github.namanwtf.engram.capture.EngramNotificationListener
import io.github.namanwtf.engram.capture.NotificationAccess
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.core.store.CalendarSyncReport
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith

/** The notification listener and the calendar source on a real device: off by default, switched on and off together with their consent. */
@RunWith(AndroidJUnit4::class)
class SourcesInstrumentedTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as EngramApp
    private val listener get() = ComponentName(ctx, EngramNotificationListener::class.java)

    @Before fun setUp() { app.vault.destroy(); app.vault.create() }
    @After fun tearDown() { NotificationAccess.setListening(ctx, false); app.vault.destroy() }

    @Test fun theListenerIsDisabledUntilTheSourceIsSwitchedOn() {
        val pm = ctx.packageManager
        val state = pm.getComponentEnabledSetting(listener)
        // the manifest disables it; nothing has enabled it on a fresh vault
        assertTrue(state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT || state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
        @Suppress("DEPRECATION") val info = pm.getServiceInfo(listener, PackageManager.MATCH_DISABLED_COMPONENTS)
        assertFalse(info.enabled)
        assertEquals("android.permission.BIND_NOTIFICATION_LISTENER_SERVICE", info.permission)

        val store = app.vault.session!!.store
        synchronized(store.lock) { store.consents.set(CaptureSource.NOTIFICATION.wire, true); app.vault.mirrorConsents(store) }
        app.vault.applySources(rebindNotifications = true) // outside the store's lock, as the app does
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, pm.getComponentEnabledSetting(listener))
        assertTrue(app.prefs.sourceOn("notification", false))
        synchronized(store.lock) { store.consents.set(CaptureSource.NOTIFICATION.wire, false); app.vault.mirrorConsents(store) }
        app.vault.applySources()
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, pm.getComponentEnabledSetting(listener))
    }

    @Test fun onlySwitchedOnAppsReachThePlainCopyTheListenerReads() {
        val store = app.vault.session!!.store
        synchronized(store.lock) {
            store.consents.set("notification:com.example.chat", true)
            store.consents.set("notification:com.example.mail", false)
            app.vault.mirrorConsents(store)
        }
        assertTrue(app.prefs.sourceOn("notification:com.example.chat", false))
        // a switched-off app is not stored at all, so whichever default the reader passes is what it gets back
        assertTrue(app.prefs.sourceOn("notification:com.example.mail", true))
        assertFalse(app.prefs.sourceOn("notification:com.example.mail", false))
        assertFalse(app.prefs.sourceOn("notification:com.example.never", false))
        synchronized(store.lock) { store.forgetter.forgetSource(CaptureSource.NOTIFICATION); app.vault.mirrorConsents(store) }
        assertFalse(app.prefs.sourceOn("notification:com.example.chat", false))
    }

    @Test fun theAccessPageIntentResolves() {
        val pm = ctx.packageManager
        assertTrue(NotificationAccess.settingsIntents(ctx).any { it.resolveActivity(pm) != null })
    }

    @Test fun calendarSyncNeedsTheSourceAndTheOpenMemory() {
        inst.uiAutomation.grantRuntimePermission(ctx.packageName, Manifest.permission.READ_CALENDAR)
        assertNull("the source is off", CalendarSource.syncNow(ctx))
        val store = app.vault.session!!.store
        synchronized(store.lock) { store.consents.set(CaptureSource.CALENDAR.wire, true); app.vault.mirrorConsents(store) }
        // no calendar switched on yet: nothing is read
        assertEquals(CalendarSyncReport(), CalendarSource.syncNow(ctx))
        // locked: there is nothing it can do
        app.vault.lock()
        assertNull(CalendarSource.syncNow(ctx))
    }

    @Ignore(
        "End to end needs notification access granted through the shell (cmd notification allow_listener) and a notification posted by another " +
            "app (Engram skips its own); the binding of a freshly allowed listener on CI emulators is not reliable enough to assert on.",
    )
    @Test fun aNotificationFromAnAllowedAppReachesTheInbox() {
        inst.uiAutomation.executeShellCommand("cmd notification allow_listener ${listener.flattenToString()}").close()
        val store = app.vault.session!!.store
        synchronized(store.lock) {
            store.consents.set(CaptureSource.NOTIFICATION.wire, true)
            store.consents.set("notification:com.android.shell", true)
            app.vault.mirrorConsents(store)
        }
        inst.uiAutomation.executeShellCommand("cmd notification post -t Asha engram-test 'can you send the deck?'").close()
        val deadline = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < deadline && store.items(source = CaptureSource.NOTIFICATION).isEmpty()) Thread.sleep(200)
        assertEquals("can you send the deck?", store.items(source = CaptureSource.NOTIFICATION).single().text)
    }
}
