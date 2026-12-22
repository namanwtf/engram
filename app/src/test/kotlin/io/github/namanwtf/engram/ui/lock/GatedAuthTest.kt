package io.github.namanwtf.engram.ui.lock

import android.app.Activity
import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.os.Looper
import androidx.activity.compose.setContent
import androidx.fragment.app.FragmentActivity
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The one prompt of a screen, on a real activity (D436): a gated change asks the phone's screen lock (the confirmation screen, as
 * there is no biometric prompt here) and is made only when it says yes; the screen's own use of the prompt gets its own answers.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class GatedAuthTest {
    private val activity = Robolectric.buildActivity(FragmentActivity::class.java).setup().get()
    private val other = mutableListOf<AuthOutcome>()
    private var gated: GatedAuth? = null

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun show() {
        val keyguard = shadowOf(activity.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager)
        keyguard.setIsDeviceSecure(true)
        keyguard.setIsDeviceSecure(android.os.Process.myUserHandle().hashCode(), true) // the confirmation screen asks per user
        // no biometric prompt here: the screen lock's own confirmation screen, whose answer the test gives
        val biometric = activity.getSystemService(android.hardware.biometrics.BiometricManager::class.java)
        (org.robolectric.shadow.api.Shadow.extract<Any>(biometric) as org.robolectric.shadows.ShadowBiometricManager).setCanAuthenticate(false)
        activity.setContent { gated = rememberGatedAuth(activity, "Confirm it's you", covered = { false }) { other += it } }
        idle()
    }

    /** The confirmation screen Engram opened answers [result]. */
    private fun answer(result: Int) {
        val started = assertNotNull(shadowOf(activity).nextStartedActivityForResult, "the screen lock was asked: $other")
        shadowOf(activity).receiveResult(started.intent, result, null)
        idle()
    }

    @Test fun aGatedChangeIsMadeOnlyWhenTheScreenLockSaysYes() {
        show()
        val g = assertNotNull(gated)
        assertNotNull(g.auth, "one prompt, made for this screen")
        var made = 0
        g.gate.run { made++ }
        assertEquals(0, made, "waits for the answer")
        answer(Activity.RESULT_CANCELED)
        assertEquals(0, made, "backed out")
        g.gate.run { made++ }
        answer(Activity.RESULT_OK)
        assertEquals(1, made)
        assertTrue(other.isEmpty(), "the gate's answers are not the screen's")
    }

    @Test fun theScreensOwnUseGetsItsAnswers() {
        show()
        val g = assertNotNull(gated)
        assertNotNull(g.auth).authenticate("Unlock Engram", "")
        answer(Activity.RESULT_OK)
        assertEquals(listOf<AuthOutcome>(AuthOutcome.Success), other)
        var made = 0
        g.gate.run { made++ }
        answer(Activity.RESULT_OK)
        assertEquals(1, made)
        assertEquals(1, other.size)
    }
}
