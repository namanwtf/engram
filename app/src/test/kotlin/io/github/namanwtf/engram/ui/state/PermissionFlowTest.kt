package io.github.namanwtf.engram.ui.state

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PermissionFlowTest {
    private fun runtime() = PermissionFlow(AccessKind.RUNTIME)
    private fun page() = PermissionFlow(AccessKind.SETTINGS_PAGE)

    @Test fun alreadyAllowedIsDoneAtOnce() {
        val f = runtime()
        assertEquals(FlowStep.GRANTED, f.start(granted = true))
        assertFalse(f.active)
        assertEquals(FlowAction.NONE, f.accept())
    }

    @Test fun explainComesFirstAndNothingIsAskedBeforeContinue() {
        val f = runtime()
        assertEquals(FlowStep.EXPLAIN, f.start(granted = false))
        assertTrue(f.active)
        // results that arrive without a request do not move it
        assertEquals(FlowStep.EXPLAIN, f.onRuntimeResult(granted = true, canAskAgain = true))
        assertEquals(FlowAction.REQUEST_RUNTIME, f.accept())
        assertEquals(FlowStep.REQUESTING, f.step)
    }

    @Test fun runtimeAnswers() {
        runtime().also { it.start(false); it.accept(); assertEquals(FlowStep.GRANTED, it.onRuntimeResult(true, true)) }
        runtime().also { it.start(false); it.accept(); assertEquals(FlowStep.DENIED, it.onRuntimeResult(false, canAskAgain = true)) }
        runtime().also { it.start(false); it.accept(); assertEquals(FlowStep.PERMANENTLY_DENIED, it.onRuntimeResult(false, canAskAgain = false)) }
    }

    @Test fun runtimeThatAndroidWillNotAskAgainGoesStraightToSettings() {
        val f = runtime()
        f.start(false)
        assertEquals(FlowAction.NONE, f.accept(askedBefore = true, canAskAgain = false))
        assertEquals(FlowStep.PERMANENTLY_DENIED, f.step)
        // first time: shouldShowRationale is false too, but it was never asked, so Android's dialog is shown
        val g = runtime()
        g.start(false)
        assertEquals(FlowAction.REQUEST_RUNTIME, g.accept(askedBefore = false, canAskAgain = false))
    }

    @Test fun refusedForGoodThenAllowedInAppSettings() {
        val f = runtime()
        f.start(false); f.accept(); f.onRuntimeResult(false, false)
        assertEquals(FlowAction.OPEN_APP_DETAILS, f.openAppDetails())
        // a resume without having left (the dialog closing) does not count
        assertEquals(FlowStep.PERMANENTLY_DENIED, f.onResumed(granted = false, restrictedPossible = false))
        f.onLeft()
        assertEquals(FlowStep.PERMANENTLY_DENIED, f.onResumed(granted = false, restrictedPossible = false), "still not allowed: the advice stays")
        f.openAppDetails(); f.onLeft()
        assertEquals(FlowStep.GRANTED, f.onResumed(granted = true, restrictedPossible = false))
    }

    @Test fun settingsPageIsCheckedOnReturnOnlyAfterLeaving() {
        val f = page()
        f.start(false)
        assertEquals(FlowAction.OPEN_ACCESS_SETTINGS, f.accept())
        assertEquals(FlowStep.REQUESTING, f.onResumed(granted = false, restrictedPossible = true), "not yet left: ignored")
        f.onLeft()
        assertEquals(FlowStep.GRANTED, f.onResumed(granted = true, restrictedPossible = true))
    }

    @Test fun settingsPageRefusedOnAStoreInstallIsAPlainRefusal() {
        val f = page()
        f.start(false); f.accept(); f.onLeft()
        assertEquals(FlowStep.DENIED, f.onResumed(granted = false, restrictedPossible = false))
        assertEquals(FlowAction.OPEN_ACCESS_SETTINGS, f.retry())
        f.onLeft()
        assertEquals(FlowStep.GRANTED, f.onResumed(granted = true, restrictedPossible = false))
    }

    @Test fun sideloadedNotGrantedShowsRestrictedSettingsThenRecoversAfterAppInfo() {
        val f = page()
        f.start(false); f.accept(); f.onLeft()
        assertEquals(FlowStep.NEEDS_RESTRICTED_SETTINGS, f.onResumed(granted = false, restrictedPossible = true))
        // App info: the person allows restricted settings there, comes back, nothing granted yet: the help stays
        assertEquals(FlowAction.OPEN_APP_DETAILS, f.openAppDetails())
        f.onLeft()
        assertEquals(FlowStep.NEEDS_RESTRICTED_SETTINGS, f.onResumed(granted = false, restrictedPossible = true))
        // try again opens the access page; allowed there now
        assertEquals(FlowAction.OPEN_ACCESS_SETTINGS, f.retry())
        assertEquals(FlowStep.REQUESTING, f.step)
        f.onLeft()
        assertEquals(FlowStep.GRANTED, f.onResumed(granted = true, restrictedPossible = true))
    }

    @Test fun grantedWhileInAppInfoIsNoticedOnReturn() {
        val f = page()
        f.startBlocked()
        assertEquals(FlowStep.NEEDS_RESTRICTED_SETTINGS, f.step)
        f.openAppDetails(); f.onLeft()
        assertEquals(FlowStep.GRANTED, f.onResumed(granted = true, restrictedPossible = true))
    }

    @Test fun actionsOutOfPlaceDoNothing() {
        val f = page()
        assertEquals(FlowAction.NONE, f.accept())
        assertEquals(FlowAction.NONE, f.retry())
        assertEquals(FlowAction.NONE, f.openAppDetails())
        f.start(false)
        assertEquals(FlowAction.NONE, f.retry(), "nothing to retry before the first request")
        assertEquals(FlowAction.NONE, f.openAppDetails())
        // a settings-page flow ignores runtime answers
        f.accept()
        assertEquals(FlowStep.REQUESTING, f.onRuntimeResult(granted = true, canAskAgain = true))
    }

    @Test fun cancelEndsIt() {
        val f = page()
        f.start(false); f.accept(); f.onLeft()
        f.cancel()
        assertNull(f.step)
        assertFalse(f.active)
        assertNull(f.onResumed(granted = true, restrictedPossible = false), "a cancelled flow does not wake up on return")
    }

    @Test fun restrictedCallLogOnASideloadedInstallShowsTheRestrictedHelp() {
        // Android refuses a restricted permission at once, which looks like "never ask again"
        val f = runtime()
        f.start(false); f.accept()
        assertEquals(FlowStep.NEEDS_RESTRICTED_SETTINGS, f.onRuntimeResult(false, canAskAgain = false, restrictedPossible = true))
        assertEquals(FlowAction.OPEN_APP_DETAILS, f.openAppDetails())
        f.onLeft(); f.onResumed(granted = false, restrictedPossible = true)
        assertEquals(FlowStep.NEEDS_RESTRICTED_SETTINGS, f.step)
        assertEquals(FlowAction.REQUEST_RUNTIME, f.retry())
        assertEquals(FlowStep.GRANTED, f.onRuntimeResult(true, canAskAgain = true, restrictedPossible = true))
    }

    @Test fun restrictedRuntimeAskedBeforeGoesStraightToTheRestrictedHelp() {
        val f = runtime()
        f.start(false)
        assertEquals(FlowAction.NONE, f.accept(askedBefore = true, canAskAgain = false, restrictedPossible = true))
        assertEquals(FlowStep.NEEDS_RESTRICTED_SETTINGS, f.step)
        // a plain refusal that can be asked again is still a refusal, sideloaded or not
        val g = runtime()
        g.start(false); g.accept()
        assertEquals(FlowStep.DENIED, g.onRuntimeResult(false, canAskAgain = true, restrictedPossible = true))
    }

    @Test fun aRefusalIsACardWithTryAgainExceptTheFirstRunsWhichStaysAMessage() {
        for (f in listOf(runtime(), page())) {
            f.start(false)
            assertFalse(f.refusalCard, "no card before a refusal")
            f.accept()
            if (f.kind == AccessKind.RUNTIME) f.onRuntimeResult(false, canAskAgain = true) else { f.onLeft(); f.onResumed(false, restrictedPossible = false) }
            assertEquals(FlowStep.DENIED, f.step)
            assertTrue(f.refusalCard, "a card (D434)")
            assertNotEquals(FlowAction.NONE, f.retry(), "Try again asks once more")
            assertFalse(f.refusalCard, "asking again: the card is gone")
        }
        val firstRun = PermissionFlow.firstRunPhotos()
        assertEquals(AccessKind.RUNTIME, firstRun.kind)
        firstRun.start(false); firstRun.accept()
        firstRun.onRuntimeResult(false, canAskAgain = true)
        assertEquals(FlowStep.DENIED, firstRun.step)
        assertFalse(firstRun.refusalCard, "the first run's photo request is left as it was: a message")
        // Try again from the message's state still works the same way, and a second refusal is still no card
        assertEquals(FlowAction.REQUEST_RUNTIME, firstRun.retry())
        firstRun.onRuntimeResult(false, canAskAgain = true)
        assertFalse(firstRun.refusalCard)
        val forGood = runtime()
        forGood.start(false); forGood.accept()
        forGood.onRuntimeResult(false, canAskAgain = false)
        assertFalse(forGood.refusalCard, "refused for good: the settings advice, not Try again")
    }
}
