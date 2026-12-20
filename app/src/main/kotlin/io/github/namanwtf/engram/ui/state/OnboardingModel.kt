package io.github.namanwtf.engram.ui.state

import io.github.namanwtf.engram.vault.VaultState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

/** What the first run needs from the rest of the app, so it can be tested without Android. */
interface OnboardingBackend {
    val vaultState: StateFlow<VaultState>
    var onboardingDone: Boolean

    /** Makes the vault (its backup words are kept inside it, D100) and leaves it open. Blocking; throws when it cannot. */
    fun createVault()

    /**
     * Android's photo access is to be asked once Memory is up, and the past screenshots offered once it is allowed (D417). Set by "Start"
     * when it made a new memory; read (and cleared) by the screen that asks.
     */
    var photosAtStart: Boolean

    /**
     * "Start" made a new memory (D417): the past screenshots may be offered once photo access is allowed (never for a restore, whose
     * memory may hold them already), and the backup words are offered on Memory from the next day, not on the first screen after Start.
     */
    fun startedFresh()

    /** Tells the screens that something changed. */
    fun changed()

    /** The name the file picker shows for [file], or null. Blocking. */
    fun fileName(file: String): String?

    /**
     * Checks [phrase] against the export at [file], then makes a new vault keyed by that phrase and restores the export into it. On any
     * failure the new vault is deleted again. Returns null when it worked. [cancelled] is asked between records.
     */
    suspend fun restore(file: String, phrase: String, progress: (RestoreProgress) -> Unit, cancelled: () -> Boolean): RestoreError?

    /** True once after Settings asked to replace an empty memory by a restore: the first run then opens at the restore screen. */
    fun takeRestoreRequest(): Boolean
}

/**
 * The first run is one screen with one button (D100, D417): "Start" makes the vault and opens Memory, and Android's photo request comes
 * right after ([askPhotos]): allowed, screenshots are kept from then on, and the screenshots already on the phone are offered once.
 * There is no phrase to copy, no check, no checklist and no model to import here; the backup words wait in Settings > Backup (Memory
 * offers them later), and share, the tiles and the capture pill work from the start. A vault that already exists (a 0.1.0 setup that
 * was cut off) counts as set up: its backup words can be made in Settings. A small "Restore from a backup" opens the restore screen
 * instead (D106): a new phone has no stored words, so they are typed there.
 */
class OnboardingModel(
    private val b: OnboardingBackend,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    init {
        if (!b.onboardingDone && b.vaultState.value != VaultState.UNINITIALIZED) b.onboardingDone = true
    }

    private val _done = MutableStateFlow(b.onboardingDone)
    val done: StateFlow<Boolean> = _done

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    private val _failed = MutableStateFlow(false)
    val createFailed: StateFlow<Boolean> = _failed

    /** The restore screen is open instead of the first screen. */
    private val _restoring = MutableStateFlow(false)
    val restoring: StateFlow<Boolean> = _restoring

    private val _restore = MutableStateFlow(RestoreState())
    val restore: StateFlow<RestoreState> = _restore

    @Volatile private var cancelRestoreAsked = false

    private val _askPhotos = MutableStateFlow(b.photosAtStart)

    /** Android's photo request is due (right after "Start" made a new memory, or after Engram was stopped before it was shown). */
    val askPhotos: StateFlow<Boolean> = _askPhotos

    /** The photo request is being shown now: it is not shown again, whatever the answer. */
    fun photosAsked() { b.photosAtStart = false; _askPhotos.value = false }

    /** "Start". Nothing is created before this; a second tap while it runs does nothing. */
    fun start() {
        if (_busy.value || _done.value || _restoring.value) return
        if (b.vaultState.value != VaultState.UNINITIALIZED) { finish(); return }
        _busy.value = true; _failed.value = false
        scope.launch {
            val ok = withContext(io) { runCatching { b.createVault() }.isSuccess }
            _busy.value = false
            if (!ok) { _failed.value = true; return@launch }
            b.startedFresh()
            b.photosAtStart = true
            _askPhotos.value = true
            finish()
        }
    }

    private fun finish() {
        b.onboardingDone = true
        _done.value = true
        b.changed()
    }

    // ---- restore from an export ---------------------------------------------------------------------------------------------

    /** From the first screen: restore an export instead of making a new, empty memory. */
    fun openRestore() {
        if (_done.value || _busy.value) return
        _restore.value = RestoreState()
        _restoring.value = true
    }

    fun closeRestore() {
        if (!_restoring.value || _restore.value.running) return
        _restore.value = RestoreState()
        _restoring.value = false
    }

    /** The picker answered with a document (or null when the person backed out, which changes nothing). */
    fun fileChosen(file: String?) {
        if (file == null || !_restoring.value || _restore.value.running) return
        _restore.value = RestoreState(file = file)
        scope.launch {
            val name = withContext(io) { runCatching { b.fileName(file) }.getOrNull() }
            if (_restore.value.file == file) _restore.value = _restore.value.copy(fileName = name)
        }
    }

    /** The system file picker could not be opened (no app on this phone provides it): say so on the restore screen. */
    fun pickerUnavailable() {
        if (!_restoring.value || _restore.value.running) return
        _restore.value = _restore.value.copy(error = RestoreError.NO_PICKER)
    }

    /** Restores the chosen file with [phrase]. On success Memory opens, with every capture source off (the restore switched them off). */
    fun startRestore(phrase: String) {
        val r = _restore.value
        val file = r.file
        if (!_restoring.value || r.running || file == null || phrase.isBlank()) return
        cancelRestoreAsked = false
        _restore.value = r.copy(running = true, error = null, progress = RestoreProgress(false, 0f))
        scope.launch {
            val error = b.restore(file, phrase, { p -> _restore.value = _restore.value.copy(progress = p) }, { cancelRestoreAsked })
            if (error == null) {
                _restore.value = RestoreState()
                _restoring.value = false
                finish()
            } else {
                _restore.value = _restore.value.copy(running = false, progress = null, error = error)
            }
        }
    }

    fun cancelRestore() { if (_restore.value.running) cancelRestoreAsked = true }

    /**
     * The vault is gone (deleted in Settings): the next run starts from the first screen, or from the restore screen when that is why
     * it was deleted. A restore that failed deleted its own new vault: its screen stays, with the reason.
     */
    fun resetForNewVault() {
        val restoreNext = b.takeRestoreRequest()
        _failed.value = false; _busy.value = false
        _done.value = false
        if (_restoring.value && !restoreNext) return
        if (restoreNext) _restore.value = RestoreState()
        _restoring.value = restoreNext
    }
}
