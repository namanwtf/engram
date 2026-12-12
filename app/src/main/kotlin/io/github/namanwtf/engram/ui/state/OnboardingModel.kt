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

enum class OnboardStep { WELCOME, PHRASE, VERIFY, SOURCES, INTERRUPTED, RESTORE }

/** Why a restore did not happen. Whatever the reason, nothing of the export was kept and no vault is left behind. */
enum class RestoreError {
    BAD_PHRASE, WRONG_PHRASE, NOT_AN_EXPORT,
    /** Made by a newer Engram (a later format or schema). */
    UNSUPPORTED,
    /** Made by an older Engram, whose format this version no longer reads. */
    OLDER,
    DAMAGED, TOO_LARGE, UNREADABLE,
    /** The restored memory could not be written on this phone (most often: no room left). */
    NO_ROOM,
    /** No app on the phone can open the system file picker. */
    NO_PICKER,
    CANCELLED, FAILED,
}

/** How far a running restore is: reading the file, then rebuilding search and cards. [fraction] is null when it cannot be told. */
data class RestoreProgress(val rebuilding: Boolean, val fraction: Float?)

/** The restore screen: the chosen file (a document Uri as text, never copied), whether it runs, and how the last try ended. */
data class RestoreState(
    val file: String? = null,
    val fileName: String? = null,
    val running: Boolean = false,
    val progress: RestoreProgress? = null,
    val error: RestoreError? = null,
)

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

    /** The name the file picker shows for [file], or null. Blocking. */
    fun fileName(file: String): String?

    /**
     * Checks [phrase] against the export at [file], then makes a new vault keyed by that phrase and restores the export into it. On any
     * failure the new vault is deleted again. Returns null when it worked. [cancelled] is asked between records.
     */
    suspend fun restore(file: String, phrase: String, progress: (RestoreProgress) -> Unit, cancelled: () -> Boolean): RestoreError?

    /** True once after the Privacy screen asked to replace an empty memory by a restore: setup then opens at the restore step. */
    fun takeRestoreRequest(): Boolean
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

    private val _restore = MutableStateFlow(RestoreState())
    val restore: StateFlow<RestoreState> = _restore

    @Volatile private var cancelRestoreAsked = false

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

    // ---- restore from an export ---------------------------------------------------------------------------------------------

    /** From the welcome step: restore an export instead of making a new, empty memory. */
    fun openRestore() {
        if (_step.value != OnboardStep.WELCOME || _busy.value) return
        _restore.value = RestoreState()
        _step.value = OnboardStep.RESTORE
    }

    fun closeRestore() {
        if (_step.value != OnboardStep.RESTORE || _restore.value.running) return
        _restore.value = RestoreState()
        _step.value = OnboardStep.WELCOME
    }

    /** The picker answered with a document (or null when the person backed out, which changes nothing). */
    fun fileChosen(file: String?) {
        if (file == null || _step.value != OnboardStep.RESTORE || _restore.value.running) return
        _restore.value = RestoreState(file = file)
        scope.launch {
            val name = withContext(io) { runCatching { b.fileName(file) }.getOrNull() }
            if (_restore.value.file == file) _restore.value = _restore.value.copy(fileName = name)
        }
    }

    /** The system file picker could not be opened (no app on this phone provides it): say so on the restore screen. */
    fun pickerUnavailable() {
        if (_step.value != OnboardStep.RESTORE || _restore.value.running) return
        _restore.value = _restore.value.copy(error = RestoreError.NO_PICKER)
    }

    /** Restores the chosen file with [phrase]. On success the phrase counts as checked (it was just typed in full) and setup goes on to the sources, all off. */
    fun startRestore(phrase: String) {
        val r = _restore.value
        val file = r.file
        if (_step.value != OnboardStep.RESTORE || r.running || file == null || phrase.isBlank()) return
        cancelRestoreAsked = false
        _restore.value = r.copy(running = true, error = null, progress = RestoreProgress(false, 0f))
        scope.launch {
            val error = b.restore(file, phrase, { p -> _restore.value = _restore.value.copy(progress = p) }, { cancelRestoreAsked })
            if (error == null) {
                b.phraseConfirmed = true // the backend set it already, right after the commit; this keeps the model's own view in step
                _restore.value = RestoreState()
                _step.value = OnboardStep.SOURCES
                loadConsents()
            } else {
                _restore.value = _restore.value.copy(running = false, progress = null, error = error)
            }
        }
    }

    fun cancelRestore() { if (_restore.value.running) cancelRestoreAsked = true }

    /** The memory locked. A phrase that was on its way to being checked is gone for good: setup has to start over. */
    fun onVaultLocked() {
        dropPhrase()
        _wrongWords.value = false
        if (_step.value == OnboardStep.PHRASE || _step.value == OnboardStep.VERIFY) _step.value = OnboardStep.INTERRUPTED
    }

    /**
     * The vault is gone (deleted from Privacy): the next run starts from the welcome screen, or from the restore step when that is
     * why it was deleted. A restore that failed deleted its own new vault: its screen stays, with the reason.
     */
    fun resetForNewVault() {
        val restoreNext = b.takeRestoreRequest()
        dropPhrase(); _consents.value = emptyMap()
        _wrongWords.value = false; _failed.value = false
        _done.value = false
        if (_step.value == OnboardStep.RESTORE && !restoreNext) return
        if (restoreNext) _restore.value = RestoreState()
        _step.value = if (restoreNext) OnboardStep.RESTORE else OnboardStep.WELCOME
    }

    private fun dropPhrase() { _words.value = emptyList(); _challenge.value = emptyList() }

    private fun pickThree(n: Int): List<Int> {
        val picked = LinkedHashSet<Int>()
        while (picked.size < 3 && picked.size < n) picked.add(random.nextInt(n))
        return picked.sorted()
    }
}
