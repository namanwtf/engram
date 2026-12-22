package io.github.namanwtf.engram.ui.state

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import io.github.namanwtf.engram.AppPrefs
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The lock options survive the process (D436): what is set is written, and a new store (the next start) reads it back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class LockSettingsStoreTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Test fun askToUnlockIsKeptAcrossStarts() {
        val first = LockSettingsStore(AppPrefs(app), hide = false)
        assertFalse(first.settings.value.askToUnlock)
        first.setAskToUnlock(true)
        assertTrue(first.settings.value.askToUnlock)
        assertTrue(AppPrefs(app).askToUnlock, "written")
        assertTrue(LockSettingsStore(AppPrefs(app), hide = false).settings.value.askToUnlock, "read back at the next start")
        first.setAskToUnlock(false)
        assertFalse(LockSettingsStore(AppPrefs(app), hide = false).settings.value.askToUnlock)
    }

    @Test fun theOtherOptionsToo() {
        val s = LockSettingsStore(AppPrefs(app), hide = true)
        assertTrue(s.settings.value.hideInScreenshots)
        s.setDelay(300_000L)
        s.setLockOnScreenOff(false)
        s.shownHide(false)
        val next = LockSettingsStore(AppPrefs(app), hide = false).settings.value
        assertEquals(300_000L, next.delayMs)
        assertFalse(next.lockOnScreenOff)
        assertEquals(LockSettings(300_000L, lockOnScreenOff = false, hideInScreenshots = false, askToUnlock = false), s.settings.value)
    }
}
