package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.vault.VaultState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OnboardingModelTest {
    private class Backend(state: VaultState, var fail: Boolean = false) : OnboardingBackend {
        val _state = MutableStateFlow(state)
        override val vaultState: StateFlow<VaultState> = _state
        override var onboardingDone = false
        var created = 0
        var changed = 0

        override fun createVault() {
            created++
            if (fail) error("cannot create")
            _state.value = VaultState.UNLOCKED
        }
        override fun changed() { changed++ }
        override var photosAtStart = false
        var pastOffered = 0
        override fun startedFresh() { pastOffered++ }

        /** What the next restore answers (null: it works); it checks the phrase the way the real one does, against [restorePhrase]. */
        var restoreError: RestoreError? = null
        var restorePhrase = "right words"
        val restores = ArrayList<Pair<String, String>>()
        var restoreRequest = false
        /** Set by a test to watch the restore ask whether it was cancelled. */
        var onRestore: ((progress: (RestoreProgress) -> Unit, cancelled: () -> Boolean) -> RestoreError?)? = null
        override fun fileName(file: String) = "name of $file"
        override suspend fun restore(file: String, phrase: String, progress: (RestoreProgress) -> Unit, cancelled: () -> Boolean): RestoreError? {
            restores += file to phrase
            onRestore?.let { return it(progress, cancelled) }
            if (phrase != restorePhrase) return RestoreError.WRONG_PHRASE
            restoreError?.let { return it }
            _state.value = VaultState.UNLOCKED
            return null
        }
        override fun takeRestoreRequest() = restoreRequest.also { restoreRequest = false }
    }

    // unconfined: launched work runs at once on the calling thread, so the tests need no waiting
    private fun model(b: Backend) = OnboardingModel(b, CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined)

    @Test fun aFreshInstallShowsTheFirstScreenAndMakesNothingYet() {
        val b = Backend(VaultState.UNINITIALIZED); val m = model(b)
        assertFalse(m.done.value)
        assertEquals(0, b.created)
    }

    @Test fun startMakesTheVaultAndGoesHome() {
        val b = Backend(VaultState.UNINITIALIZED); val m = model(b)
        m.start()
        assertEquals(1, b.created)
        assertTrue(m.done.value)
        assertTrue(b.onboardingDone, "remembered, so the next launch goes to the lock screen, not the first screen")
        assertEquals(VaultState.UNLOCKED, b.vaultState.value)
        assertEquals(1, b.changed)
        assertFalse(m.busy.value)
    }

    @Test fun startAsksForPhotosRightAfterAndOffersThePastScreenshotsOnce() {
        val b = Backend(VaultState.UNINITIALIZED); val m = model(b)
        assertFalse(m.askPhotos.value)
        m.start()
        assertTrue(m.askPhotos.value, "Android's photo request comes right after Start (D417)")
        assertTrue(b.photosAtStart, "kept, so it is still asked after Engram was stopped before Home came up")
        assertEquals(1, b.pastOffered)
        m.photosAsked()
        assertFalse(m.askPhotos.value)
        assertFalse(b.photosAtStart, "asked once, whatever the answer")
    }

    @Test fun aFailedStartAsksForNothing() {
        val b = Backend(VaultState.UNINITIALIZED, fail = true); val m = model(b)
        m.start()
        assertFalse(m.askPhotos.value)
        assertEquals(0, b.pastOffered)
    }

    @Test fun aRestoreNeitherAsksForPhotosNorOffersThePastScreenshots() {
        val b = Backend(VaultState.UNINITIALIZED); val m = model(b)
        m.openRestore(); m.fileChosen("content://export"); m.startRestore("right words")
        assertTrue(m.done.value)
        assertFalse(m.askPhotos.value, "a restored memory keeps the sources it had")
        assertEquals(0, b.pastOffered, "a restored memory may hold those screenshots already")
    }

    @Test fun aVaultLeftOverFromACutOffSetupAsksForNothing() {
        val b = Backend(VaultState.LOCKED); val m = model(b)
        m.start()
        assertFalse(m.askPhotos.value)
        assertEquals(0, b.pastOffered)
    }

    @Test fun startingTwiceMakesOneVault() {
        val b = Backend(VaultState.UNINITIALIZED); val m = model(b)
        m.start(); m.start()
        assertEquals(1, b.created)
    }

    @Test fun aFailedStartStaysOnTheFirstScreenAndCanBeTriedAgain() {
        val b = Backend(VaultState.UNINITIALIZED, fail = true); val m = model(b)
        m.start()
        assertFalse(m.done.value)
        assertTrue(m.createFailed.value)
        assertFalse(m.busy.value)
        b.fail = false
        m.start()
        assertTrue(m.done.value)
        assertFalse(m.createFailed.value)
        assertEquals(2, b.created)
    }

    @Test fun aVaultLeftByAnInterruptedOlderSetupCountsAsSetUp() {
        for (state in listOf(VaultState.LOCKED, VaultState.UNLOCKED)) {
            val b = Backend(state); val m = model(b)
            assertTrue(m.done.value, "$state: no phrase step to finish any more")
            assertTrue(b.onboardingDone)
            assertEquals(0, b.created)
        }
    }

    @Test fun aDeletedVaultStartsFromTheFirstScreenAgain() {
        val b = Backend(VaultState.UNINITIALIZED); val m = model(b)
        m.start()
        b._state.value = VaultState.UNINITIALIZED; b.onboardingDone = false
        m.resetForNewVault()
        assertFalse(m.done.value)
        m.start()
        assertEquals(2, b.created)
        assertTrue(m.done.value)
    }

    // ---- restore -------------------------------------------------------------------------------------------------------------

    private fun fresh() = Backend(VaultState.UNINITIALIZED)

    @Test fun restoreOpensFromTheFirstScreenAndGoesBack() {
        val b = fresh(); val m = model(b)
        m.openRestore()
        assertTrue(m.restoring.value)
        m.start()
        assertEquals(0, b.created, "Start does nothing while the restore screen is open")
        m.closeRestore()
        assertFalse(m.restoring.value)
        m.start()
        m.openRestore()
        assertFalse(m.restoring.value, "no way into a restore once the memory is made")
    }

    @Test fun noFilePickerIsSaidOnTheRestoreScreen() {
        val b = fresh(); val m = model(b)
        m.pickerUnavailable()
        assertEquals(null, m.restore.value.error, "only on the restore screen")
        m.openRestore()
        m.pickerUnavailable()
        assertEquals(RestoreError.NO_PICKER, m.restore.value.error)
        m.fileChosen("content://doc/1")
        assertEquals(null, m.restore.value.error)
    }

    @Test fun aRestoreNeedsAFileAndAPhrase() {
        val b = fresh(); val m = model(b)
        m.openRestore()
        m.startRestore("right words")
        assertTrue(b.restores.isEmpty())
        m.fileChosen("content://doc/1")
        assertEquals("name of content://doc/1", m.restore.value.fileName)
        m.startRestore("   ")
        assertTrue(b.restores.isEmpty())
        m.fileChosen(null) // the person backed out of the picker: the file stays chosen
        assertEquals("content://doc/1", m.restore.value.file)
    }

    @Test fun aRestoreThatWorksGoesHome() {
        val b = fresh(); val m = model(b)
        m.openRestore(); m.fileChosen("content://doc/1"); m.startRestore("right words")
        assertEquals(listOf("content://doc/1" to "right words"), b.restores)
        assertEquals(0, b.created, "a restore makes its own vault")
        assertTrue(m.done.value)
        assertFalse(m.restoring.value)
        assertTrue(b.onboardingDone)
    }

    @Test fun aRestoreThatFailsStaysOnItsScreenWithTheReason() {
        val b = fresh(); val m = model(b)
        m.openRestore(); m.fileChosen("content://doc/1")
        m.startRestore("other words")
        assertTrue(m.restoring.value)
        assertEquals(RestoreError.WRONG_PHRASE, m.restore.value.error)
        assertFalse(m.restore.value.running)
        assertFalse(m.done.value)
        b.restoreError = RestoreError.DAMAGED
        m.startRestore("right words")
        assertEquals(RestoreError.DAMAGED, m.restore.value.error)
        // the failed restore deleted its vault: the screen and its reason stay
        m.resetForNewVault()
        assertTrue(m.restoring.value)
        assertEquals(RestoreError.DAMAGED, m.restore.value.error)
    }

    @Test fun cancelIsPassedToTheRunningRestore() {
        val b = fresh(); val m = model(b)
        var asked: (() -> Boolean)? = null
        var progress: ((RestoreProgress) -> Unit)? = null
        b.onRestore = { p: (RestoreProgress) -> Unit, c: () -> Boolean -> progress = p; asked = c; RestoreError.CANCELLED }
        m.openRestore(); m.fileChosen("content://doc/1")
        m.cancelRestore() // nothing running: nothing to cancel
        m.startRestore("right words")
        assertFalse(asked!!())
        progress!!(RestoreProgress(true, 0.5f))
        assertEquals(RestoreError.CANCELLED, m.restore.value.error)
        assertFalse(m.restore.value.running)
    }

    @Test fun settingsCanAskForTheRestoreScreenAfterDeletingAnEmptyMemory() {
        val b = fresh(); val m = model(b)
        m.start()
        b._state.value = VaultState.UNINITIALIZED; b.onboardingDone = false
        b.restoreRequest = true
        m.resetForNewVault()
        assertTrue(m.restoring.value)
        assertFalse(m.done.value)
        // asked once only
        m.closeRestore(); m.resetForNewVault()
        assertFalse(m.restoring.value)
    }
}
