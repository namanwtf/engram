package io.github.namanwtf.engram.ui.privacy

import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import io.github.namanwtf.engram.AppPrefs
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.ui.screens.SettingsFakes
import io.github.namanwtf.engram.ui.theme.EngramTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The switch on Lock and security (D436): off by default; on needs nothing; off asks who holds the phone first, unless it has no lock. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class AskToUnlockTest {
    @get:Rule val rule = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val set = mutableListOf<Boolean>()
    private val actions = object : PrivacyActions { override fun setAskToUnlock(on: Boolean) { set += on } }

    private fun screenLock(on: Boolean) = shadowOf(app.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager).setIsDeviceSecure(on)

    private fun show(on: Boolean) {
        rule.setContent { EngramTheme(dark = false) { AskToUnlockGroup(on, actions) } }
        rule.onNodeWithText(app.getString(R.string.lock_ask)).assertIsDisplayed()
        rule.onNodeWithText(app.getString(R.string.lock_ask_body)).assertIsDisplayed()
    }

    private fun toggle() = rule.onNode(isToggleable() and hasText(app.getString(R.string.lock_ask))).performClick()

    @Test fun offByDefaultAndKept() {
        val prefs = AppPrefs(app)
        assertFalse(prefs.askToUnlock, "easy by default")
        prefs.askToUnlock = true
        assertTrue(AppPrefs(app).askToUnlock)
        prefs.askToUnlock = false
        assertFalse(AppPrefs(app).askToUnlock)
    }

    @Test fun turningItOnNeedsNothing() {
        screenLock(true)
        show(on = false)
        rule.onNode(isToggleable() and hasText(app.getString(R.string.lock_ask))).assertIsOff()
        toggle()
        assertEquals(listOf(true), set)
    }

    @Test fun turningItOffWithAScreenLockNeedsTheCheck() {
        screenLock(true)
        show(on = true)
        rule.onNode(isToggleable() and hasText(app.getString(R.string.lock_ask))).assertIsOn()
        // no prompt can be shown here (no FragmentActivity), and a check that cannot be done never counts as passed
        toggle()
        assertEquals(emptyList(), set)
    }

    @Test fun turningItOffOnAPhoneWithNoScreenLockGoesOn() {
        screenLock(false)
        show(on = true)
        toggle()
        assertEquals(listOf(false), set, "D20: nobody to ask")
    }

    @Test fun lockNowIsThereOnlyWhileOpeningAsks() {
        val lockNow = app.getString(R.string.privacy_lock_now)
        var ask by mutableStateOf(false)
        rule.setContent { EngramTheme(dark = false) { PrivacyPage(SettingsFakes.privacy, SettingsFakes.lock.copy(askToUnlock = ask), actions, onBack = null) } }
        assertEquals(0, rule.onAllNodesWithText(lockNow).fetchSemanticsNodes().size)
        ask = true
        rule.waitForIdle()
        rule.onNodeWithText(lockNow).assertIsDisplayed()
    }
}
