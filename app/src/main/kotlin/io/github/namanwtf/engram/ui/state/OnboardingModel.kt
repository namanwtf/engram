package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.ui.common.ToggleableSources
import io.github.namanwtf.engram.vault.VaultState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.SecureRandom
import java.util.Random

enum class OnboardStep { WELCOME, PHRASE, VERIFY, SOURCES, INTERRUPTED }

/** What first-run setup needs from the rest of the app, so the step machine can be tested without Android. */
interface OnboardingBackend {
    val vaultState: StateFlow<VaultState>
    var phraseConfirmed: Boolean
    var onboardingDone: Boolean

    /** Makes the vault and returns the recovery phrase. Blocking; throws when it cannot. */
    fun createVault(): String

    /** Deletes the vault, its keys and the settings. Blocking. */
    fun destroyVault()

    /** The on/off state of each of [sources], or null when the memory cannot be read. */
    suspend fun readConsents(sources: List<CaptureSource>): Map<CaptureSource, Boolean>?

    suspend fun setConsent(source: CaptureSource, on: Boolean, detail: String)

    /** Tells the screens that something changed. */
    fun changed()

    /** Emits when consents may have changed elsewhere (a permission flow that finished after the switch was flipped). */
    val consentChanges: Flow<Any?> get() = emptyFlow()
}

/**
 * First run: welcome, make the vault, show the recovery phrase once, check three words, choose capture sources.
 * The phrase is kept only in this object's memory (never in saved state). It is dropped as soon as it has been checked, and also
 * as soon as the memory locks: it is shown once, and a setup that is cut off before the check starts over with a new vault
 * ([OnboardStep.INTERRUPTED]), because the phrase cannot be shown again. The steps only move forward in order: nothing skips the check.
 */
class OnboardingModel(
    private val b: OnboardingBackend,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val random: Random = SecureRandom(),
) {
    private val _done = MutableStateFlow(b.onboardingDone)
    val done: StateFlow<Boolean> = _done

    private val _step = MutableStateFlow(initialStep())
    val step: StateFlow<OnboardStep> = _step

    private val _words = MutableStateFlow<List<String>>(emptyList())
    /** The phrase's words while it is being shown and checked; empty otherwise. */
    val words: StateFlow<List<String>> = _words

    /** Which words (0-based) to ask for in the check; chosen once per phrase. */
    private val _challenge = MutableStateFlow<List<Int>>(emptyList())
    val challenge: StateFlow<List<Int>> = _challenge

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    private val _failed = MutableStateFlow(false)
    val createFailed: StateFlow<Boolean> = _failed

    private val _wrongWords = MutableStateFlow(false)
    val wrongWords: StateFlow<Boolean> = _wrongWords

    private val _consents = MutableStateFlow<Map<CaptureSource, Boolean>>(emptyMap())
    val consents: StateFlow<Map<CaptureSource, Boolean>> = _consents

    init {
        // a source that needs a permission is switched on only once Android allows it, after setConsent has returned: read it back then
        scope.launch { b.consentChanges.collect { if (_step.value == OnboardStep.SOURCES) loadConsents() } }
    }

    private fun initialStep(): OnboardStep = when {
        b.vaultState.value == VaultState.UNINITIALIZED -> OnboardStep.WELCOME
        b.phraseConfirmed -> OnboardStep.SOURCES
        else -> OnboardStep.INTERRUPTED
    }

    /** Makes the vault and the phrase. Nothing is created until this runs, and it runs only from the welcome step. */
    fun createVault() {
        if (_busy.value || _step.value != OnboardStep.WELCOME) return
        _busy.value = true; _failed.value = false
        scope.launch {
            val phrase = withContext(io) { runCatching { b.createVault() }.getOrNull() }
            _busy.value = false
            val list = phrase?.trim()?.split(' ')?.filter { it.isNotEmpty() }.orEmpty()
            if (list.isEmpty()) { _failed.value = true; return@launch }
            _words.value = list
            _challenge.value = pickThree(list.size)
            _step.value = OnboardStep.PHRASE
        }
    }

    fun wroteItDown() {
        if (_step.value != OnboardStep.PHRASE || _words.value.isEmpty()) return
        _wrongWords.value = false; _step.value = OnboardStep.VERIFY
    }

    fun backToPhrase() {
        if (_step.value != OnboardStep.VERIFY) return
        _wrongWords.value = false; _step.value = OnboardStep.PHRASE
    }

    /** [answers] are the words asked for, in the order of [challenge]. */
    fun verify(answers: List<String>) {
        if (_step.value != OnboardStep.VERIFY) return
        val asked = _challenge.value
        val ok = asked.isNotEmpty() && answers.size == asked.size && asked.indices.all { i ->
            answers[i].trim().lowercase() == _words.value.getOrNull(asked[i])
        }
        if (!ok) { _wrongWords.value = true; return }
        b.phraseConfirmed = true
        dropPhrase()
        _wrongWords.value = false
        _step.value = OnboardStep.SOURCES
        scope.launch { loadConsents() }
    }

    suspend fun loadConsents() { b.readConsents(ToggleableSources)?.let { _consents.value = it } }

    /** Switches a source. What the switch shows afterwards is read back, so a source that was not switched on (permission refused) shows off. */
    fun setConsent(source: CaptureSource, enabled: Boolean) {
        scope.launch {
            b.setConsent(source, enabled, "chosen during setup")
            loadConsents()
        }
    }

    /** Only from the last step: nothing before it (the phrase check above all) can be skipped. */
    fun finish() {
        if (_step.value != OnboardStep.SOURCES) return
        b.onboardingDone = true
        _done.value = true
        b.changed()
    }

    /** The first run was interrupted before the phrase was checked and the phrase cannot be shown again: begin again with an empty vault. */
    fun startOver() {
        if (_step.value != OnboardStep.INTERRUPTED) return
        scope.launch {
            withContext(io) { b.destroyVault() }
            resetForNewVault()
        }
    }

    /** The memory locked. A phrase that was on its way to being checked is gone for good: setup has to start over. */
    fun onVaultLocked() {
        dropPhrase()
        _wrongWords.value = false
        if (_step.value == OnboardStep.PHRASE || _step.value == OnboardStep.VERIFY) _step.value = OnboardStep.INTERRUPTED
    }

    /** The vault is gone (deleted from Privacy): the next run starts from the welcome screen. */
    fun resetForNewVault() {
        dropPhrase(); _consents.value = emptyMap()
        _wrongWords.value = false; _failed.value = false
        _done.value = false
        _step.value = OnboardStep.WELCOME
    }

    private fun dropPhrase() { _words.value = emptyList(); _challenge.value = emptyList() }

    private fun pickThree(n: Int): List<Int> {
        val picked = LinkedHashSet<Int>()
        while (picked.size < 3 && picked.size < n) picked.add(random.nextInt(n))
        return picked.sorted()
    }
}
