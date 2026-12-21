package io.github.namanwtf.engram.ui.common

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import io.github.namanwtf.engram.R
import io.github.namanwtf.engram.capture.SourceAccess
import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.ui.state.FlowStep
import io.github.namanwtf.engram.ui.state.SourcePrompt
import io.github.namanwtf.engram.ui.theme.EngramTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** A refusal of Android's dialog is a small card (D434): what stays off, in plain words, with Try again and Not now. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class DeniedCardTest {
    @get:Rule val rule = createComposeRule()
    private val app = ApplicationProvider.getApplicationContext<Application>()

    private val cases = listOf(
        SourcePrompt(CaptureSource.SCREENSHOT, FlowStep.DENIED) to R.string.photo_denied_title,
        SourcePrompt(CaptureSource.CALENDAR, FlowStep.DENIED) to R.string.calendar_denied_title,
        SourcePrompt(CaptureSource.CALL_LOG, FlowStep.DENIED) to R.string.calls_denied_title,
        SourcePrompt(CaptureSource.PLACES, FlowStep.DENIED) to R.string.places_denied_title,
        SourcePrompt(CaptureSource.NOTIFICATION, FlowStep.DENIED) to R.string.notif_denied_title,
    )

    @Test fun eachRefusalSaysWhatStaysOffAndTryAgainAsksOnceMore() {
        var current by mutableStateOf(cases.first().first)
        var retried = 0
        var dismissed = 0
        rule.setContent { EngramTheme(dark = false) { SourcePromptDialog(current, { dismissed++ }, {}, {}, { retried++ }) } }
        for ((i, case) in cases.withIndex()) {
            current = case.first
            rule.waitForIdle()
            rule.onNodeWithText(app.getString(case.second)).assertIsDisplayed()
            rule.onNodeWithText(app.getString(R.string.action_try_again)).performClick()
            assertEquals(i + 1, retried)
        }
        rule.onNodeWithText(app.getString(R.string.action_not_now)).performClick()
        assertEquals(1, dismissed)
    }

    @Test fun allTheTimeHasItsOwnWords() {
        rule.setContent {
            EngramTheme(dark = false) { SourcePromptDialog(SourcePrompt(CaptureSource.PLACES, FlowStep.DENIED, SourceAccess.STAGE_BACKGROUND), {}, {}, {}, {}) }
        }
        rule.onNodeWithText(app.getString(R.string.places_background_denied_body)).assertIsDisplayed()
    }
}
