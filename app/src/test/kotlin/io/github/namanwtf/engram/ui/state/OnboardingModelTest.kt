package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.vault.VaultState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OnboardingModelTest {
    private val phrase = (1..17).map { "w$it" } // distinct, so a wrong guess cannot be right by accident

    private class Backend(state: VaultState, confirmed: Boolean = false, private val phrase: String?) : OnboardingBackend {
        val _state = MutableStateFlow(state)
        override val vaultState: StateFlow<VaultState> = _state
        override var phraseConfirmed = confirmed
        override var onboardingDone = false
        var created = 0
        var destroyed = 0
        var changed = 0
        val switched = ArrayList<Pair<CaptureSource, Boolean>>()
        val on = HashMap<CaptureSource, Boolean>()
        /** The source cannot be switched on (the person refused a permission). */
        var refuse = false

        override fun createVault(): String { created++; return phrase ?: error("cannot create") }
        override fun destroyVault() { destroyed++; phraseConfirmed = false; _state.value = VaultState.UNINITIALIZED }
        override suspend fun readConsents(sources: List<CaptureSource>) = sources.associateWith { on[it] ?: false }
        override suspend fun setConsent(source: CaptureSource, on: Boolean, detail: String) { switched += source to on; if (!refuse) this.on[source] = on }
        override fun changed() { changed++ }
    }

    // unconfined: launched work runs at once on the calling thread, so the tests need no waiting
    private fun model(b: Backend) = OnboardingModel(b, CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined, Random(7))

    private fun fresh() = Backend(VaultState.UNINITIALIZED, phrase = phrase.joinToString(" "))

    /** Gets a model to the check step and returns the words it asks for. */
    private fun OnboardingModel.toVerify(): List<String> {
        createVault(); wroteItDown()
        return challenge.value.map { phrase[it] }
    }

    @Test fun aFreshInstallStartsAtTheWelcomeAndMakesNothingYet() {
        val b = fresh(); val m = model(b)
        assertEquals(OnboardStep.WELCOME, m.step.value)
        assertEquals(0, b.created)
        assertTrue(m.words.value.isEmpty())
    }

    @Test fun startsWhereTheVaultAlreadyIs() {
        assertEquals(OnboardStep.INTERRUPTED, model(Backend(VaultState.LOCKED, confirmed = false, phrase = null)).step.value)
        assertEquals(OnboardStep.INTERRUPTED, model(Backend(VaultState.UNLOCKED, confirmed = false, phrase = null)).step.value)
        assertEquals(OnboardStep.SOURCES, model(Backend(VaultState.UNLOCKED, confirmed = true, phrase = null)).step.value)
    }

    @Test fun creatingTheVaultShowsThePhraseAndPicksThreeDifferentWords() {
        val b = fresh(); val m = model(b)
        m.createVault()
        assertEquals(OnboardStep.PHRASE, m.step.value)
        assertEquals(phrase, m.words.value)
        val c = m.challenge.value
        assertEquals(3, c.size)
        assertEquals(c.sorted(), c)
        assertEquals(3, c.toSet().size)
        assertTrue(c.all { it in phrase.indices })
    }

    @Test fun aFailedCreationStaysOnTheWelcomeAndSaysSo() {
        val b = Backend(VaultState.UNINITIALIZED, phrase = null); val m = model(b)
        m.createVault()
        assertEquals(OnboardStep.WELCOME, m.step.value)
        assertTrue(m.createFailed.value)
        assertFalse(m.busy.value)
        assertTrue(m.words.value.isEmpty())
    }

    @Test fun createVaultWorksOnlyFromTheWelcome() {
        val b = fresh(); val m = model(b)
        m.createVault()
        m.createVault()
        assertEquals(1, b.created, "a second press must not make a second vault")
    }

    @Test fun nothingBeforeTheCheckCanBeSkipped() {
        val b = fresh(); val m = model(b)
        // from the welcome: none of the later steps does anything
        m.wroteItDown(); m.verify(listOf("a", "b", "c")); m.finish(); m.backToPhrase()
        assertEquals(OnboardStep.WELCOME, m.step.value)
        assertFalse(m.done.value)
        // from the phrase: the check and the end are out of reach
        m.createVault()
        m.verify(m.challenge.value.map { phrase[it] }); m.finish()
        assertEquals(OnboardStep.PHRASE, m.step.value)
        assertFalse(b.phraseConfirmed)
        // from the check: the end is out of reach
        m.wroteItDown()
        m.finish()
        assertEquals(OnboardStep.VERIFY, m.step.value)
        assertFalse(m.done.value)
        assertFalse(b.onboardingDone)
    }

    @Test fun wrongWordsStayOnTheCheck() {
        val b = fresh(); val m = model(b)
        m.toVerify()
        m.verify(listOf("no", "no", "no"))
        assertEquals(OnboardStep.VERIFY, m.step.value)
        assertTrue(m.wrongWords.value)
        assertFalse(b.phraseConfirmed)
        assertEquals(phrase, m.words.value, "the phrase is still there to look at again")
    }

    @Test fun oneWrongWordOfThreeIsStillWrong() {
        val m = model(fresh())
        val asked = m.toVerify()
        m.verify(listOf(asked[0], asked[1], "w99"))
        assertEquals(OnboardStep.VERIFY, m.step.value)
        assertTrue(m.wrongWords.value)
    }

    @Test fun theRightWordsInTheWrongOrderAreWrong() {
        val m = model(fresh())
        val asked = m.toVerify()
        m.verify(listOf(asked[1], asked[0], asked[2]))
        assertEquals(OnboardStep.VERIFY, m.step.value)
    }

    @Test fun tooFewOrTooManyAnswersAreWrong() {
        val m = model(fresh())
        val asked = m.toVerify()
        m.verify(asked.take(2))
        assertEquals(OnboardStep.VERIFY, m.step.value)
        m.verify(asked + "w1")
        assertEquals(OnboardStep.VERIFY, m.step.value)
        m.verify(emptyList())
        assertEquals(OnboardStep.VERIFY, m.step.value)
    }

    @Test fun aWrongTryDoesNotStickAfterGoingBackAndForth() {
        val m = model(fresh())
        m.toVerify()
        m.verify(listOf("x", "y", "z"))
        m.backToPhrase()
        assertEquals(OnboardStep.PHRASE, m.step.value)
        assertFalse(m.wrongWords.value)
        m.wroteItDown()
        assertEquals(OnboardStep.VERIFY, m.step.value)
    }

    @Test fun theRightWordsMoveOnAndTheyAreTolerantOfCaseAndSpaces() {
        val b = fresh(); val m = model(b)
        val asked = m.toVerify()
        m.verify(asked.map { "  " + it.uppercase() + " " })
        assertEquals(OnboardStep.SOURCES, m.step.value)
        assertTrue(b.phraseConfirmed)
        assertFalse(m.wrongWords.value)
    }

    @Test fun oncePassedThePhraseIsGoneFromMemoryAndCannotBeShownAgain() {
        val b = fresh(); val m = model(b)
        m.verify(emptyList())
        val asked = m.toVerify()
        m.verify(asked)
        assertTrue(m.words.value.isEmpty())
        assertTrue(m.challenge.value.isEmpty())
        m.backToPhrase(); m.wroteItDown()
        assertEquals(OnboardStep.SOURCES, m.step.value, "no way back to the phrase")
        assertTrue(m.words.value.isEmpty())
    }

    @Test fun lockingBeforeTheCheckDropsThePhraseAndSetupStartsOver() {
        val b = fresh(); val m = model(b)
        m.createVault()
        assertTrue(m.words.value.isNotEmpty())
        m.onVaultLocked()
        assertTrue(m.words.value.isEmpty())
        assertTrue(m.challenge.value.isEmpty())
        assertEquals(OnboardStep.INTERRUPTED, m.step.value)
        // and it cannot be walked back into
        m.wroteItDown(); m.backToPhrase(); m.finish()
        assertEquals(OnboardStep.INTERRUPTED, m.step.value)
        // the way on is a new vault
        m.startOver()
        assertEquals(1, b.destroyed)
        assertEquals(OnboardStep.WELCOME, m.step.value)
    }

    @Test fun lockingDuringTheCheckAlsoDropsThePhrase() {
        val m = model(fresh())
        m.toVerify()
        m.onVaultLocked()
        assertEquals(OnboardStep.INTERRUPTED, m.step.value)
        assertTrue(m.words.value.isEmpty())
    }

    @Test fun lockingAfterTheCheckKeepsTheStep() {
        val m = model(fresh())
        m.verify(m.toVerify())
        m.onVaultLocked()
        assertEquals(OnboardStep.SOURCES, m.step.value)
    }

    @Test fun startOverIsOnlyForAnInterruptedSetup() {
        val b = fresh(); val m = model(b)
        m.startOver()
        assertEquals(0, b.destroyed)
        m.toVerify()
        m.startOver()
        assertEquals(0, b.destroyed, "a setup in progress is not thrown away by a stray call")
    }

    @Test fun finishingIsOnlyPossibleFromTheLastStep() {
        val b = fresh(); val m = model(b)
        m.verify(m.toVerify())
        m.finish()
        assertTrue(m.done.value)
        assertTrue(b.onboardingDone)
        assertEquals(1, b.changed)
    }

    @Test fun switchingASourceGoesThroughTheBackendAndIsReadBack() {
        val b = fresh(); val m = model(b)
        m.verify(m.toVerify())
        m.setConsent(CaptureSource.SHARE, true)
        assertEquals(listOf(CaptureSource.SHARE to true), b.switched)
        assertEquals(true, m.consents.value[CaptureSource.SHARE])
        m.setConsent(CaptureSource.SHARE, false)
        assertEquals(false, m.consents.value[CaptureSource.SHARE])
    }

    @Test fun aSourceThatCouldNotBeSwitchedOnIsShownOff() {
        val b = fresh(); val m = model(b)
        m.verify(m.toVerify())
        b.refuse = true
        m.setConsent(CaptureSource.SCREENSHOT, true)
        assertEquals(false, m.consents.value[CaptureSource.SCREENSHOT], "what the switch shows is what the memory says, not what was asked")
    }

    @Test fun deletingTheVaultSendsSetupBackToTheStart() {
        val m = model(fresh())
        m.verify(m.toVerify())
        m.finish()
        m.resetForNewVault()
        assertEquals(OnboardStep.WELCOME, m.step.value)
        assertFalse(m.done.value)
        assertTrue(m.consents.value.isEmpty())
    }
}
