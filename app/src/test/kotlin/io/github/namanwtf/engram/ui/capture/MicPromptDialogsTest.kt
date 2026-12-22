package io.github.namanwtf.engram.ui.capture

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.core.voice.PcmSource
import io.github.namanwtf.engram.ui.theme.EngramTheme
import io.github.namanwtf.engram.voice.MicPrompt
import io.github.namanwtf.engram.voice.VoiceNotes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The microphone's refusal card (D434): Try again asks Android once more and the card goes; Not now only closes it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class MicPromptDialogsTest {
    @get:Rule val rule = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Application>()

    /** A microphone that hears nothing; nothing records here anyway, since the permission is refused. */
    private class Silence : PcmSource {
        override fun start() = Unit
        override fun read(buf: ShortArray): Int { Thread.sleep(5); return 0 }
        override fun stop() = Unit
    }

    /** Voice notes whose microphone was just refused in Android's dialog, with Android willing to ask again. */
    private fun refused(): VoiceNotes {
        val v = VoiceNotes(
            app, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), "user",
            say = {}, source = { Silence() }, hasPermission = { false }, refusal = { null },
        )
        v.toggle()
        v.permissionResult(granted = false, permanent = false)
        assertEquals(MicPrompt.DENIED, v.prompt.value)
        return v
    }

    @Test fun tryAgainAsksOnceAndTheCardGoes() {
        val v = refused()
        var asked = 0
        var settings = 0
        rule.setContent { EngramTheme(dark = false) { MicPromptDialogs(v, onAskPermission = { asked++ }, onOpenSettings = { settings++ }) } }
        rule.onNodeWithText(app.getString(R.string.mic_denied_title)).assertIsDisplayed()
        rule.onNodeWithText(app.getString(R.string.voice_mic_denied)).assertIsDisplayed()
        rule.onNodeWithText(app.getString(R.string.action_try_again)).performClick()
        rule.waitForIdle()
        assertEquals(1, asked)
        assertEquals(0, settings)
        assertNull(v.prompt.value)
    }

    @Test fun notNowOnlyClosesIt() {
        val v = refused()
        var asked = 0
        rule.setContent { EngramTheme(dark = false) { MicPromptDialogs(v, onAskPermission = { asked++ }, onOpenSettings = {}) } }
        rule.onNodeWithText(app.getString(R.string.action_not_now)).performClick()
        rule.waitForIdle()
        assertEquals(0, asked)
        assertNull(v.prompt.value)
    }
}
