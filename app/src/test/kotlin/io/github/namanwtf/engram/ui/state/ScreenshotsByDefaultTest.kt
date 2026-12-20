package io.github.namanwtf.engram.ui.state

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Screenshots are kept by default once photo access is allowed, never against a choice the person made (D416). */
class ScreenshotsByDefaultTest {
    @Test fun photoAccessAllowedAndNoChoiceYetSwitchesItOn() =
        assertTrue(ScreenshotsByDefault.switchOn(sourceOn = false, accessGranted = true, consentRecorded = false))

    @Test fun withoutPhotoAccessNothingHappens() =
        assertFalse(ScreenshotsByDefault.switchOn(sourceOn = false, accessGranted = false, consentRecorded = false))

    @Test fun aSourceTheyOrARestoreSwitchedOffStaysOff() =
        assertFalse(ScreenshotsByDefault.switchOn(sourceOn = false, accessGranted = true, consentRecorded = true))

    @Test fun onAlreadyIsLeftAlone() =
        assertFalse(ScreenshotsByDefault.switchOn(sourceOn = true, accessGranted = true, consentRecorded = false))
}
