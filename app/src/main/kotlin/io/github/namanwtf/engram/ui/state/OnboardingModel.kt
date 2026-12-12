package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.core.model.CaptureSource
import io.github.namanwtf.engram.ui.common.ToggleableSources
import io.github.namanwtf.engram.vault.VaultState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.SecureRandom

enum class OnboardStep { WELCOME, PHRASE, VERIFY, SOURCES, INTERRUPTED }

/**
 * First run: welcome, make the vault, show the recovery phrase once, check three words, choose capture sources.
 * The phrase is kept only in this object's memory (never in saved state) and is dropped as soon as it has been checked.
 */
class OnboardingModel(private val c: AppController) {
    private val _done = MutableStateFlow(c.prefs.onboardingDone)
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

    private fun initialStep(): OnboardStep = when {
        c.vault.state.value == VaultState.UNINITIALIZED -> OnboardStep.WELCOME
        c.prefs.phraseConfirmed -> OnboardStep.SOURCES
        else -> OnboardStep.INTERRUPTED
    }

    fun next() { _step.update { if (it == OnboardStep.WELCOME) OnboardStep.PHRASE else it } }

    /** Makes the vault and the phrase. Nothing is created until this runs. */
    fun createVault() {
        if (_busy.value) return
        _busy.value = true; _failed.value = false
        c.scope.launch {
            val phrase = withContext(Dispatchers.IO) { runCatching { c.vault.create() }.getOrNull() }
            _busy.value = false
            if (phrase == null) { _failed.value = true; return@launch }
            _words.value = phrase.trim().split(' ').filter { it.isNotEmpty() }
            _challenge.value = pickThree(_words.value.size)
            _step.value = OnboardStep.PHRASE
        }
    }

    fun wroteItDown() { _wrongWords.value = false; _step.value = OnboardStep.VERIFY }

    fun backToPhrase() { _wrongWords.value = false; _step.value = OnboardStep.PHRASE }

    /** [answers] are the words asked for, in the order of [challenge]. */
    fun verify(answers: List<String>) {
        val ok = answers.size == _challenge.value.size && _challenge.value.indices.all { i ->
            answers[i].trim().lowercase() == _words.value.getOrNull(_challenge.value[i])
        }
        if (!ok) { _wrongWords.value = true; return }
        c.prefs.phraseConfirmed = true
        _words.value = emptyList(); _challenge.value = emptyList()
        _wrongWords.value = false
        _step.value = OnboardStep.SOURCES
        loadConsents()
    }

    fun loadConsents() {
        c.scope.launch { c.store { ToggleableSources.associateWith { consents.isEnabled(it.wire) } }?.let { _consents.value = it } }
    }

    fun setConsent(source: CaptureSource, enabled: Boolean) {
        _consents.update { it + (source to enabled) }
        c.scope.launch { c.mutate { consents.set(source.wire, enabled, "chosen during setup") } }
    }

    fun finish() {
        c.prefs.onboardingDone = true
        _done.value = true
        c.changed()
    }

    /** The first run was interrupted before the phrase was checked and the phrase cannot be shown again: begin again with an empty vault. */
    fun startOver() {
        c.scope.launch {
            withContext(Dispatchers.IO) { c.prefs.clear(); c.vault.destroy() }
            _words.value = emptyList(); _challenge.value = emptyList()
            resetForNewVault()
        }
    }

    /** The vault is gone (deleted from Privacy): the next run starts from the welcome screen. */
    fun resetForNewVault() {
        _words.value = emptyList(); _challenge.value = emptyList(); _consents.value = emptyMap()
        _wrongWords.value = false; _failed.value = false
        _done.value = false
        _step.value = OnboardStep.WELCOME
    }

    private fun pickThree(n: Int): List<Int> {
        val rnd = SecureRandom()
        val picked = LinkedHashSet<Int>()
        while (picked.size < 3 && picked.size < n) picked.add(rnd.nextInt(n))
        return picked.sorted()
    }
}
